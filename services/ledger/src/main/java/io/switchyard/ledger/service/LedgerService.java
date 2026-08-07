package io.switchyard.ledger.service;

import io.switchyard.ledger.domain.Account;
import io.switchyard.ledger.domain.Balance;
import io.switchyard.ledger.domain.Direction;
import io.switchyard.ledger.domain.Hold;
import io.switchyard.ledger.domain.HoldStatus;
import io.switchyard.ledger.domain.LedgerTransaction;
import io.switchyard.ledger.repository.AccountRepository;
import io.switchyard.ledger.repository.BalanceRepository;
import io.switchyard.ledger.repository.HoldRepository;
import io.switchyard.ledger.repository.TransactionRepository;
import io.switchyard.ledger.service.command.NewEntry;
import io.switchyard.ledger.service.command.PlaceHoldCommand;
import io.switchyard.ledger.service.command.PostTransactionCommand;
import io.switchyard.ledger.tx.SerializableTx;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;

/**
 * The Phase 0 ledger core. Every public method is one atomic, idempotent,
 * serializable unit of work.
 *
 * <p>Invariants owned here (numbering follows the blueprint, §10 Phase 0):
 * <ol>
 *   <li>debits == credits per transaction (also DB-enforced by deferred trigger)</li>
 *   <li>the whole system nets to zero (consequence of 1; verified by {@link InvariantVerifier})</li>
 *   <li>postings are never updated or deleted (DB-enforced by triggers)</li>
 *   <li>replaying an idempotency key N times produces exactly one set of postings</li>
 *   <li>replaying the posting log reproduces the materialized balances</li>
 *   <li>available = posted − active holds, and never negative unless the
 *       account explicitly allows it</li>
 * </ol>
 */
public class LedgerService {

    private final AccountRepository accounts;
    private final TransactionRepository transactions;
    private final HoldRepository holds;
    private final BalanceRepository balances;
    private final SerializableTx tx;

    public LedgerService(AccountRepository accounts, TransactionRepository transactions,
                         HoldRepository holds, BalanceRepository balances, SerializableTx tx) {
        this.accounts = accounts;
        this.transactions = transactions;
        this.holds = holds;
        this.balances = balances;
        this.tx = tx;
    }

    // ------------------------------------------------------------------
    // transactions
    // ------------------------------------------------------------------

    public LedgerTransaction postTransaction(PostTransactionCommand command) {
        validate(command);
        String requestHash = hashTransaction(command);
        try {
            return tx.execute(() -> doPostTransaction(command, requestHash));
        } catch (DuplicateKeyException raced) {
            // Two threads raced on the same idempotency key; the loser lands
            // here after rollback. Deduplicate exactly like a serial replay.
            return existingTransaction(command.idempotencyKey(), requestHash)
                    .orElseThrow(() -> raced);
        }
    }

    private LedgerTransaction doPostTransaction(PostTransactionCommand command, String requestHash) {
        var existing = existingTransaction(command.idempotencyKey(), requestHash);
        if (existing.isPresent()) {
            return existing.get(); // invariant 4: replay returns the original
        }

        Map<String, Account> byCode = resolveAccounts(
                command.entries().stream().map(NewEntry::accountCode).distinct().toList());

        var header = transactions.insert(
                command.idempotencyKey(), requestHash, command.description());

        for (NewEntry entry : command.entries()) {
            Account account = byCode.get(entry.accountCode());
            transactions.insertPosting(header.id(), account.id(), entry.direction(),
                    entry.amountMinor(), account.currency());
        }

        // Net delta per account, then apply once and check availability
        // (invariant 6) on the resulting balance.
        Map<UUID, Long> deltas = new HashMap<>();
        for (NewEntry entry : command.entries()) {
            Account account = byCode.get(entry.accountCode());
            deltas.merge(account.id(),
                    account.type().signedDelta(entry.direction(), entry.amountMinor()),
                    Long::sum);
        }
        Map<UUID, Account> byId = byCode.values().stream()
                .collect(Collectors.toMap(Account::id, Function.identity()));
        deltas.forEach((accountId, delta) -> {
            Balance result = balances.applyDelta(accountId, delta, 0);
            enforceAvailable(byId.get(accountId), result);
        });

        return new LedgerTransaction(header.id(), header.seq(), command.idempotencyKey(),
                command.description(), header.occurredAt(), header.recordedAt(),
                transactions.postingsFor(header.id()));
    }

    // ------------------------------------------------------------------
    // holds
    // ------------------------------------------------------------------

    public Hold placeHold(PlaceHoldCommand command) {
        if (command.amountMinor() <= 0) {
            throw new LedgerException.InvalidEntry("hold amount must be positive");
        }
        String requestHash = hashHold(command);
        try {
            return tx.execute(() -> doPlaceHold(command, requestHash));
        } catch (DuplicateKeyException raced) {
            return existingHold(command.idempotencyKey(), requestHash).orElseThrow(() -> raced);
        }
    }

    private Hold doPlaceHold(PlaceHoldCommand command, String requestHash) {
        var existing = existingHold(command.idempotencyKey(), requestHash);
        if (existing.isPresent()) {
            return existing.get();
        }
        Account account = accounts.findByCode(command.accountCode())
                .orElseThrow(() -> new LedgerException.UnknownAccount(command.accountCode()));

        Hold hold = holds.insert(command.idempotencyKey(), requestHash, account.id(),
                command.amountMinor(), account.currency(), command.expiresAt());
        Balance result = balances.applyDelta(account.id(), 0, command.amountMinor());
        enforceAvailable(account, result);
        return hold;
    }

    /** Releases an active hold, freeing its reserved amount. */
    public Hold releaseHold(UUID holdId) {
        return finalizeHold(holdId, HoldStatus.RELEASED, null);
    }

    /**
     * Captures an active hold: posts the settlement transaction and releases
     * the reservation in the same atomic unit — the moment "held" money
     * becomes "posted" money.
     */
    public CaptureResult captureHold(UUID holdId, PostTransactionCommand settlement) {
        validate(settlement);
        String requestHash = hashTransaction(settlement);
        return tx.execute(() -> {
            Hold hold = holds.findById(holdId)
                    .orElseThrow(() -> new LedgerException.UnknownHold(holdId.toString()));
            if (hold.status() == HoldStatus.CAPTURED && hold.captureTransactionId() != null) {
                // Idempotent replay of a completed capture: return the original
                // result iff the settlement payload matches (invariant 4).
                LedgerTransaction original = getTransaction(hold.captureTransactionId());
                if (original.idempotencyKey().equals(settlement.idempotencyKey())) {
                    existingTransaction(settlement.idempotencyKey(), requestHash);
                    return new CaptureResult(hold, original);
                }
            }
            if (hold.status() != HoldStatus.ACTIVE) {
                throw new LedgerException.HoldNotActive(holdId.toString(), hold.status().name());
            }
            // Free the reservation first so the settlement's availability
            // check sees the released headroom.
            balances.applyDelta(hold.accountId(), 0, -hold.amountMinor());
            LedgerTransaction txn = doPostTransaction(settlement, requestHash);
            Hold captured = holds.finalizeHold(holdId, HoldStatus.CAPTURED, txn.id());
            return new CaptureResult(captured, txn);
        });
    }

    /** Expires all active holds whose expiry has passed. Returns how many. */
    public int expireHolds(Instant asOf) {
        return tx.execute(() -> {
            List<Hold> expired = holds.activeExpiredAsOf(asOf);
            for (Hold hold : expired) {
                holds.finalizeHold(hold.id(), HoldStatus.EXPIRED, null);
                balances.applyDelta(hold.accountId(), 0, -hold.amountMinor());
            }
            return expired.size();
        });
    }

    private Hold finalizeHold(UUID holdId, HoldStatus status, UUID captureTxnId) {
        return tx.execute(() -> {
            Hold hold = requireActive(holdId);
            Hold updated = holds.finalizeHold(holdId, status, captureTxnId);
            balances.applyDelta(hold.accountId(), 0, -hold.amountMinor());
            return updated;
        });
    }

    private Hold requireActive(UUID holdId) {
        Hold hold = holds.findById(holdId)
                .orElseThrow(() -> new LedgerException.UnknownHold(holdId.toString()));
        if (hold.status() != HoldStatus.ACTIVE) {
            throw new LedgerException.HoldNotActive(holdId.toString(), hold.status().name());
        }
        return hold;
    }

    // ------------------------------------------------------------------
    // reads
    // ------------------------------------------------------------------

    public Balance balanceOf(String accountCode) {
        Account account = accounts.findByCode(accountCode)
                .orElseThrow(() -> new LedgerException.UnknownAccount(accountCode));
        return balances.get(account.id());
    }

    public LedgerTransaction getTransaction(UUID id) {
        return transactions.findById(id)
                .map(stored -> withPostings(stored.transaction()))
                .orElseThrow(() -> new LedgerException.InvalidEntry("unknown transaction: " + id));
    }

    // ------------------------------------------------------------------
    // internals
    // ------------------------------------------------------------------

    private java.util.Optional<LedgerTransaction> existingTransaction(String key, String requestHash) {
        return transactions.findByIdempotencyKey(key).map(stored -> {
            if (!stored.requestHash().equals(requestHash)) {
                throw new LedgerException.IdempotencyConflict(key);
            }
            return withPostings(stored.transaction());
        });
    }

    private java.util.Optional<Hold> existingHold(String key, String requestHash) {
        return holds.findByIdempotencyKey(key).map(stored -> {
            if (!stored.requestHash().equals(requestHash)) {
                throw new LedgerException.IdempotencyConflict(key);
            }
            return stored.hold();
        });
    }

    private LedgerTransaction withPostings(LedgerTransaction txn) {
        return new LedgerTransaction(txn.id(), txn.seq(), txn.idempotencyKey(),
                txn.description(), txn.occurredAt(), txn.recordedAt(),
                transactions.postingsFor(txn.id()));
    }

    private Map<String, Account> resolveAccounts(List<String> codes) {
        List<Account> found = accounts.findByCodes(codes);
        if (found.size() != codes.size()) {
            var foundCodes = found.stream().map(Account::code).collect(Collectors.toSet());
            String missing = codes.stream()
                    .filter(c -> !foundCodes.contains(c))
                    .collect(Collectors.joining(", "));
            throw new LedgerException.UnknownAccount(missing);
        }
        return found.stream().collect(Collectors.toMap(Account::code, Function.identity()));
    }

    private void enforceAvailable(Account account, Balance balance) {
        if (!account.allowNegativeAvailable() && balance.availableMinor() < 0) {
            throw new LedgerException.InsufficientAvailableBalance(
                    account.code(), balance.availableMinor());
        }
    }

    private void validate(PostTransactionCommand command) {
        if (command.idempotencyKey() == null || command.idempotencyKey().isBlank()) {
            throw new LedgerException.InvalidEntry("idempotency key is required");
        }
        if (command.entries() == null || command.entries().size() < 2) {
            throw new LedgerException.UnbalancedTransaction("at least two entries required");
        }
        long debits = 0;
        long credits = 0;
        for (NewEntry entry : command.entries()) {
            if (entry.amountMinor() <= 0) {
                throw new LedgerException.InvalidEntry("amounts must be positive minor units");
            }
            if (entry.direction() == Direction.DEBIT) {
                debits = Math.addExact(debits, entry.amountMinor());
            } else {
                credits = Math.addExact(credits, entry.amountMinor());
            }
        }
        if (debits != credits) {
            throw new LedgerException.UnbalancedTransaction(
                    "debits=" + debits + " credits=" + credits);
        }
    }

    /** Canonical, order-preserving hash of the semantic request payload. */
    static String hashTransaction(PostTransactionCommand command) {
        StringBuilder canonical = new StringBuilder("txn|")
                .append(command.idempotencyKey()).append('|')
                .append(command.description() == null ? "" : command.description());
        for (NewEntry entry : command.entries()) {
            canonical.append('|').append(entry.accountCode())
                    .append(':').append(entry.direction())
                    .append(':').append(entry.amountMinor());
        }
        return sha256(canonical.toString());
    }

    static String hashHold(PlaceHoldCommand command) {
        return sha256("hold|" + command.idempotencyKey() + '|' + command.accountCode()
                + '|' + command.amountMinor() + '|'
                + (command.expiresAt() == null ? "" : command.expiresAt()));
    }

    private static String sha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public record CaptureResult(Hold hold, LedgerTransaction transaction) {
    }
}
