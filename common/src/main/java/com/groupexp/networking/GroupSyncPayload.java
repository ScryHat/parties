package com.groupexp.networking;

/**
 * Common contract for every payload exchanged between the server-side group synchronization
 * coordinator and a client's local group state store.
 * <p>
 * Every payload carries a {@link #stateVersion()}: a per-recipient, strictly increasing sequence
 * number assigned by the sender (see {@code GroupSyncCoordinator}) when the payload is created.
 * Receivers (see {@code ClientGroupStateStore}) use it to safely discard stale or out-of-order
 * deliveries -- a payload is only applied if its {@link #stateVersion()} is strictly greater than
 * the last one successfully applied. The very first payload a fresh connection ever receives uses
 * sequence {@code 1}, so a client that has not yet applied anything (sequence {@code 0}) always
 * accepts it.
 * <p>
 * Every payload also carries a {@link #schemaVersion()}: a small constant, fixed per concrete
 * payload type, that identifies the wire layout used to encode it. This is independent of
 * {@link #stateVersion()} and lets a decoder recognize (and reject) a payload encoded by a future,
 * incompatible build of the mod instead of silently misreading it.
 * <p>
 * This type is deliberately free of any Minecraft or loader dependency so it can be shared
 * unchanged by every loader module; see {@code com.groupexp.networking.codec} for the matching
 * dependency-free codecs and {@code com.groupexp.networking.sync} for the coordinator/store that
 * produce and consume these payloads.
 */
public sealed interface GroupSyncPayload
        permits GroupSnapshotPayload, MemberOnlineStatusUpdate, MemberDimensionUpdate, MemberProfileUpdate,
        MemberHealthUpdate, MemberEffectsUpdate {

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
    GroupSyncPayloadType type();
}
