plugins {
    java
    id("org.springframework.boot") version "3.5.4"
    id("io.spring.dependency-management") version "1.1.7"
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-actuator")

    implementation("org.flywaydb:flyway-core")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("net.jqwik:jqwik:1.9.2")
    testImplementation("org.postgresql:postgresql")
}

tasks.test {
    // The invariant suite runs against a real PostgreSQL instance.
    // Locally: the ledger_test database on localhost. CI: the workflow's
    // postgres service. Override via LEDGER_TEST_JDBC_URL.
    systemProperty(
        "ledger.test.jdbc-url",
        System.getenv("LEDGER_TEST_JDBC_URL") ?: "jdbc:postgresql://localhost:5432/ledger_test"
    )
    systemProperty("ledger.test.db-user", System.getenv("LEDGER_TEST_DB_USER") ?: "switchyard")
    systemProperty("ledger.test.db-password", System.getenv("LEDGER_TEST_DB_PASSWORD") ?: "switchyard")
}
