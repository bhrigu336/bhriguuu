package io.switchyard.ledger.domain;

/**
 * Standard double-entry account classes. The "normal side" determines the
 * sign convention for {@code account_balance.posted_minor}: a debit-normal
 * account's balance grows with debits, a credit-normal account's with credits.
 */
public enum AccountType {
    ASSET(true),
    EXPENSE(true),
    LIABILITY(false),
    INCOME(false),
    EQUITY(false);

    private final boolean debitNormal;

    AccountType(boolean debitNormal) {
        this.debitNormal = debitNormal;
    }

    public boolean isDebitNormal() {
        return debitNormal;
    }

    /** Signed contribution of a posting to this account's normal-side balance. */
    public long signedDelta(Direction direction, long amountMinor) {
        boolean increases = (direction == Direction.DEBIT) == debitNormal;
        return increases ? amountMinor : -amountMinor;
    }
}
