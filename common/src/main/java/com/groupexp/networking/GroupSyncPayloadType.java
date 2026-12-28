package com.groupexp.networking;

import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The wire discriminator for every {@link GroupSyncPayload} subtype, written first so a generic
 * decoder can dispatch to the right {@link com.groupexp.networking.codec.PayloadCodec} without any
 * loader-specific packet registration. Ids are small, stable, and must never be reused for a
 * different meaning once shipped, since older clients/servers may still send them.
 */
public enum GroupSyncPayloadType {

    /** A full, self-contained view of the receiving player's own group; see {@link GroupSnapshotPayload}. */
    SNAPSHOT(0),

    /** One member's online/offline transition; see {@link MemberOnlineStatusUpdate}. */
    MEMBER_ONLINE_STATUS(1),

    /** One member's dimension change; see {@link MemberDimensionUpdate}. */
    MEMBER_DIMENSION(2),

    /** One member's display name/skin change; see {@link MemberProfileUpdate}. */
    MEMBER_PROFILE(3),

    /** One member's coalesced health change; see {@link MemberHealthUpdate}. */
    MEMBER_HEALTH(4),

    /** One member's complete set of active status effects; see {@link MemberEffectsUpdate}. */
    MEMBER_EFFECTS(5);

    private static final Map<Integer, GroupSyncPayloadType> BY_ID = Stream.of(values())
            .collect(Collectors.toUnmodifiableMap(GroupSyncPayloadType::id, type -> type));

    private final int id;

    GroupSyncPayloadType(int id) {
        this.id = id;
    }

    /**
     * @return the stable, compact wire id for this payload type
     */
    public int id() {
        return id;
    }

    /**
     * @param id a previously-encoded {@link #id()}
     * @return the matching type
     * @throws PayloadDecodeException if {@code id} does not match any known payload type (e.g. it
     * was written by a newer build of the mod)
     */
    public static GroupSyncPayloadType fromId(int id) {
        GroupSyncPayloadType type = BY_ID.get(id);
        if (type == null) {
            throw new PayloadDecodeException("Unknown group sync payload type id " + id);
        }
        return type;
    }
}
