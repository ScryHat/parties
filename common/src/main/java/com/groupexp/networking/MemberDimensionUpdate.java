package com.groupexp.networking;

import java.util.Objects;
import java.util.UUID;

/**
 * A lightweight, incremental notification that one group member changed dimension, sent to every
 * other member of that same group.
 *
 * @param stateVersion the recipient-scoped sequence number; see {@link GroupSyncPayload#stateVersion()}
 * @param memberId     the member whose dimension changed
 * @param dimensionKey the member's new dimension identifier (e.g. {@code "minecraft:the_nether"});
 *                     never {@code null}, but may be {@code ""} if unknown
 */
public record MemberDimensionUpdate(long stateVersion, UUID memberId, String dimensionKey)
        implements GroupSyncPayload {

    /** Current wire layout version for this payload type. */
    public static final int SCHEMA_VERSION = 1;

    public MemberDimensionUpdate {
        Objects.requireNonNull(memberId, "memberId");
        Objects.requireNonNull(dimensionKey, "dimensionKey");
        if (stateVersion < 1) {
            throw new IllegalArgumentException("stateVersion must be positive, but was " + stateVersion);
        }
    }

    @Override
    public int schemaVersion() {
        return SCHEMA_VERSION;
    }

    @Override
    public GroupSyncPayloadType type() {
        return GroupSyncPayloadType.MEMBER_DIMENSION;
    }
}
