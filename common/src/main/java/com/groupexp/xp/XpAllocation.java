package com.groupexp.xp;

import java.util.Objects;
import java.util.UUID;

/**
 * A single recipient's share of a split experience award: strictly positive, never zero or
 * negative -- {@link XpAllocationCalculator} simply omits any recipient whose computed share
 * would be zero rather than constructing a meaningless allocation for them.
 *
 * @param recipientId the receiving player's UUID
 * @param amount      the XP to award them; always strictly positive
 */
public record XpAllocation(UUID recipientId, int amount) {

    public XpAllocation {
        Objects.requireNonNull(recipientId, "recipientId");
        if (amount <= 0) {
            throw new IllegalArgumentException("amount must be positive, but was " + amount);
        }
    }
}
