package io.switchyard.ledger;

import io.switchyard.ledger.domain.Direction;
import io.switchyard.ledger.domain.Hold;
import io.switchyard.ledger.domain.HoldStatus;
import io.switchyard.ledger.service.LedgerException;
import io.switchyard.ledger.service.command.NewEntry;
import io.switchyard.ledger.service.command.PlaceHoldCommand;
import io.switchyard.ledger.service.command.PostTransactionCommand;
import io.switchyard.ledger.support.TestLedger;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Invariant 6: available = posted − active holds, and an authorization hold
 * reserves spending power without moving money — the distinction the
 * blueprint calls "the part everyone gets wrong".
 */
class HoldLifecycleTest {

    private static final long FUNDING = 10_000; // ₹100.00

    private final TestLedger ledger = new TestLedger();

    @BeforeEach
    void setUp() {
        ledger.reset();
        ledger.clearing("cash");
        ledger.liability("cardholder");
        ledger.liability("merchant");
        ledger.service.postTransaction(new PostTransactionCommand(
                "fund", "fund",
                List.of(new NewEntry("cash", Direction.DEBIT, FUNDING),
                        new NewEntry("cardholder", Direction.CREDIT, FUNDING))));
    }

    @Test
    void holdReservesAvailableWithoutMovingMoney() {
        ledger.service.placeHold(new PlaceHoldCommand("h1", "cardholder", 3_000, null));

        var balance = ledger.service.balanceOf("cardholder");
        assertThat(balance.postedMinor()).isEqualTo(FUNDING);   // nothing moved
        assertThat(balance.heldMinor()).isEqualTo(3_000);
        assertThat(balance.availableMinor()).isEqualTo(7_000);  // but less to spend
    }

    @Test
    void holdsCountAgainstAvailability() {
        ledger.service.placeHold(new PlaceHoldCommand("h1", "cardholder", 3_000, null));

        // Only ₹70 available: an ₹80 hold must be declined...
        assertThatThrownBy(() -> ledger.service.placeHold(
                new PlaceHoldCommand("h2", "cardholder", 8_000, null)))
                .isInstanceOf(LedgerException.InsufficientAvailableBalance.class);

        // ...and so must an ₹80 debit, even though posted is still ₹100.
        assertThatThrownBy(() -> ledger.service.postTransaction(new PostTransactionCommand(
                "overspend", "overspend",
                List.of(new NewEntry("cardholder", Direction.DEBIT, 8_000),
                        new NewEntry("merchant", Direction.CREDIT, 8_000)))))
                .isInstanceOf(LedgerException.InsufficientAvailableBalance.class);
    }

    @Test
    void releaseRestoresAvailability() {
        Hold hold = ledger.service.placeHold(new PlaceHoldCommand("h1", "cardholder", 3_000, null));
        Hold released = ledger.service.releaseHold(hold.id());

        assertThat(released.status()).isEqualTo(HoldStatus.RELEASED);
        assertThat(ledger.service.balanceOf("cardholder").availableMinor()).isEqualTo(FUNDING);

        // A finalized hold cannot be finalized again.
        assertThatThrownBy(() -> ledger.service.releaseHold(hold.id()))
                .isInstanceOf(LedgerException.HoldNotActive.class);
    }

    @Test
    void captureMovesHeldMoneyToPostedAtomically() {
        Hold hold = ledger.service.placeHold(new PlaceHoldCommand("h1", "cardholder", 4_000, null));

        var result = ledger.service.captureHold(hold.id(), new PostTransactionCommand(
                "settle-h1", "capture h1",
                List.of(new NewEntry("cardholder", Direction.DEBIT, 4_000),
                        new NewEntry("merchant", Direction.CREDIT, 4_000))));

        assertThat(result.hold().status()).isEqualTo(HoldStatus.CAPTURED);
        assertThat(result.hold().captureTransactionId()).isEqualTo(result.transaction().id());

        var cardholder = ledger.service.balanceOf("cardholder");
        assertThat(cardholder.postedMinor()).isEqualTo(6_000);
        assertThat(cardholder.heldMinor()).isZero();
        assertThat(cardholder.availableMinor()).isEqualTo(6_000);
        assertThat(ledger.service.balanceOf("merchant").postedMinor()).isEqualTo(4_000);

        // Replaying the same capture is idempotent, not an error.
        var replay = ledger.service.captureHold(hold.id(), new PostTransactionCommand(
                "settle-h1", "capture h1",
                List.of(new NewEntry("cardholder", Direction.DEBIT, 4_000),
                        new NewEntry("merchant", Direction.CREDIT, 4_000))));
        assertThat(replay.transaction().id()).isEqualTo(result.transaction().id());
        assertThat(ledger.service.balanceOf("merchant").postedMinor()).isEqualTo(4_000);
    }

    @Test
    void expiredHoldsReleaseTheirReservation() {
        ledger.service.placeHold(new PlaceHoldCommand(
                "h1", "cardholder", 2_500, Instant.now().minusSeconds(60)));
        ledger.service.placeHold(new PlaceHoldCommand(
                "h2", "cardholder", 1_000, Instant.now().plusSeconds(3_600)));

        int expired = ledger.service.expireHolds(Instant.now());

        assertThat(expired).isEqualTo(1);
        var balance = ledger.service.balanceOf("cardholder");
        assertThat(balance.heldMinor()).isEqualTo(1_000); // only the live hold remains
        assertThat(ledger.verifier.verify().violations()).isEmpty();
    }
}
