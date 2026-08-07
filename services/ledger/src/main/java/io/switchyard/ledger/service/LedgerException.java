package io.switchyard.ledger.service;

/** Base class for domain failures the API maps to 4xx responses. */
public abstract class LedgerException extends RuntimeException {

    protected LedgerException(String message) {
        super(message);
    }

    public static final class UnknownAccount extends LedgerException {
        public UnknownAccount(String code) {
            super("unknown account: " + code);
        }
    }

    public static final class UnbalancedTransaction extends LedgerException {
        public UnbalancedTransaction(String detail) {
            super("transaction does not balance: " + detail);
        }
    }

    public static final class InvalidEntry extends LedgerException {
        public InvalidEntry(String detail) {
            super("invalid entry: " + detail);
        }
    }

    public static final class InsufficientAvailableBalance extends LedgerException {
        public InsufficientAvailableBalance(String accountCode, long availableMinor) {
            super("insufficient available balance on " + accountCode
                    + " (available=" + availableMinor + ")");
        }
    }

    /** Same idempotency key, different payload — a client bug, never deduplicated. */
    public static final class IdempotencyConflict extends LedgerException {
        public IdempotencyConflict(String key) {
            super("idempotency key reused with a different payload: " + key);
        }
    }

    public static final class UnknownHold extends LedgerException {
        public UnknownHold(String id) {
            super("unknown hold: " + id);
        }
    }

    public static final class HoldNotActive extends LedgerException {
        public HoldNotActive(String id, String status) {
            super("hold " + id + " is not active (status=" + status + ")");
        }
    }
}
