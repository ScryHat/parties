package com.groupexp.networking;

import java.util.Objects;
import java.util.UUID;

/**
 * A lightweight, incremental notification that one group member's health changed, sent to every
 * other member of that same group. Health changes very frequently (regeneration, combat, etc.), so
 * the server-side coordinator coalesces and rate-limits these -- see {@code GroupSyncCoordinator}
 * -- instead of emitting one per tick; only the latest value within a coalescing window is ever
 * sent.
 *
 * @param stateVersion the recipient-scoped sequence number; see {@link GroupSyncPayload#stateVersion()}
 * @param memberId     the member whose health changed
 * @param health       the member's current health at the time this update was flushed
 * @param maxHealth    the member's maximum health at the time this update was flushed
 */
public record MemberHealthUpdate(long stateVersion, UUID memberId, float health, float maxHealth)
        implements GroupSyncPayload {

    /** Current wire layout version for this payload type. */
    public static final int SCHEMA_VERSION = 1;

    public MemberHealthUpdate {
        Objects.requireNonNull(memberId, "memberId");
        if (stateVersion < 1) {
            throw new IllegalArgumentException("stateVersion must be positive, but was " + stateVersion);
        }
        if (!Float.isFinite(health) || health < 0f) {
            throw new IllegalArgumentException("health must be finite and non-negative, but was " + health);
        }
        if (!Float.isFinite(maxHealth) || maxHealth < 0f) {
            throw new IllegalArgumentException("maxHealth must be finite and non-negative, but was " + maxHealth);
        }
    }

    @Override
    public int schemaVersion() {
        return SCHEMA_VERSION;
    }

    @Override
    public GroupSyncPayloadType type() {
        return GroupSyncPayloadType.MEMBER_HEALTH;
    }
}
