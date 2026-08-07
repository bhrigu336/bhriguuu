package io.switchyard.ledger;

import io.switchyard.ledger.domain.Direction;
import io.switchyard.ledger.service.command.NewEntry;
import io.switchyard.ledger.service.command.PlaceHoldCommand;
import io.switchyard.ledger.service.command.PostTransactionCommand;
import io.switchyard.ledger.support.TestLedger;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Invariants 1 and 3 are enforced by the database itself, so even a buggy or
 * malicious code path that bypasses the service layer cannot corrupt the
 * ledger. These tests attack the schema directly.
 */
class DatabaseGuardrailsTest {

    private final TestLedger ledger = new TestLedger();

    @BeforeEach
    void setUp() {
        ledger.reset();
        ledger.clearing("cash");
        ledger.liability("merchant");
        ledger.service.postTransaction(new PostTransactionCommand(
                "seed", "seed",
                List.of(new NewEntry("cash", Direction.DEBIT, 1_000),
                        new NewEntry("merchant", Direction.CREDIT, 1_000))));
    }

    @Test
    void postingsCanNeverBeUpdated() {
        assertThatThrownBy(() ->
                ledger.rawJdbc.update("UPDATE posting SET amount_minor = amount_minor + 1"))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("append-only");
    }

    @Test
    void postingsCanNeverBeDeleted() {
        assertThatThrownBy(() -> ledger.rawJdbc.update("DELETE FROM posting"))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("append-only");
    }

    @Test
    void transactionsCanNeverBeUpdatedOrDeleted() {
        assertThatThrownBy(() ->
                ledger.rawJdbc.update("UPDATE ledger_transaction SET description = 'tampered'"))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> ledger.rawJdbc.update("DELETE FROM ledger_transaction"))
                .hasMessageContaining("append-only");
    }

    @Test
    void holdsCanNeverBeDeletedAndIdentityIsImmutable() {
        ledger.service.placeHold(new PlaceHoldCommand("h1", "merchant", 100, null));
        assertThatThrownBy(() -> ledger.rawJdbc.update("DELETE FROM hold"))
                .hasMessageContaining("never deleted");
        assertThatThrownBy(() -> ledger.rawJdbc.update("UPDATE hold SET amount_minor = 1"))
                .hasMessageContaining("immutable");
    }

    @Test
    void unbalancedTransactionIsRejectedAtCommit() throws SQLException {
        try (Connection conn = TestLedger.dataSource().getConnection()) {
            conn.setAutoCommit(false);
            UUID txnId;
            try (Statement stmt = conn.createStatement()) {
                var rs = stmt.executeQuery("""
                        INSERT INTO ledger_transaction (idempotency_key, request_hash)
                        VALUES ('rogue', 'rogue') RETURNING id
                        """);
                rs.next();
                txnId = rs.getObject(1, UUID.class);
                stmt.executeUpdate("""
                        INSERT INTO posting (transaction_id, account_id, direction, amount_minor, currency)
                        SELECT '%s', id, 'DEBIT', 500, 'INR' FROM account WHERE code = 'cash'
                        """.formatted(txnId));
                stmt.executeUpdate("""
                        INSERT INTO posting (transaction_id, account_id, direction, amount_minor, currency)
                        SELECT '%s', id, 'CREDIT', 400, 'INR' FROM account WHERE code = 'merchant'
                        """.formatted(txnId));
            }
            // The deferred constraint trigger must veto the commit itself.
            assertThatThrownBy(conn::commit)
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("unbalanced");
            conn.rollback();
        }
        assertThat(ledger.verifier.verify().violations()).isEmpty();
    }

    @Test
    void postingCurrencyMustMatchAccountCurrency() {
        assertThatThrownBy(() -> ledger.rawJdbc.update("""
                WITH t AS (
                    INSERT INTO ledger_transaction (idempotency_key, request_hash)
                    VALUES ('fx-rogue', 'fx-rogue') RETURNING id
                )
                INSERT INTO posting (transaction_id, account_id, direction, amount_minor, currency)
                SELECT t.id, a.id, 'DEBIT', 100, 'USD' FROM t, account a WHERE a.code = 'cash'
                """))
                .hasMessageContaining("does not match account currency");
    }
}
