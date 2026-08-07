package io.switchyard.ledger.service.command;

import io.switchyard.ledger.domain.Direction;

public record NewEntry(String accountCode, Direction direction, long amountMinor) {
}
