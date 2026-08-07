package io.switchyard.ledger.repository;

import io.switchyard.ledger.domain.Balance;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

public class BalanceRepository {

    private final JdbcClient jdbc;

    public BalanceRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Applies a delta to an account's materialized balance and returns the
     * resulting balance, creating the row on first touch. Runs inside the
     * caller's serializable transaction.
     *
     * <p>UPDATE-first rather than {@code INSERT ... ON CONFLICT}: PostgreSQL
     * evaluates CHECK constraints on the candidate insert tuple before
     * conflict resolution, so a negative delta against an existing row would
     * spuriously trip {@code held_minor >= 0}.
     */
    public Balance applyDelta(UUID accountId, long postedDeltaMinor, long heldDeltaMinor) {
        var updated = jdbc.sql("""
                        UPDATE account_balance
                        SET posted_minor = posted_minor + :postedDelta,
                            held_minor   = held_minor + :heldDelta,
                            updated_at   = now()
                        WHERE account_id = :accountId
                        RETURNING account_id, posted_minor, held_minor
                        """)
                .param("accountId", accountId)
                .param("postedDelta", postedDeltaMinor)
                .param("heldDelta", heldDeltaMinor)
                .query((rs, n) -> new Balance(
                        rs.getObject("account_id", UUID.class),
                        rs.getLong("posted_minor"),
                        rs.getLong("held_minor")))
                .optional();
        // First touch of this account. Two racing first-touches both reach
        // this INSERT; ON CONFLICT turns the loser into a retryable
        // serialization failure under SSI instead of a hard duplicate-key
        // error that would escape the retry loop.
        return updated.orElseGet(() -> jdbc.sql("""
                        INSERT INTO account_balance (account_id, posted_minor, held_minor, updated_at)
                        VALUES (:accountId, :postedDelta, :heldDelta, now())
                        ON CONFLICT (account_id) DO UPDATE
                        SET posted_minor = account_balance.posted_minor + EXCLUDED.posted_minor,
                            held_minor   = account_balance.held_minor + EXCLUDED.held_minor,
                            updated_at   = now()
                        RETURNING account_id, posted_minor, held_minor
                        """)
                .param("accountId", accountId)
                .param("postedDelta", postedDeltaMinor)
                .param("heldDelta", heldDeltaMinor)
                .query((rs, n) -> new Balance(
                        rs.getObject("account_id", UUID.class),
                        rs.getLong("posted_minor"),
                        rs.getLong("held_minor")))
                .single());
    }

    public Balance get(UUID accountId) {
        return jdbc.sql("""
                        SELECT a.id AS account_id,
                               coalesce(b.posted_minor, 0) AS posted_minor,
                               coalesce(b.held_minor, 0)   AS held_minor
                        FROM account a
                        LEFT JOIN account_balance b ON b.account_id = a.id
                        WHERE a.id = :accountId
                        """)
                .param("accountId", accountId)
                .query((rs, n) -> new Balance(
                        rs.getObject("account_id", UUID.class),
                        rs.getLong("posted_minor"),
                        rs.getLong("held_minor")))
                .single();
    }

    public List<Balance> all() {
        return jdbc.sql("SELECT account_id, posted_minor, held_minor FROM account_balance")
                .query((rs, n) -> new Balance(
                        rs.getObject("account_id", UUID.class),
                        rs.getLong("posted_minor"),
                        rs.getLong("held_minor")))
                .list();
    }
}
