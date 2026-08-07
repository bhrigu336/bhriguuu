package io.switchyard.ledger.tx;

import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs work in a SERIALIZABLE transaction, retrying on serialization
 * failures (SQLSTATE 40001) and deadlocks (40P01) with jittered backoff.
 *
 * <p>Serializable isolation is the correctness backbone of the ledger
 * (see ADR-001): PostgreSQL aborts any interleaving it cannot prove
 * equivalent to some serial order, and the only correct response is to
 * retry the whole unit of work.
 */
public class SerializableTx {

    private static final Logger log = LoggerFactory.getLogger(SerializableTx.class);

    private final TransactionTemplate template;
    private final int maxAttempts;

    public SerializableTx(PlatformTransactionManager transactionManager, int maxAttempts) {
        this.template = new TransactionTemplate(transactionManager);
        this.template.setIsolationLevel(TransactionDefinition.ISOLATION_SERIALIZABLE);
        this.template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.maxAttempts = maxAttempts;
    }

    public <T> T execute(Supplier<T> work) {
        ConcurrencyFailureException last = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                return template.execute(status -> work.get());
            } catch (ConcurrencyFailureException e) {
                last = e;
                backoff(attempt);
            }
        }
        log.warn("serializable transaction failed after {} attempts", maxAttempts, last);
        throw last;
    }

    private void backoff(int attempt) {
        long base = Math.min(200, 2L << Math.min(attempt, 6));
        long jitter = ThreadLocalRandom.current().nextLong(base + 1);
        try {
            Thread.sleep(jitter);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted during transaction retry", ie);
        }
    }
}
