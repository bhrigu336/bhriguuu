package io.switchyard.ledger.service.command;

import java.util.List;

public record PostTransactionCommand(
        String idempotencyKey,
        String description,
        List<NewEntry> entries) {
}
