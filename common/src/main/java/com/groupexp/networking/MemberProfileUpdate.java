package com.groupexp.networking;

import java.util.Objects;
import java.util.UUID;

/**
 * A lightweight, incremental notification that one group member's display name and/or cached skin
 * changed, sent to every other member of that same group.
 *
 * @param stateVersion         the recipient-scoped sequence number; see {@link GroupSyncPayload#stateVersion()}
 * @param memberId             the member whose profile changed
 * @param displayName          the member's new display name; never {@code null} or blank
 * @param skinTextureValue     base64-encoded Mojang skin texture payload, or {@code ""} if unavailable
 * @param skinTextureSignature base64-encoded signature for {@code skinTextureValue}, or {@code ""}
 *                             if unavailable/unsigned
 */
public record MemberProfileUpdate(
        long stateVersion,
        UUID memberId,
        String displayName,
        String skinTextureValue,
        String skinTextureSignature
) implements GroupSyncPayload {

    /** Current wire layout version for this payload type. */
    public static final int SCHEMA_VERSION = 1;

    public MemberProfileUpdate {
        Objects.requireNonNull(memberId, "memberId");
        Objects.requireNonNull(displayName, "displayName");
        Objects.requireNonNull(skinTextureValue, "skinTextureValue");
        Objects.requireNonNull(skinTextureSignature, "skinTextureSignature");
        if (displayName.isBlank()) {
            throw new IllegalArgumentException("displayName must not be blank");
        }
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
        return GroupSyncPayloadType.MEMBER_PROFILE;
    }
}
