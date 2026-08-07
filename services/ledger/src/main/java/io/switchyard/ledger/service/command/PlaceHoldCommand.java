package io.switchyard.ledger.service.command;

import java.time.Instant;

public record PlaceHoldCommand(
        String idempotencyKey,
        String accountCode,
        long amountMinor,
        Instant expiresAt) {
}
