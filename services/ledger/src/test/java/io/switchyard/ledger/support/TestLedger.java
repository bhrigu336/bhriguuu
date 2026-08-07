package io.switchyard.ledger.support;

import io.switchyard.ledger.domain.Account;
import io.switchyard.ledger.domain.AccountType;
import io.switchyard.ledger.repository.AccountRepository;
import io.switchyard.ledger.repository.BalanceRepository;
import io.switchyard.ledger.repository.HoldRepository;
import io.switchyard.ledger.repository.TransactionRepository;
import io.switchyard.ledger.service.InvariantVerifier;
import io.switchyard.ledger.service.LedgerService;
import io.switchyard.ledger.tx.SerializableTx;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

/**
 * Boots the full ledger wiring against the real PostgreSQL test database,
 * without a Spring context — which is exactly why the production classes are
 * plain constructor-injected objects.
 *
 * <p>The schema is migrated once per JVM; {@link #reset()} truncates all
 * tables between scenarios. TRUNCATE does not fire row-level triggers, so it
 * legitimately bypasses the append-only guards that block DELETE.
 */
public final class TestLedger {

    private static final DataSource DATA_SOURCE = createDataSource();

    static {
        Flyway.configure()
                .dataSource(DATA_SOURCE)
                .cleanDisabled(false)
                .load()
                .migrate();
    }

    public final AccountRepository accounts;
    public final TransactionRepository transactions;
    public final HoldRepository holds;
    public final BalanceRepository balances;
    public final LedgerService service;
    public final InvariantVerifier verifier;
    public final JdbcTemplate rawJdbc;

    public TestLedger() {
        JdbcClient jdbc = JdbcClient.create(DATA_SOURCE);
        this.accounts = new AccountRepository(jdbc);
        this.transactions = new TransactionRepository(jdbc);
        this.holds = new HoldRepository(jdbc);
        this.balances = new BalanceRepository(jdbc);
        SerializableTx tx = new SerializableTx(
                new DataSourceTransactionManager(DATA_SOURCE), 30);
        this.service = new LedgerService(accounts, transactions, holds, balances, tx);
        this.verifier = new InvariantVerifier(accounts, transactions, holds, balances);
        this.rawJdbc = new JdbcTemplate(DATA_SOURCE);
    }

    public static DataSource dataSource() {
        return DATA_SOURCE;
    }

    public void reset() {
        rawJdbc.execute("""
                TRUNCATE account, ledger_transaction, posting, hold, account_balance
                RESTART IDENTITY CASCADE
                """);
    }

    public Account asset(String code) {
        return accounts.create(code, code, AccountType.ASSET, "INR", false);
    }

    public Account liability(String code) {
        return accounts.create(code, code, AccountType.LIABILITY, "INR", false);
    }

    /** An internal clearing account that may run negative (e.g. suspense). */
    public Account clearing(String code) {
        return accounts.create(code, code, AccountType.ASSET, "INR", true);
    }

    /**
     * A pooled DataSource, deliberately mirroring what Spring Boot gives the
     * running service. A bare {@code PGSimpleDataSource} opens one physical
     * connection per caller, so the 100-virtual-thread hammer test would
     * exhaust PostgreSQL's {@code max_connections} and fail for reasons that
     * have nothing to do with ledger correctness. Bounding the pool is also
     * more honest: real switches queue on a finite pool, and the test then
     * exercises pool contention and serializable retries together.
     */
    private static DataSource createDataSource() {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(System.getProperty("ledger.test.jdbc-url",
                "jdbc:postgresql://localhost:5432/ledger_test"));
        config.setUsername(System.getProperty("ledger.test.db-user", "switchyard"));
        config.setPassword(System.getProperty("ledger.test.db-password", "switchyard"));
        config.setMaximumPoolSize(32);
        config.setPoolName("switchyard-test");
        return new HikariDataSource(config);
    }
}
