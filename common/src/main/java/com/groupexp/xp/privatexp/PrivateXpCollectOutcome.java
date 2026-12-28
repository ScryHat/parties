package com.groupexp.xp.privatexp;

/**
 * The reason {@link PrivateXpService#attemptCollect} produced a particular
 * {@link PrivateXpCollectResult}, so callers/tests can distinguish success from every rejection
 * case without parsing messages.
 */
public enum PrivateXpCollectOutcome {

    /**
     * The requester was the allocation's owner, currently reachable, and within the pickup radius
     * of the allocation's current position; it has been removed and awarded.
     */
    COLLECTED,

    /**
     * No allocation exists with the given id (already collected, expired, or never existed).
     */
    NOT_FOUND,

    /**
     * The requester is not the allocation's assigned owner. Private XP can only ever be collected
     * by the player it was assigned to.
     */
    NOT_OWNER,

    /**
     * The owner's own snapshot reports them offline, dead, or in a different dimension than the
     * allocation, so no collection can be authorized regardless of claimed proximity.
     */
    OWNER_UNREACHABLE,

    /**
     * The owner is reachable, but not within the pickup radius of the allocation's current
     * position.
     */
    TOO_FAR
}
