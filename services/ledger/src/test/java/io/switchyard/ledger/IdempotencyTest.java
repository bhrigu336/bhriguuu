package io.switchyard.ledger;

import io.switchyard.ledger.domain.Direction;
import io.switchyard.ledger.domain.LedgerTransaction;
import io.switchyard.ledger.service.LedgerException;
import io.switchyard.ledger.service.command.NewEntry;
import io.switchyard.ledger.service.command.PlaceHoldCommand;
import io.switchyard.ledger.service.command.PostTransactionCommand;
import io.switchyard.ledger.support.TestLedger;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Invariant 4: replaying the same idempotency key N times produces exactly
 * one set of postings — and a reused key with a different payload is a
 * client bug that must be rejected loudly, never silently deduplicated.
 */
class IdempotencyTest {

    private final TestLedger ledger = new TestLedger();

    @BeforeEach
    void setUp() {
        ledger.reset();
        ledger.clearing("cash");
        ledger.liability("merchant");
    }

    @Test
    void replayingTheSameCommandTenTimesPostsOnce() {
        var command = new PostTransactionCommand(
                "txn-1", "one payment",
                List.of(new NewEntry("cash", Direction.DEBIT, 500),
                        new NewEntry("merchant", Direction.CREDIT, 500)));

        LedgerTransaction first = ledger.service.postTransaction(command);
        for (int i = 0; i < 9; i++) {
            assertThat(ledger.service.postTransaction(command).id()).isEqualTo(first.id());
        }

        Integer postingCount = ledger.rawJdbc.queryForObject(
                "SELECT count(*) FROM posting", Integer.class);
        assertThat(postingCount).isEqualTo(2);
        assertThat(ledger.service.balanceOf("merchant").postedMinor()).isEqualTo(500);
    }

    @Test
    void reusedKeyWithDifferentPayloadIsRejected() {
        ledger.service.postTransaction(new PostTransactionCommand(
                "txn-1", "original",
                List.of(new NewEntry("cash", Direction.DEBIT, 500),
                        new NewEntry("merchant", Direction.CREDIT, 500))));

        assertThatThrownBy(() -> ledger.service.postTransaction(new PostTransactionCommand(
                "txn-1", "same key, different amount",
                List.of(new NewEntry("cash", Direction.DEBIT, 900),
                        new NewEntry("merchant", Direction.CREDIT, 900)))))
                .isInstanceOf(LedgerException.IdempotencyConflict.class);
    }

    @Test
    void holdPlacementIsIdempotentToo() {
        ledger.service.postTransaction(new PostTransactionCommand(
                "fund", "fund",
                List.of(new NewEntry("cash", Direction.DEBIT, 10_000),
                        new NewEntry("merchant", Direction.CREDIT, 10_000))));

        var command = new PlaceHoldCommand("hold-1", "merchant", 1_000, null);
        var first = ledger.service.placeHold(command);
        var replay = ledger.service.placeHold(command);

        assertThat(replay.id()).isEqualTo(first.id());
        assertThat(ledger.service.balanceOf("merchant").heldMinor()).isEqualTo(1_000);

        assertThatThrownBy(() -> ledger.service.placeHold(
                new PlaceHoldCommand("hold-1", "merchant", 2_000, null)))
                .isInstanceOf(LedgerException.IdempotencyConflict.class);
    }
}
