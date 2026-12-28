package com.groupexp.networking.privatexp;

/**
 * Why a {@link PrivateXpRemovePayload} was sent, so a client-side render hook can react
 * appropriately (e.g. a satisfying "collected" flourish versus simply fading out on expiry) instead
 * of treating every removal identically.
 */
public enum PrivateXpRemoveReason {

    /** The owner collected this allocation; it has already been awarded server-side. */
    COLLECTED,

    /** The owner stayed unreachable (offline, dead, or in another dimension) past the configured
     * reservation lifetime, so the allocation was discarded unclaimed. */
    EXPIRED,

    /** The allocation was discarded for any other reason (e.g. invalid/inconsistent state, or an
     * explicit administrative/group-lifecycle cleanup) before it could be collected or expire. */
    INVALIDATED
}
