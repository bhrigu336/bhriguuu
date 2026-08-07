package io.switchyard.ledger.service;

import io.switchyard.ledger.domain.Account;
import io.switchyard.ledger.domain.Balance;
import io.switchyard.ledger.domain.Hold;
import io.switchyard.ledger.domain.Posting;
import io.switchyard.ledger.repository.AccountRepository;
import io.switchyard.ledger.repository.BalanceRepository;
import io.switchyard.ledger.repository.HoldRepository;
import io.switchyard.ledger.repository.TransactionRepository;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Re-derives the ledger's state from first principles and reports every
 * violated invariant. Used by the test suite after every scenario, and
 * exposed on an admin endpoint so a running sandbox can prove itself healthy.
 */
public class InvariantVerifier {

    private final AccountRepository accounts;
    private final TransactionRepository transactions;
    private final HoldRepository holds;
    private final BalanceRepository balances;

    public InvariantVerifier(AccountRepository accounts, TransactionRepository transactions,
                             HoldRepository holds, BalanceRepository balances) {
        this.accounts = accounts;
        this.transactions = transactions;
        this.holds = holds;
        this.balances = balances;
    }

    public Report verify() {
        List<String> violations = new ArrayList<>();
        List<Posting> log = transactions.allPostingsInOrder();
        Map<UUID, Account> accountById = accounts.findAll().stream()
                .collect(Collectors.toMap(Account::id, Function.identity()));

        // Invariant 1 — every transaction balances, per currency.
        Map<UUID, Map<String, Long>> perTxn = new HashMap<>();
        for (Posting p : log) {
            long signed = p.direction() == io.switchyard.ledger.domain.Direction.DEBIT
                    ? p.amountMinor() : -p.amountMinor();
            perTxn.computeIfAbsent(p.transactionId(), t -> new HashMap<>())
                    .merge(p.currency(), signed, Long::sum);
        }
        perTxn.forEach((txnId, byCurrency) -> byCurrency.forEach((currency, net) -> {
            if (net != 0) {
                violations.add("invariant 1: transaction " + txnId
                        + " nets to " + net + " " + currency);
            }
        }));

        // Invariant 2 — the whole system nets to zero, per currency.
        Map<String, Long> systemNet = new HashMap<>();
        for (Posting p : log) {
            long signed = p.direction() == io.switchyard.ledger.domain.Direction.DEBIT
                    ? p.amountMinor() : -p.amountMinor();
            systemNet.merge(p.currency(), signed, Long::sum);
        }
        systemNet.forEach((currency, net) -> {
            if (net != 0) {
                violations.add("invariant 2: system nets to " + net + " " + currency);
            }
        });

        // Invariant 5 — replaying the log reproduces the materialized balances.
        Map<UUID, Long> replayedPosted = new HashMap<>();
        for (Posting p : log) {
            Account account = accountById.get(p.accountId());
            replayedPosted.merge(p.accountId(),
                    account.type().signedDelta(p.direction(), p.amountMinor()), Long::sum);
        }
        Map<UUID, Long> replayedHeld = holds.allActive().stream()
                .collect(Collectors.groupingBy(Hold::accountId,
                        Collectors.summingLong(Hold::amountMinor)));

        Map<UUID, Balance> materialized = balances.all().stream()
                .collect(Collectors.toMap(Balance::accountId, Function.identity()));
        for (UUID accountId : accountById.keySet()) {
            long expectedPosted = replayedPosted.getOrDefault(accountId, 0L);
            long expectedHeld = replayedHeld.getOrDefault(accountId, 0L);
            Balance actual = materialized.get(accountId);
            long actualPosted = actual == null ? 0 : actual.postedMinor();
            long actualHeld = actual == null ? 0 : actual.heldMinor();
            if (actualPosted != expectedPosted) {
                violations.add("invariant 5: account " + accountById.get(accountId).code()
                        + " posted=" + actualPosted + " but replay says " + expectedPosted);
            }
            if (actualHeld != expectedHeld) {
                violations.add("invariant 5: account " + accountById.get(accountId).code()
                        + " held=" + actualHeld + " but active holds sum to " + expectedHeld);
            }
        }

        // Invariant 6 — available never negative where not allowed.
        for (Map.Entry<UUID, Balance> entry : materialized.entrySet()) {
            Account account = accountById.get(entry.getKey());
            if (account != null && !account.allowNegativeAvailable()
                    && entry.getValue().availableMinor() < 0) {
                violations.add("invariant 6: account " + account.code()
                        + " available=" + entry.getValue().availableMinor());
            }
        }

        // Invariants 3 (append-only) and 4 (idempotent replay) are behavioral:
        // enforced by DB triggers / unique keys and covered by dedicated tests.
        return new Report(violations.isEmpty(), List.copyOf(violations));
    }

    public record Report(boolean healthy, List<String> violations) {
    }
}
