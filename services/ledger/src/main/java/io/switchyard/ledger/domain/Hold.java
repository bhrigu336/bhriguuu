package io.switchyard.ledger.domain;

import java.time.Instant;
import java.util.UUID;

public record Hold(
        UUID id,
        String idempotencyKey,
        UUID accountId,
        long amountMinor,
        String currency,
        HoldStatus status,
        Instant createdAt,
        Instant expiresAt,
        Instant finalizedAt,
        UUID captureTransactionId) {
}
