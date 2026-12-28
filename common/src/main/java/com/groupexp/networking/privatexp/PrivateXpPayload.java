package com.groupexp.networking.privatexp;

/**
 * Common contract for every payload exchanged between the server-side private XP synchronization
 * coordinator and a client's local {@code ClientPrivateXpStore}, exclusively about a single
 * player's own owner-exclusive experience allocations.
 * <p>
 * Deliberately independent from {@code com.groupexp.networking.GroupSyncPayload}: every instance of
 * this type must only ever be delivered to the one player who owns the allocation it concerns (see
 * {@link PrivateXpTransport}), whereas group sync payloads are broadcast to every member of a
 * group. Keeping the two hierarchies separate makes that exclusivity impossible to violate by
 * accident (e.g. by reusing a broadcast helper meant for group members).
 * <p>
 * Like {@code GroupSyncPayload}, every payload carries a {@link #stateVersion()} -- a
 * per-recipient, strictly increasing sequence number assigned by the sender when the payload is
 * created, letting {@code ClientPrivateXpStore} safely discard stale or out-of-order deliveries --
 * and a {@link #schemaVersion()}, a small constant fixed per concrete payload type identifying its
 * wire layout.
 * <p>
 * Free of any Minecraft or loader dependency so it can be shared unchanged by every loader module;
 * see {@code com.groupexp.networking.privatexp.codec} for the matching dependency-free codecs and
 * {@code com.groupexp.networking.privatexp.sync} for the coordinator/store that produce and consume
 * these payloads.
 */
public sealed interface PrivateXpPayload
        permits PrivateXpSpawnPayload, PrivateXpUpdatePayload, PrivateXpBatchUpdatePayload, PrivateXpRemovePayload {

    /**
     * @return the wire layout version of this concrete payload type; fixed per type
     */
    int schemaVersion();

    /**
     * @return the per-recipient, strictly increasing sequence number assigned when this payload
     * was created; used to detect and discard stale or out-of-order deliveries
     */
    long stateVersion();

    /**
     * @return the wire discriminator for this payload's concrete type
     */
    PrivateXpPayloadType type();
}
