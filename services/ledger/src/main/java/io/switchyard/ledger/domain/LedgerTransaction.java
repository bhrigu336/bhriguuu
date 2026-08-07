package io.switchyard.ledger.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record LedgerTransaction(
        UUID id,
        long seq,
        String idempotencyKey,
        String description,
        Instant occurredAt,
        Instant recordedAt,
        List<Posting> postings) {
}
