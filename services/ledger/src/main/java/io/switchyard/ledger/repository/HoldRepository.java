package io.switchyard.ledger.repository;

import io.switchyard.ledger.domain.Hold;
import io.switchyard.ledger.domain.HoldStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

public class HoldRepository {

    private final JdbcClient jdbc;

    public HoldRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Hold insert(String idempotencyKey, String requestHash, UUID accountId,
                       long amountMinor, String currency, Instant expiresAt) {
        return jdbc.sql("""
                        INSERT INTO hold (idempotency_key, request_hash, account_id, amount_minor,
                                          currency, expires_at)
                        VALUES (:key, :hash, :accountId, :amount, :currency, :expiresAt)
                        RETURNING *
                        """)
                .param("key", idempotencyKey)
                .param("hash", requestHash)
                .param("accountId", accountId)
                .param("amount", amountMinor)
                .param("currency", currency)
                .param("expiresAt", expiresAt == null ? null : Timestamp.from(expiresAt),
                        java.sql.Types.TIMESTAMP)
                .query(HoldRepository::mapRow)
                .single();
    }

    public Optional<Hold> findById(UUID id) {
        return jdbc.sql("SELECT * FROM hold WHERE id = :id")
                .param("id", id)
                .query(HoldRepository::mapRow)
                .optional();
    }

    public Optional<StoredHold> findByIdempotencyKey(String key) {
        return jdbc.sql("SELECT * FROM hold WHERE idempotency_key = :key")
                .param("key", key)
                .query((rs, n) -> new StoredHold(mapRow(rs, n), rs.getString("request_hash")))
                .optional();
    }

    public Hold finalizeHold(UUID id, HoldStatus newStatus, UUID captureTransactionId) {
        return jdbc.sql("""
                        UPDATE hold
                        SET status = :status,
                            finalized_at = now(),
                            capture_transaction_id = :captureTxnId
                        WHERE id = :id
                        RETURNING *
                        """)
                .param("status", newStatus.name())
                .param("captureTxnId", captureTransactionId, java.sql.Types.OTHER)
                .param("id", id)
                .query(HoldRepository::mapRow)
                .single();
    }

    public List<Hold> activeExpiredAsOf(Instant now) {
        return jdbc.sql("""
                        SELECT * FROM hold
                        WHERE status = 'ACTIVE' AND expires_at IS NOT NULL AND expires_at <= :now
                        ORDER BY created_at
                        """)
                .param("now", Timestamp.from(now))
                .query(HoldRepository::mapRow)
                .list();
    }

    public List<Hold> allActive() {
        return jdbc.sql("SELECT * FROM hold WHERE status = 'ACTIVE' ORDER BY created_at")
                .query(HoldRepository::mapRow)
                .list();
    }

    static Hold mapRow(ResultSet rs, int rowNum) throws SQLException {
        Timestamp expiresAt = rs.getTimestamp("expires_at");
        Timestamp finalizedAt = rs.getTimestamp("finalized_at");
        return new Hold(
                rs.getObject("id", UUID.class),
                rs.getString("idempotency_key"),
                rs.getObject("account_id", UUID.class),
                rs.getLong("amount_minor"),
                rs.getString("currency"),
                HoldStatus.valueOf(rs.getString("status")),
                rs.getTimestamp("created_at").toInstant(),
                expiresAt == null ? null : expiresAt.toInstant(),
                finalizedAt == null ? null : finalizedAt.toInstant(),
                rs.getObject("capture_transaction_id", UUID.class));
    }

    public record StoredHold(Hold hold, String requestHash) {
    }
}
