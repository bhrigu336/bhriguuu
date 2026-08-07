package io.switchyard.ledger.domain;

import java.util.UUID;

/**
 * Materialized balance for one account, in the account's normal-side sign
 * convention. Invariant 6: {@code available = posted - held}.
 */
public record Balance(UUID accountId, long postedMinor, long heldMinor) {

    public long availableMinor() {
        return postedMinor - heldMinor;
    }
}
