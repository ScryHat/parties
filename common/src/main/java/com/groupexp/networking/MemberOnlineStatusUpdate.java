package com.groupexp.networking;

import java.util.Objects;
import java.util.UUID;

/**
 * A lightweight, incremental notification that one group member went online or offline, sent to
 * every other member of that same group. Cheaper than resending a full {@link GroupSnapshotPayload}
 * for the common case of a member connecting/disconnecting.
 *
 * @param stateVersion the recipient-scoped sequence number; see {@link GroupSyncPayload#stateVersion()}
 * @param memberId     the member whose online status changed
 * @param online       the member's new online status
 */
public record MemberOnlineStatusUpdate(long stateVersion, UUID memberId, boolean online) implements GroupSyncPayload {

    /** Current wire layout version for this payload type. */
    public static final int SCHEMA_VERSION = 1;

    public MemberOnlineStatusUpdate {
        Objects.requireNonNull(memberId, "memberId");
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
        return GroupSyncPayloadType.MEMBER_ONLINE_STATUS;
    }
}
