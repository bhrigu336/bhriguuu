package io.switchyard.ledger;

import io.switchyard.ledger.support.TestLedger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end wiring check over HTTP: accounts → transaction → balance →
 * invariant report. The heavy correctness testing lives in the dedicated
 * suites; this proves the Spring surface serves them.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LedgerApiSmokeTest {

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> System.getProperty("ledger.test.jdbc-url"));
        registry.add("spring.datasource.username",
                () -> System.getProperty("ledger.test.db-user"));
        registry.add("spring.datasource.password",
                () -> System.getProperty("ledger.test.db-password"));
    }

    @BeforeAll
    static void cleanDatabase() {
        new TestLedger().reset();
    }

    @Autowired
    TestRestTemplate http;

    @Test
    void fullHappyPathOverHttp() {
        record AccountBody(String code, String name, String type, String currency,
                           Boolean allowNegativeAvailable) {
        }
        assertThat(http.postForEntity("/accounts",
                new AccountBody("api-cash", "Cash", "ASSET", "INR", true), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(http.postForEntity("/accounts",
                new AccountBody("api-merchant", "Merchant", "LIABILITY", "INR", false), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.CREATED);

        String txn = """
                {
                  "idempotencyKey": "api-txn-1",
                  "description": "first API payment",
                  "entries": [
                    {"accountCode": "api-cash", "direction": "DEBIT", "amountMinor": 750},
                    {"accountCode": "api-merchant", "direction": "CREDIT", "amountMinor": 750}
                  ]
                }
                """;
        var headers = new org.springframework.http.HttpHeaders();
        headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
        var response = http.postForEntity("/transactions",
                new org.springframework.http.HttpEntity<>(txn, headers), String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        var balance = http.getForEntity("/accounts/api-merchant/balance", String.class);
        assertThat(balance.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(balance.getBody()).contains("\"postedMinor\":750");

        var invariants = http.getForEntity("/admin/invariants", String.class);
        assertThat(invariants.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(invariants.getBody()).contains("\"healthy\":true");
    }

    @Test
    void unbalancedTransactionIsRejectedWith422() {
        String bad = """
                {
                  "idempotencyKey": "api-bad-1",
                  "entries": [
                    {"accountCode": "api-cash", "direction": "DEBIT", "amountMinor": 100},
                    {"accountCode": "api-merchant", "direction": "CREDIT", "amountMinor": 99}
                  ]
                }
                """;
        var headers = new org.springframework.http.HttpHeaders();
        headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
        var response = http.postForEntity("/transactions",
                new org.springframework.http.HttpEntity<>(bad, headers), String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }
}
