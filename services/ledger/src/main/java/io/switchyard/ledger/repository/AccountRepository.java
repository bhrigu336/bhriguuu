package io.switchyard.ledger.repository;

import io.switchyard.ledger.domain.Account;
import io.switchyard.ledger.domain.AccountType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

public class AccountRepository {

    private final JdbcClient jdbc;

    public AccountRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Account create(String code, String name, AccountType type, String currency,
                          boolean allowNegativeAvailable) {
        return jdbc.sql("""
                        INSERT INTO account (code, name, type, currency, allow_negative_available)
                        VALUES (:code, :name, :type, :currency, :allowNegative)
                        RETURNING *
                        """)
                .param("code", code)
                .param("name", name)
                .param("type", type.name())
                .param("currency", currency)
                .param("allowNegative", allowNegativeAvailable)
                .query(AccountRepository::mapRow)
                .single();
    }

    public Optional<Account> findByCode(String code) {
        return jdbc.sql("SELECT * FROM account WHERE code = :code")
                .param("code", code)
                .query(AccountRepository::mapRow)
                .optional();
    }

    public List<Account> findByCodes(List<String> codes) {
        return jdbc.sql("SELECT * FROM account WHERE code IN (:codes) ORDER BY code")
                .param("codes", codes)
                .query(AccountRepository::mapRow)
                .list();
    }

    public List<Account> findAll() {
        return jdbc.sql("SELECT * FROM account ORDER BY code")
                .query(AccountRepository::mapRow)
                .list();
    }

    static Account mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new Account(
                rs.getObject("id", UUID.class),
                rs.getString("code"),
                rs.getString("name"),
                AccountType.valueOf(rs.getString("type")),
                rs.getString("currency"),
                rs.getBoolean("allow_negative_available"),
                rs.getTimestamp("created_at").toInstant());
    }
}
