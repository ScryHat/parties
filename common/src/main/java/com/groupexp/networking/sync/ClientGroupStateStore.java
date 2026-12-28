package com.groupexp.networking.sync;

import com.groupexp.networking.GroupSnapshotPayload;
import com.groupexp.networking.GroupSyncPayload;
import com.groupexp.networking.MemberDimensionUpdate;
import com.groupexp.networking.MemberEffect;
import com.groupexp.networking.MemberEffects;
import com.groupexp.networking.MemberEffectsUpdate;
import com.groupexp.networking.MemberHealthUpdate;
import com.groupexp.networking.MemberOnlineStatusUpdate;
import com.groupexp.networking.MemberProfileUpdate;
import com.groupexp.networking.MemberSnapshot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Client-side store for the local player's own group state, kept in sync by applying
 * {@link GroupSyncPayload}s received from {@link GroupSyncCoordinator}.
 * <p>
 * {@link #apply(GroupSyncPayload)} is the only mutator. It enforces strict, per-connection
 * ordering: a payload is applied only if its {@link GroupSyncPayload#stateVersion()} is strictly
 * greater than the last one this store applied, so stale retransmissions or packets that arrive
 * out of order (e.g. after network reordering) are silently and safely ignored rather than
 * corrupting local state. Call {@link #reset()} when starting a fresh connection (e.g. on
 * disconnect, or immediately before/after a new login) so the next snapshot -- which always uses
 * sequence {@code 1} -- is guaranteed to be accepted.
 * <p>
 * Status effects follow the same rules with two additions: a {@link MemberEffectsUpdate} always
 * replaces a member's whole effect set (so removals need no separate payload), and a member who
 * goes offline has their effects cleared, since effects are live server state that stops existing
 * the moment a player disconnects. Between updates the remaining duration is derived locally from
 * each effect's synchronized end tick -- see {@link #activeEffects(UUID, long)} -- so a countdown
 * costs no packets at all.
 * <p>
 * Not thread-safe; intended to be confined to a single thread (e.g. the client's main/render
 * thread), consistent with how Minecraft client state is normally handled.
 */
public final class ClientGroupStateStore {

    private long appliedStateVersion;
    private boolean hasGroup;
    private String groupName = "";
    private final Map<UUID, MemberSnapshot> membersById = new LinkedHashMap<>();

    /**
     * Clears all local state back to "no group, nothing applied yet". After calling this, the next
     * applied payload must be a fresh snapshot (sequence {@code 1}) to be accepted; any incremental
     * update alone would be a no-op member reference and is otherwise indistinguishable from a
     * stale delivery.
     */
    public void reset() {
        appliedStateVersion = 0L;
        hasGroup = false;
        groupName = "";
        membersById.clear();
    }

    /**
     * Applies {@code payload} if it is newer than the last one applied by this store.
     *
     * @return {@code true} if the payload was newer and has now been applied; {@code false} if it
     * was stale/out-of-order and was ignored
     */
    public boolean apply(GroupSyncPayload payload) {
        Objects.requireNonNull(payload, "payload");
        if (payload.stateVersion() <= appliedStateVersion) {
            return false;
        }
        if (payload instanceof GroupSnapshotPayload snapshot) {
            applySnapshot(snapshot);
        } else if (payload instanceof MemberOnlineStatusUpdate update) {
            applyOnlineStatus(update);
        } else if (payload instanceof MemberDimensionUpdate update) {
            applyDimension(update);
        } else if (payload instanceof MemberProfileUpdate update) {
            applyProfile(update);
        } else if (payload instanceof MemberHealthUpdate update) {
            applyHealth(update);
        } else if (payload instanceof MemberEffectsUpdate update) {
            applyEffects(update);
        } else {
            throw new IllegalArgumentException("Unsupported group sync payload type: " + payload.getClass());
        }
        appliedStateVersion = payload.stateVersion();
        return true;
    }

    /**
     * @return {@code true} if the local player currently belongs to a group, according to the last
     * applied snapshot
     */
    public boolean hasGroup() {
        return hasGroup;
    }

    /**
     * @return the last-applied sequence number, or {@code 0} if nothing has been applied since
     * construction/the last {@link #reset()}
     */
    public long appliedStateVersion() {
        return appliedStateVersion;
    }

    /**
     * @return a snapshot view of the currently known group, or {@link Optional#empty()} if the
     * local player does not currently belong to one
     */
    public Optional<GroupView> currentGroup() {
        if (!hasGroup) {
            return Optional.empty();
        }
        return Optional.of(new GroupView(groupName, List.copyOf(membersById.values())));
    }

    /**
     * @param memberId the member to look up
     * @return that member's last-synchronized effects, exactly as received; empty for an unknown
     * member. Includes effects that have since run out -- see {@link #activeEffects(UUID, long)}
     * for the countdown-aware view.
     */
    public List<MemberEffect> effects(UUID memberId) {
        Objects.requireNonNull(memberId, "memberId");
        MemberSnapshot member = membersById.get(memberId);
        return member == null ? List.of() : member.effects();
    }

    /**
     * The countdown-aware view of a member's effects: everything still running at
     * {@code currentGameTick}, derived locally from each effect's synchronized end tick. Because
     * the derivation happens here, the server never has to send anything while an effect simply
     * ticks down, and an effect disappears from this list the moment it expires.
     *
     * @param memberId        the member to look up
     * @param currentGameTick the client's current level game tick (e.g. {@code level.getGameTime()})
     * @return an unmodifiable list of that member's still-running effects; empty for an unknown
     * member
     */
    public List<MemberEffect> activeEffects(UUID memberId, long currentGameTick) {
        return MemberEffects.activeAt(effects(memberId), currentGameTick);
    }

    private void applySnapshot(GroupSnapshotPayload snapshot) {
        hasGroup = snapshot.hasGroup();
        groupName = snapshot.groupName();
        membersById.clear();
        for (MemberSnapshot member : snapshot.members()) {
            membersById.put(member.id(), member);
        }
    }

    /**
     * A member going offline also drops every effect known about them: effects only exist while a
     * player is connected, and the server stops reporting them, so keeping the last-seen set would
     * leave a frozen, permanently counting-down list on screen.
     */
    private void applyOnlineStatus(MemberOnlineStatusUpdate update) {
        updateMember(update.memberId(), existing -> new MemberSnapshot(
                existing.id(), existing.displayName(), update.online(), existing.dimensionKey(),
                existing.health(), existing.maxHealth(), existing.skinTextureValue(), existing.skinTextureSignature(),
                update.online() ? existing.effects() : List.of()));
    }

    private void applyDimension(MemberDimensionUpdate update) {
        updateMember(update.memberId(), existing -> new MemberSnapshot(
                existing.id(), existing.displayName(), existing.online(), update.dimensionKey(),
                existing.health(), existing.maxHealth(), existing.skinTextureValue(), existing.skinTextureSignature(),
                existing.effects()));
    }

    private void applyProfile(MemberProfileUpdate update) {
        updateMember(update.memberId(), existing -> new MemberSnapshot(
                existing.id(), update.displayName(), existing.online(), existing.dimensionKey(),
                existing.health(), existing.maxHealth(), update.skinTextureValue(), update.skinTextureSignature(),
                existing.effects()));
    }

    private void applyHealth(MemberHealthUpdate update) {
        updateMember(update.memberId(), existing -> new MemberSnapshot(
                existing.id(), existing.displayName(), existing.online(), existing.dimensionKey(),
                update.health(), update.maxHealth(), existing.skinTextureValue(), existing.skinTextureSignature(),
                existing.effects()));
    }

    /**
     * Replaces the member's whole effect set. An update about an offline member is applied as an
     * empty set: the server never reports effects for a disconnected player, so anything else would
     * be a contradiction the HUD should not render.
     */
    private void applyEffects(MemberEffectsUpdate update) {
        updateMember(update.memberId(), existing -> new MemberSnapshot(
                existing.id(), existing.displayName(), existing.online(), existing.dimensionKey(),
                existing.health(), existing.maxHealth(), existing.skinTextureValue(), existing.skinTextureSignature(),
                existing.online() ? update.effects() : List.of()));
    }

    /**
     * Applies {@code remap} to the currently known member {@code memberId}, if any. Incremental
     * updates about a member this store does not currently know about (e.g. it arrived just before
     * a membership change removed them) are silently ignored -- the sequence number has already
     * been advanced above, so any later, relevant payload will still be accepted in order.
     */
    private void updateMember(UUID memberId, java.util.function.UnaryOperator<MemberSnapshot> remap) {
        MemberSnapshot existing = membersById.get(memberId);
        if (existing == null) {
            return;
        }
        membersById.put(memberId, remap.apply(existing));
    }

    /**
     * An immutable, read-only view of the currently known group, safe to hand out to callers (e.g.
     * a HUD renderer) without exposing this store's mutable internals.
     *
     * @param groupName the group's display name
     * @param members   an unmodifiable, snapshot-order list of every currently known member
     */
    public record GroupView(String groupName, List<MemberSnapshot> members) {

        public GroupView {
            Objects.requireNonNull(groupName, "groupName");
            Objects.requireNonNull(members, "members");
            members = Collections.unmodifiableList(new ArrayList<>(members));
        }
    }
}
