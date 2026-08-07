package io.switchyard.ledger.config;

import io.switchyard.ledger.repository.AccountRepository;
import io.switchyard.ledger.repository.BalanceRepository;
import io.switchyard.ledger.repository.HoldRepository;
import io.switchyard.ledger.repository.TransactionRepository;
import io.switchyard.ledger.service.InvariantVerifier;
import io.switchyard.ledger.service.LedgerService;
import io.switchyard.ledger.tx.SerializableTx;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * All ledger components are plain constructor-injected classes; Spring only
 * wires them. This keeps the domain instantiable without a container, which
 * the property-based invariant tests rely on.
 */
@Configuration
public class LedgerConfig {

    @Bean
    AccountRepository accountRepository(JdbcClient jdbc) {
        return new AccountRepository(jdbc);
    }

    @Bean
    TransactionRepository transactionRepository(JdbcClient jdbc) {
        return new TransactionRepository(jdbc);
    }

    @Bean
    HoldRepository holdRepository(JdbcClient jdbc) {
        return new HoldRepository(jdbc);
    }

    @Bean
    BalanceRepository balanceRepository(JdbcClient jdbc) {
        return new BalanceRepository(jdbc);
    }

    @Bean
    SerializableTx serializableTx(PlatformTransactionManager transactionManager) {
        return new SerializableTx(transactionManager, 20);
    }

    @Bean
    LedgerService ledgerService(AccountRepository accounts, TransactionRepository transactions,
                                HoldRepository holds, BalanceRepository balances,
                                SerializableTx tx) {
        return new LedgerService(accounts, transactions, holds, balances, tx);
    }

    @Bean
    InvariantVerifier invariantVerifier(AccountRepository accounts,
                                        TransactionRepository transactions,
                                        HoldRepository holds, BalanceRepository balances) {
        return new InvariantVerifier(accounts, transactions, holds, balances);
    }
}
