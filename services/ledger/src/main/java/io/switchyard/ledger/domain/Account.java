package io.switchyard.ledger.domain;

import java.time.Instant;
import java.util.UUID;

public record Account(
        UUID id,
        String code,
        String name,
        AccountType type,
        String currency,
        boolean allowNegativeAvailable,
        Instant createdAt) {
}
