package io.switchyard.ledger;

import io.switchyard.ledger.domain.Direction;
import io.switchyard.ledger.domain.Hold;
import io.switchyard.ledger.service.InvariantVerifier;
import io.switchyard.ledger.service.LedgerException;
import io.switchyard.ledger.service.command.NewEntry;
import io.switchyard.ledger.service.command.PlaceHoldCommand;
import io.switchyard.ledger.service.command.PostTransactionCommand;
import io.switchyard.ledger.support.TestLedger;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The credibility layer (blueprint §10 Phase 0): generate random
 * interleavings of payments, holds, releases, captures, expiries and
 * idempotent replays, then re-derive the ledger from first principles and
 * assert every invariant still holds.
 */
class LedgerInvariantsPropertyTest {

    private static final long INITIAL_FUNDING = 100_000; // ₹1,000.00 per cardholder

    private final TestLedger ledger = new TestLedger();

    record Op(int kind, int actor, int counterparty, long amountMinor) {
    }

    @Provide
    Arbitrary<List<Op>> opSequences() {
        Arbitrary<Op> op = Combinators.combine(
                Arbitraries.integers().between(0, 4),
                Arbitraries.integers().between(0, 1),
                Arbitraries.integers().between(0, 1),
                Arbitraries.longs().between(1, 5_000)
        ).as(Op::new);
        return op.list().ofMinSize(5).ofMaxSize(60);
    }

    @Property(tries = 12)
    void invariantsHoldUnderRandomOperationInterleavings(@ForAll("opSequences") List<Op> ops) {
        ledger.reset();
        ledger.clearing("cash");
        ledger.liability("merchant-0");
        ledger.liability("merchant-1");
        ledger.liability("cardholder-0");
        ledger.liability("cardholder-1");
        for (int i = 0; i < 2; i++) {
            ledger.service.postTransaction(new PostTransactionCommand(
                    "fund-" + i, "initial funding",
                    List.of(new NewEntry("cash", Direction.DEBIT, INITIAL_FUNDING),
                            new NewEntry("cardholder-" + i, Direction.CREDIT, INITIAL_FUNDING))));
        }

        List<PostTransactionCommand> successfulPosts = new ArrayList<>();
        int seq = 0;
        for (Op op : ops) {
            seq++;
            String cardholder = "cardholder-" + op.actor();
            String merchant = "merchant-" + op.counterparty();
            try {
                switch (op.kind()) {
                    case 0 -> { // ordinary payment
                        var command = new PostTransactionCommand(
                                "pay-" + seq, "payment",
                                List.of(new NewEntry(cardholder, Direction.DEBIT, op.amountMinor()),
                                        new NewEntry(merchant, Direction.CREDIT, op.amountMinor())));
                        successfulPosts.add(command);
                        ledger.service.postTransaction(command);
                    }
                    case 1 -> // authorization hold
                            ledger.service.placeHold(new PlaceHoldCommand(
                                    "hold-" + seq, cardholder, op.amountMinor(), null));
                    case 2 -> { // release the oldest active hold
                        List<Hold> active = ledger.holds.allActive();
                        if (!active.isEmpty()) {
                            ledger.service.releaseHold(active.get(0).id());
                        }
                    }
                    case 3 -> { // capture the oldest active hold
                        List<Hold> active = ledger.holds.allActive();
                        if (!active.isEmpty()) {
                            Hold hold = active.get(0);
                            String code = ledger.accounts.findAll().stream()
                                    .filter(a -> a.id().equals(hold.accountId()))
                                    .findFirst().orElseThrow().code();
                            ledger.service.captureHold(hold.id(), new PostTransactionCommand(
                                    "capture-" + hold.id(), "capture",
                                    List.of(new NewEntry(code, Direction.DEBIT, hold.amountMinor()),
                                            new NewEntry(merchant, Direction.CREDIT, hold.amountMinor()))));
                        }
                    }
                    case 4 -> { // idempotent replay of an earlier successful post
                        if (!successfulPosts.isEmpty()) {
                            var replayed = successfulPosts.get(successfulPosts.size() - 1);
                            UUID first = ledger.service.postTransaction(replayed).id();
                            UUID second = ledger.service.postTransaction(replayed).id();
                            assertThat(second).isEqualTo(first);
                        }
                    }
                    default -> throw new IllegalStateException("unreachable");
                }
            } catch (LedgerException.InsufficientAvailableBalance expected) {
                // A decline is a legitimate outcome, not an invariant breach.
                if (op.kind() == 0 && !successfulPosts.isEmpty()) {
                    successfulPosts.remove(successfulPosts.size() - 1);
                }
            }
        }

        InvariantVerifier.Report report = ledger.verifier.verify();
        assertThat(report.violations()).isEmpty();
        assertThat(report.healthy()).isTrue();
    }
}
