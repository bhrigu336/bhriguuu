package io.switchyard.ledger;

import io.switchyard.ledger.domain.Account;
import io.switchyard.ledger.domain.Balance;
import io.switchyard.ledger.domain.Direction;
import io.switchyard.ledger.domain.Posting;
import io.switchyard.ledger.service.command.NewEntry;
import io.switchyard.ledger.service.command.PlaceHoldCommand;
import io.switchyard.ledger.service.command.PostTransactionCommand;
import io.switchyard.ledger.support.TestLedger;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Invariant 5, at scale: the posting log ordered by {@code seq} is the whole
 * truth. Fold it from genesis and you must land on exactly the materialized
 * balances — otherwise the ledger has state that no audit trail explains.
 */
class ReplayFromGenesisTest {

    private static final int MERCHANTS = 10;
    private static final int PAYMENTS = 5_000;

    private final TestLedger ledger = new TestLedger();

    @Test
    void foldingTenThousandPostingsReproducesEveryBalanceExactly() {
        ledger.reset();
        ledger.clearing("cash");
        for (int m = 0; m < MERCHANTS; m++) {
            ledger.liability("merchant-" + m);
            // An opening reserve float, as a real acquirer holds per merchant.
            // Without it the very first refund or hold would correctly be
            // rejected by invariant 6 — the ledger refusing to reserve money
            // that isn't there.
            ledger.service.postTransaction(new PostTransactionCommand(
                    "float-" + m, "opening reserve",
                    List.of(new NewEntry("cash", Direction.DEBIT, 1_000_000),
                            new NewEntry("merchant-" + m, Direction.CREDIT, 1_000_000))));
        }

        // A believable mixed workload: payments, refunds, and holds that are
        // variously captured, released and left outstanding.
        for (int i = 0; i < PAYMENTS; i++) {
            String merchant = "merchant-" + (i % MERCHANTS);
            long amount = 100 + (i % 977);
            ledger.service.postTransaction(new PostTransactionCommand(
                    "pay-" + i, "payment " + i,
                    List.of(new NewEntry("cash", Direction.DEBIT, amount),
                            new NewEntry(merchant, Direction.CREDIT, amount))));

            if (i % 7 == 0) { // refund: a forward reversing entry, never an edit
                ledger.service.postTransaction(new PostTransactionCommand(
                        "refund-" + i, "refund " + i,
                        List.of(new NewEntry(merchant, Direction.DEBIT, amount),
                                new NewEntry("cash", Direction.CREDIT, amount))));
            }
            if (i % 11 == 0) {
                var hold = ledger.service.placeHold(new PlaceHoldCommand(
                        "hold-" + i, merchant, 50, null));
                if (i % 33 == 0) {
                    ledger.service.captureHold(hold.id(), new PostTransactionCommand(
                            "capture-" + i, "capture " + i,
                            List.of(new NewEntry(merchant, Direction.DEBIT, 50),
                                    new NewEntry("cash", Direction.CREDIT, 50))));
                } else if (i % 22 == 0) {
                    ledger.service.releaseHold(hold.id());
                }
                // the rest stay outstanding, so held_minor is non-trivial
            }
        }

        List<Posting> log = ledger.transactions.allPostingsInOrder();
        assertThat(log.size()).isGreaterThan(10_000);

        // Fold the log from genesis, independently of any stored balance.
        Map<UUID, Account> accountsById = ledger.accounts.findAll().stream()
                .collect(Collectors.toMap(Account::id, Function.identity()));
        Map<UUID, Long> replayed = new HashMap<>();
        for (Posting posting : log) {
            Account account = accountsById.get(posting.accountId());
            replayed.merge(posting.accountId(),
                    account.type().signedDelta(posting.direction(), posting.amountMinor()),
                    Long::sum);
        }

        for (Account account : accountsById.values()) {
            Balance stored = ledger.balances.get(account.id());
            assertThat(stored.postedMinor())
                    .as("replayed balance for %s", account.code())
                    .isEqualTo(replayed.getOrDefault(account.id(), 0L));
        }

        // And the whole system still nets to zero, with every other invariant intact.
        long systemNet = log.stream()
                .mapToLong(p -> p.direction() == Direction.DEBIT ? p.amountMinor() : -p.amountMinor())
                .sum();
        assertThat(systemNet).isZero();
        assertThat(ledger.verifier.verify().violations()).isEmpty();
    }
}
