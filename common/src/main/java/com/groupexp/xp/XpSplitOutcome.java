package com.groupexp.xp;

/**
 * The reason {@link XpSplitService#resolve} produced a particular {@link XpSplitDecision}, so
 * callers/tests can distinguish "we deliberately preserved vanilla behavior" from "we replaced it
 * with a split" without parsing collections.
 */
public enum XpSplitOutcome {

    /**
     * The event's source was not a mob kill; vanilla behavior is always preserved for these.
     */
    NON_MOB_SOURCE,

    /**
     * The final XP amount was zero or negative; there is nothing to split.
     */
    NON_POSITIVE_XP,

    /**
     * This event's token was already processed once; to stay idempotent, no new allocations are
     * produced and the caller is told to suppress the original spawn so the award is not
     * duplicated.
     */
    DUPLICATE_EVENT,

    /**
     * The killer does not currently belong to any group; vanilla behavior is preserved.
     */
    NO_GROUP,

    /**
     * The killer belongs to a group, but no member of it (possibly not even the killer's own
     * snapshot) is currently online, alive, in the same dimension, and within the configured
     * radius; vanilla behavior is preserved.
     */
    NO_ELIGIBLE_RECIPIENTS,

    /**
     * A defensive safety net: the computed allocations failed to conserve the exact total XP
     * amount. This should never happen given correct inputs, but if it ever does, vanilla
     * behavior is preserved rather than risking XP being created or destroyed.
     */
    INVALID_ALLOCATION,

    /**
     * At least one eligible group member will receive a share of the split XP in place of the
     * vanilla award.
     */
    SPLIT
}
