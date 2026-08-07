package io.switchyard.ledger.domain;

import java.util.UUID;

public record Posting(
        UUID id,
        long seq,
        UUID transactionId,
        UUID accountId,
        Direction direction,
        long amountMinor,
        String currency) {
}
