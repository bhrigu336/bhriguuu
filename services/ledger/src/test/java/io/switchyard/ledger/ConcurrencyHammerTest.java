package io.switchyard.ledger;

import io.switchyard.ledger.domain.Balance;
import io.switchyard.ledger.domain.Direction;
import io.switchyard.ledger.service.LedgerException;
import io.switchyard.ledger.service.command.NewEntry;
import io.switchyard.ledger.service.command.PostTransactionCommand;
import io.switchyard.ledger.support.TestLedger;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.ConcurrencyFailureException;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Blueprint §16, week two: hammer one account from 100 virtual threads and
 * prove there are no lost updates and no negative available balance.
 */
class ConcurrencyHammerTest {

    private static final long FUNDING = 25_000;    // ₹250.00
    private static final long SPEND = 500;         // ₹5.00 per attempt
    private static final int THREADS = 100;        // only 50 can succeed

    private final TestLedger ledger = new TestLedger();

    @BeforeEach
    void setUp() {
        ledger.reset();
        ledger.clearing("cash");
        ledger.liability("cardholder");
        ledger.liability("merchant");
        ledger.service.postTransaction(new PostTransactionCommand(
                "fund", "initial funding",
                List.of(new NewEntry("cash", Direction.DEBIT, FUNDING),
                        new NewEntry("cardholder", Direction.CREDIT, FUNDING))));
    }

    @Test
    void hundredVirtualThreadsCannotOverspendOrLoseUpdates() throws Exception {
        AtomicInteger approved = new AtomicInteger();
        AtomicInteger declined = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        List<java.util.concurrent.Future<?>> outcomes = new java.util.ArrayList<>();

        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < THREADS; i++) {
                int n = i;
                outcomes.add(pool.submit(() -> {
                    start.await();
                    var command = new PostTransactionCommand(
                            "spend-" + n, "spend attempt " + n,
                            List.of(new NewEntry("cardholder", Direction.DEBIT, SPEND),
                                    new NewEntry("merchant", Direction.CREDIT, SPEND)));
                    // Retry serialization exhaustion at the caller level so the
                    // outcome of every attempt is deterministic: approved or
                    // genuinely declined for insufficient funds.
                    while (true) {
                        try {
                            ledger.service.postTransaction(command);
                            approved.incrementAndGet();
                            return null;
                        } catch (LedgerException.InsufficientAvailableBalance e) {
                            declined.incrementAndGet();
                            return null;
                        } catch (ConcurrencyFailureException retry) {
                            // loop
                        }
                    }
                }));
            }
            start.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(5, TimeUnit.MINUTES)).isTrue();
        }

        // Surface anything a worker threw. Without this, an unexpected
        // exception is swallowed by its Future and shows up only as a
        // confusing count mismatch.
        for (var outcome : outcomes) {
            outcome.get();
        }

        assertThat(approved.get()).isEqualTo((int) (FUNDING / SPEND)); // exactly 50
        assertThat(declined.get()).isEqualTo(THREADS - approved.get());

        Balance cardholder = ledger.service.balanceOf("cardholder");
        Balance merchant = ledger.service.balanceOf("merchant");
        assertThat(cardholder.postedMinor()).isZero();          // spent to exactly zero
        assertThat(cardholder.availableMinor()).isZero();       // never negative
        assertThat(merchant.postedMinor()).isEqualTo(FUNDING);  // no lost updates

        var report = ledger.verifier.verify();
        assertThat(report.violations()).isEmpty();
    }

    @Test
    void concurrentReplaysOfOneIdempotencyKeyProduceExactlyOneTransaction() throws Exception {
        var command = new PostTransactionCommand(
                "dup", "everyone sends this at once",
                List.of(new NewEntry("cardholder", Direction.DEBIT, SPEND),
                        new NewEntry("merchant", Direction.CREDIT, SPEND)));

        Set<UUID> transactionIds = ConcurrentHashMap.newKeySet();
        CountDownLatch start = new CountDownLatch(1);
        List<java.util.concurrent.Future<?>> outcomes = new java.util.ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 40; i++) {
                outcomes.add(pool.submit(() -> {
                    start.await();
                    while (true) {
                        try {
                            transactionIds.add(ledger.service.postTransaction(command).id());
                            return null;
                        } catch (ConcurrencyFailureException retry) {
                            // loop
                        }
                    }
                }));
            }
            start.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(5, TimeUnit.MINUTES)).isTrue();
        }
        for (var outcome : outcomes) {
            outcome.get();
        }

        assertThat(transactionIds).hasSize(1); // invariant 4, under contention
        UUID txnId = transactionIds.iterator().next();
        assertThat(ledger.transactions.postingsFor(txnId)).hasSize(2);
        assertThat(ledger.service.balanceOf("merchant").postedMinor()).isEqualTo(SPEND);
    }
}
