package com.groupexp.networking;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * A lightweight, incremental notification that one group member's set of active status effects
 * changed, sent to every <em>other</em> member of that same group.
 * <p>
 * The list is authoritative and complete: it fully replaces whatever the recipient knew about that
 * member's effects, so a removed effect needs no separate "remove" payload and an empty list means
 * "this member currently has no effects". Effects are
 * {@link MemberEffects#normalize(java.util.Collection) normalized}, so an unchanged set always
 * produces an identical payload.
 * <p>
 * The server only emits one of these when something a viewer can notice actually changed (an effect
 * appeared, vanished, changed amplifier/ambient/infinite state, or had its end time refreshed), plus
 * an occasional bounded correction while finite effects are running -- never once per tick for a
 * normal countdown, which clients derive locally from {@link MemberEffect#endGameTick()}.
 *
 * @param stateVersion the recipient-scoped sequence number; see {@link GroupSyncPayload#stateVersion()}
 * @param memberId     the member whose effects changed
 * @param effects      that member's complete, normalized set of active effects
 */
public record MemberEffectsUpdate(long stateVersion, UUID memberId, List<MemberEffect> effects)
        implements GroupSyncPayload {

    /** Current wire layout version for this payload type. */
    public static final int SCHEMA_VERSION = 1;

    public MemberEffectsUpdate {
        Objects.requireNonNull(memberId, "memberId");
        Objects.requireNonNull(effects, "effects");
        if (stateVersion < 1) {
            throw new IllegalArgumentException("stateVersion must be positive, but was " + stateVersion);
        }
        effects = MemberEffects.normalize(effects);
    }

    @Override
    public int schemaVersion() {
        return SCHEMA_VERSION;
    }

    @Override
    public GroupSyncPayloadType type() {
        return GroupSyncPayloadType.MEMBER_EFFECTS;
    }
}
