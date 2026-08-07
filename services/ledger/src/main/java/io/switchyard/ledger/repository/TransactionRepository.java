package io.switchyard.ledger.repository;

import io.switchyard.ledger.domain.Direction;
import io.switchyard.ledger.domain.LedgerTransaction;
import io.switchyard.ledger.domain.Posting;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

public class TransactionRepository {

    private final JdbcClient jdbc;

    public TransactionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Inserts the transaction header; postings are inserted separately. */
    public TxnHeader insert(String idempotencyKey, String requestHash, String description) {
        return jdbc.sql("""
                        INSERT INTO ledger_transaction (idempotency_key, request_hash, description)
                        VALUES (:key, :hash, :description)
                        RETURNING id, seq, occurred_at, recorded_at
                        """)
                .param("key", idempotencyKey)
                .param("hash", requestHash)
                .param("description", description)
                .query((rs, n) -> new TxnHeader(
                        rs.getObject("id", UUID.class),
                        rs.getLong("seq"),
                        rs.getTimestamp("occurred_at").toInstant(),
                        rs.getTimestamp("recorded_at").toInstant()))
                .single();
    }

    public void insertPosting(UUID transactionId, UUID accountId, Direction direction,
                              long amountMinor, String currency) {
        jdbc.sql("""
                        INSERT INTO posting (transaction_id, account_id, direction, amount_minor, currency)
                        VALUES (:txnId, :accountId, :direction, :amount, :currency)
                        """)
                .param("txnId", transactionId)
                .param("accountId", accountId)
                .param("direction", direction.name())
                .param("amount", amountMinor)
                .param("currency", currency)
                .update();
    }

    public Optional<StoredTransaction> findByIdempotencyKey(String key) {
        return jdbc.sql("SELECT * FROM ledger_transaction WHERE idempotency_key = :key")
                .param("key", key)
                .query(this::mapStored)
                .optional();
    }

    public Optional<StoredTransaction> findById(UUID id) {
        return jdbc.sql("SELECT * FROM ledger_transaction WHERE id = :id")
                .param("id", id)
                .query(this::mapStored)
                .optional();
    }

    public List<Posting> postingsFor(UUID transactionId) {
        return jdbc.sql("SELECT * FROM posting WHERE transaction_id = :id ORDER BY seq")
                .param("id", transactionId)
                .query(TransactionRepository::mapPosting)
                .list();
    }

    /** Full posting log in insertion order — the replay source for invariant 5. */
    public List<Posting> allPostingsInOrder() {
        return jdbc.sql("SELECT * FROM posting ORDER BY seq")
                .query(TransactionRepository::mapPosting)
                .list();
    }

    private StoredTransaction mapStored(ResultSet rs, int rowNum) throws SQLException {
        return new StoredTransaction(
                new LedgerTransaction(
                        rs.getObject("id", UUID.class),
                        rs.getLong("seq"),
                        rs.getString("idempotency_key"),
                        rs.getString("description"),
                        rs.getTimestamp("occurred_at").toInstant(),
                        rs.getTimestamp("recorded_at").toInstant(),
                        List.of()),
                rs.getString("request_hash"));
    }

    static Posting mapPosting(ResultSet rs, int rowNum) throws SQLException {
        return new Posting(
                rs.getObject("id", UUID.class),
                rs.getLong("seq"),
                rs.getObject("transaction_id", UUID.class),
                rs.getObject("account_id", UUID.class),
                Direction.valueOf(rs.getString("direction")),
                rs.getLong("amount_minor"),
                rs.getString("currency"));
    }

    public record TxnHeader(UUID id, long seq, java.time.Instant occurredAt,
                            java.time.Instant recordedAt) {
    }

    /** A stored transaction header plus the request hash used for idempotency checks. */
    public record StoredTransaction(LedgerTransaction transaction, String requestHash) {
    }
}
