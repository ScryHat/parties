package com.groupexp.networking.sync;

import com.groupexp.group.Group;
import com.groupexp.group.GroupLifecycleListener;
import com.groupexp.group.GroupMember;
import com.groupexp.group.GroupService;
import com.groupexp.networking.GroupMemberStateLookup;
import com.groupexp.networking.GroupSnapshotPayload;
import com.groupexp.networking.GroupSyncPayload;
import com.groupexp.networking.GroupSyncTransport;
import com.groupexp.networking.MemberDimensionUpdate;
import com.groupexp.networking.MemberEffect;
import com.groupexp.networking.MemberEffects;
import com.groupexp.networking.MemberEffectsUpdate;
import com.groupexp.networking.MemberHealthUpdate;
import com.groupexp.networking.MemberLiveState;
import com.groupexp.networking.MemberOnlineStatusUpdate;
import com.groupexp.networking.MemberProfileUpdate;
import com.groupexp.networking.MemberSnapshot;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.LongFunction;

/**
 * Server-side coordinator that decides when and what to send to keep clients' local group state
 * (see {@link ClientGroupStateStore}) in sync with the authoritative {@link GroupService}.
 * <p>
 * Two flavors of update are produced:
 * <ul>
 *     <li><b>Full snapshots</b> ({@link GroupSnapshotPayload}) are sent only to the affected player
 *     themself, whenever an event could otherwise leave their own view stale or inconsistent:
 *     {@link #onPlayerLogin(UUID, String)}, {@link #onPlayerRespawn(UUID)},
 *     {@link #onPlayerDimensionChanged(UUID, String)}, and
 *     {@link #onGroupMembershipChanged(Iterable)} (also triggered automatically on group deletion
 *     via the {@link GroupLifecycleListener} callback below).</li>
 *     <li><b>Incremental updates</b> are cheap deltas broadcast to every <em>other</em> current
 *     member of the subject's group: {@link #onPlayerLogin(UUID, String)}/{@link #onPlayerLogout(UUID)}
 *     for online status (plus, on login, the dimension those members last knew nothing about),
 *     {@link #onPlayerDimensionChanged(UUID, String)} for dimension, and
 *     {@link #onPlayerProfileChanged(UUID)} for display name/skin. {@link #onPlayerHealthChanged}
 *     is additionally coalesced and rate-limited (see below) since health changes very frequently.</li>
 * </ul>
 * Every payload is scoped to exactly one recipient and, for snapshots, exactly one group -- looked
 * up fresh via {@link GroupService#findGroupOfPlayer(UUID)} for the specific player in question --
 * so a client can never receive another group's data.
 * <p>
 * <b>Sequencing:</b> each recipient has its own monotonically increasing sequence counter, reset
 * whenever they log in (a fresh connection starts a fresh sequence). Every payload sent to that
 * recipient -- snapshot or incremental -- consumes the next sequence number, so
 * {@link ClientGroupStateStore} can detect and discard stale or out-of-order deliveries purely by
 * comparing {@link GroupSyncPayload#stateVersion()} against the last one it applied, without this
 * coordinator needing to track per-field versions.
 * <p>
 * <b>Effect change detection:</b> {@link #onPlayerEffectsChanged(UUID, java.util.List, long)} may be
 * called as often as the caller likes (e.g. from the server tick loop) with the subject's current
 * effects. It compares them against what that subject's group was last actually told, using
 * {@link MemberEffects#fingerprint(List)} for the effect set/amplifier/ambient/infinite state plus a
 * tolerance-bounded comparison of each effect's end tick, and broadcasts only when something
 * materially changed -- an effect appeared, vanished, was refreshed/extended, or changed strength.
 * A normal countdown changes none of that (the end tick is absolute, so it stays put while the
 * remaining duration falls), so no packet is sent and clients count down locally from the
 * synchronized end tick. While finite effects are running, one bounded correction is additionally
 * allowed every {@link #DEFAULT_EFFECT_CORRECTION_INTERVAL_MILLIS} per subject, which re-anchors
 * clients whose derived duration drifted without ever approaching per-tick traffic.
 * <p>
 * <b>Health coalescing:</b> {@link #onPlayerHealthChanged(UUID, float, float, long)} records the
 * latest value per subject and flushes it immediately if the configured minimum interval has
 * elapsed since that subject's last flush, or otherwise leaves it pending. {@link #tick(long)}
 * flushes any pending values whose interval has since elapsed. Callers should invoke
 * {@code onPlayerHealthChanged} whenever health actually changes and {@code tick} once per server
 * tick (or on any other convenient regular cadence); both are cheap no-ops when there is nothing to
 * do, so calling {@code tick} every tick never causes per-tick network spam.
 * <p>
 * Not thread-safe; like {@link GroupService}, all methods must be called from a single thread (e.g.
 * the server thread).
 * <p>
 * Implements {@link GroupLifecycleListener} so it can optionally be registered directly with a
 * {@link GroupService} via {@link GroupService#addLifecycleListener(GroupLifecycleListener)}: when
 * a group is deleted (its last member left, or it was explicitly deleted), every former member is
 * automatically sent a fresh "no group" snapshot.
 */
public final class GroupSyncCoordinator implements GroupLifecycleListener {

    /** Default minimum interval between two health updates broadcast about the same subject. */
    public static final long DEFAULT_HEALTH_UPDATE_MIN_INTERVAL_MILLIS = 500L;

    /**
     * Default minimum interval between two <em>corrective</em> effect updates about the same
     * subject: how often, at most, a member's still-running finite effects are re-anchored on peers
     * even though nothing about them materially changed.
     */
    public static final long DEFAULT_EFFECT_CORRECTION_INTERVAL_MILLIS = 10_000L;

    private final GroupService groupService;
    private final GroupSyncTransport transport;
    private final GroupMemberStateLookup stateLookup;
    private final long healthUpdateMinIntervalMillis;
    private final long effectCorrectionIntervalMillis;
    private final int effectEndTickToleranceTicks;

    private final Map<UUID, Long> nextSequenceByPlayer = new HashMap<>();
    private final Map<UUID, PendingHealth> pendingHealthBySubject = new HashMap<>();
    private final Map<UUID, Long> lastHealthFlushEpochMillisBySubject = new HashMap<>();
    private final Map<UUID, EffectBroadcast> lastEffectBroadcastBySubject = new HashMap<>();

    public GroupSyncCoordinator(GroupService groupService, GroupSyncTransport transport,
            GroupMemberStateLookup stateLookup) {
        this(groupService, transport, stateLookup, DEFAULT_HEALTH_UPDATE_MIN_INTERVAL_MILLIS);
    }

    public GroupSyncCoordinator(GroupService groupService, GroupSyncTransport transport,
            GroupMemberStateLookup stateLookup, long healthUpdateMinIntervalMillis) {
        this(groupService, transport, stateLookup, healthUpdateMinIntervalMillis,
                DEFAULT_EFFECT_CORRECTION_INTERVAL_MILLIS, MemberEffects.DEFAULT_END_TICK_TOLERANCE_TICKS);
    }

    /**
     * @param healthUpdateMinIntervalMillis  minimum interval between two health broadcasts about one
     *                                       subject
     * @param effectCorrectionIntervalMillis minimum interval between two corrective effect
     *                                       broadcasts about one subject
     * @param effectEndTickToleranceTicks    how far an effect's end tick may move before it counts
     *                                       as a material change worth a packet
     */
    public GroupSyncCoordinator(GroupService groupService, GroupSyncTransport transport,
            GroupMemberStateLookup stateLookup, long healthUpdateMinIntervalMillis,
            long effectCorrectionIntervalMillis, int effectEndTickToleranceTicks) {
        this.groupService = Objects.requireNonNull(groupService, "groupService");
        this.transport = Objects.requireNonNull(transport, "transport");
        this.stateLookup = Objects.requireNonNull(stateLookup, "stateLookup");
        if (healthUpdateMinIntervalMillis < 0) {
            throw new IllegalArgumentException(
                    "healthUpdateMinIntervalMillis must not be negative, but was " + healthUpdateMinIntervalMillis);
        }
        if (effectCorrectionIntervalMillis < 0) {
            throw new IllegalArgumentException(
                    "effectCorrectionIntervalMillis must not be negative, but was " + effectCorrectionIntervalMillis);
        }
        if (effectEndTickToleranceTicks < 0) {
            throw new IllegalArgumentException(
                    "effectEndTickToleranceTicks must not be negative, but was " + effectEndTickToleranceTicks);
        }
        this.healthUpdateMinIntervalMillis = healthUpdateMinIntervalMillis;
        this.effectCorrectionIntervalMillis = effectCorrectionIntervalMillis;
        this.effectEndTickToleranceTicks = effectEndTickToleranceTicks;
    }

    /**
     * Call when a player logs in: resets their sequence counter for the new connection, sends them
     * a full snapshot of their own group (or "no group"), and tells every other current member of
     * their group that they are now online and which dimension they are in. Both deltas are needed
     * because those members last saw this player as offline, with no known dimension.
     *
     * @param dimensionKey the dimension the player logged in to
     */
    public void onPlayerLogin(UUID playerId, String dimensionKey) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(dimensionKey, "dimensionKey");
        nextSequenceByPlayer.remove(playerId);
        // A fresh connection knows nothing about this player's effects, and neither do their peers
        // any more (they cleared them when this player went offline), so the next observation must
        // be broadcast even if it is identical to the one from the previous session.
        lastEffectBroadcastBySubject.remove(playerId);
        sendSnapshotTo(playerId);
        broadcastToOtherMembers(playerId, seq -> new MemberOnlineStatusUpdate(seq, playerId, true));
        broadcastToOtherMembers(playerId, seq -> new MemberDimensionUpdate(seq, playerId, dimensionKey));
    }

    /**
     * Call when a player disconnects: tells every other current member of their group that they
     * are now offline, and forgets any per-player state (pending health, effect baseline, sequence
     * counter) so it cannot leak across sessions. Recipients clear a member's effects when they see
     * them go offline, which is what keeps a disconnected player's effects from lingering on screen.
     */
    public void onPlayerLogout(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        broadcastToOtherMembers(playerId, seq -> new MemberOnlineStatusUpdate(seq, playerId, false));
        nextSequenceByPlayer.remove(playerId);
        pendingHealthBySubject.remove(playerId);
        lastHealthFlushEpochMillisBySubject.remove(playerId);
        // Peers clear this member's effects the moment they see the offline status above, so no
        // extra packet is needed -- only the server-side baseline has to go.
        lastEffectBroadcastBySubject.remove(playerId);
    }

    /**
     * Call when a player respawns (e.g. after death): sends them a full snapshot, since a respawn
     * can move them to a different dimension/position and is a natural point to fully resync.
     */
    public void onPlayerRespawn(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        sendSnapshotTo(playerId);
    }

    /**
     * Call when a player changes dimension: sends them a full snapshot (their own view may depend
     * on dimension, e.g. for same-dimension HUD filtering) and broadcasts a cheap incremental
     * dimension update to every other current member of their group.
     */
    public void onPlayerDimensionChanged(UUID playerId, String dimensionKey) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(dimensionKey, "dimensionKey");
        sendSnapshotTo(playerId);
        broadcastToOtherMembers(playerId, seq -> new MemberDimensionUpdate(seq, playerId, dimensionKey));
    }

    /**
     * Call after any change to group membership itself (create, join, leave, kick, delete): sends
     * a fresh full snapshot to every affected player, reflecting their new (possibly absent) group.
     * Since membership changed, deltas would be more complex and error-prone than simply resending;
     * callers should pass every player whose membership could have changed (e.g. the group's
     * members before and after the change).
     */
    public void onGroupMembershipChanged(Iterable<UUID> affectedPlayerIds) {
        Objects.requireNonNull(affectedPlayerIds, "affectedPlayerIds");
        for (UUID playerId : affectedPlayerIds) {
            sendSnapshotTo(Objects.requireNonNull(playerId, "affectedPlayerIds must not contain null"));
        }
    }

    /**
     * {@link GroupLifecycleListener} callback: once a group has been permanently removed, resends a
     * fresh "no group" snapshot to every one of its former members. See
     * {@link #onGroupMembershipChanged(Iterable)}, of which this is a convenience specialization.
     */
    @Override
    public void onGroupDeleted(Group group) {
        onGroupMembershipChanged(group.memberIds());
    }

    /**
     * Call whenever a player's display name and/or cached skin changes: broadcasts a cheap
     * incremental profile update to every other current member of their group, built from the
     * domain's cached display name plus this coordinator's {@link GroupMemberStateLookup} for skin
     * data. A no-op if the player does not currently belong to a group.
     */
    public void onPlayerProfileChanged(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        Optional<Group> group = groupService.findGroupOfPlayer(playerId);
        if (group.isEmpty()) {
            return;
        }
        String displayName = group.get().member(playerId)
                .map(GroupMember::profile)
                .map(profile -> profile.displayName())
                .orElse(null);
        if (displayName == null) {
            return;
        }
        MemberLiveState live = stateLookup.liveState(playerId);
        broadcastToOtherMembers(playerId,
                seq -> new MemberProfileUpdate(seq, playerId, displayName, live.skinTextureValue(),
                        live.skinTextureSignature()));
    }

    /**
     * Call with a player's current status effects, as often as convenient (e.g. every server tick,
     * or on a slower scan): this method decides whether anything is actually worth sending.
     * <p>
     * A group-scoped {@link MemberEffectsUpdate} is broadcast to the subject's peers only when the
     * effect set, an amplifier, an ambient flag, an infinite flag, or an effective end time
     * materially changed since the last broadcast about this subject -- plus at most one corrective
     * re-anchor per {@code effectCorrectionIntervalMillis} while finite effects are still running.
     * A plain countdown is never sent: clients derive the remaining duration from each effect's
     * synchronized {@link MemberEffect#endGameTick()} and their own game tick.
     * <p>
     * A no-op (which also forgets the subject's baseline) if the player does not currently belong to
     * a group, so nothing about them can ever reach a player outside it.
     *
     * @param playerId       the subject whose effects were observed
     * @param effects        the subject's currently active effects; normalized here, so callers may
     *                       pass them in any order
     * @param nowEpochMillis the current wall-clock time, used only for the corrective interval
     */
    public void onPlayerEffectsChanged(UUID playerId, List<MemberEffect> effects, long nowEpochMillis) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(effects, "effects");
        if (groupService.findGroupOfPlayer(playerId).isEmpty()) {
            lastEffectBroadcastBySubject.remove(playerId);
            return;
        }
        List<MemberEffect> current = MemberEffects.normalize(effects);
        EffectBroadcast last = lastEffectBroadcastBySubject.get(playerId);
        String fingerprint = MemberEffects.fingerprint(current);
        boolean materialChange = last == null
                ? !current.isEmpty()
                : !last.fingerprint().equals(fingerprint)
                        || MemberEffects.endTimesDrifted(last.effects(), current, effectEndTickToleranceTicks);
        boolean correctionDue = !materialChange && last != null
                && MemberEffects.hasFiniteEffect(current)
                && nowEpochMillis - last.sentAtEpochMillis() >= effectCorrectionIntervalMillis;
        if (!materialChange && !correctionDue) {
            return;
        }
        lastEffectBroadcastBySubject.put(playerId, new EffectBroadcast(fingerprint, current, nowEpochMillis));
        broadcastToOtherMembers(playerId, seq -> new MemberEffectsUpdate(seq, playerId, current));
    }

    /**
     * Call whenever a player's health changes. The update is coalesced: if less than the
     * configured minimum interval has elapsed since the last health update broadcast about this
     * player, the new value simply replaces any pending one and is sent later (by a subsequent
     * call to this method or to {@link #tick(long)}) once the interval has elapsed. This keeps
     * frequent health changes (regen, combat) from spamming the network every tick. A no-op if the
     * player does not currently belong to a group.
     */
    public void onPlayerHealthChanged(UUID playerId, float health, float maxHealth, long nowEpochMillis) {
        Objects.requireNonNull(playerId, "playerId");
        if (groupService.findGroupOfPlayer(playerId).isEmpty()) {
            pendingHealthBySubject.remove(playerId);
            return;
        }
        pendingHealthBySubject.put(playerId, new PendingHealth(health, maxHealth));
        maybeFlushHealth(playerId, nowEpochMillis);
    }

    /**
     * Flushes any pending, coalesced health updates whose minimum interval has elapsed. Safe and
     * cheap to call every server tick: it does nothing when there is no pending health update, or
     * when every pending update is still within its coalescing window.
     */
    public void tick(long nowEpochMillis) {
        if (pendingHealthBySubject.isEmpty()) {
            return;
        }
        for (UUID subjectId : List.copyOf(pendingHealthBySubject.keySet())) {
            maybeFlushHealth(subjectId, nowEpochMillis);
        }
    }

    private void maybeFlushHealth(UUID subjectId, long nowEpochMillis) {
        Long lastFlush = lastHealthFlushEpochMillisBySubject.get(subjectId);
        if (lastFlush != null && nowEpochMillis - lastFlush < healthUpdateMinIntervalMillis) {
            return;
        }
        PendingHealth pending = pendingHealthBySubject.remove(subjectId);
        if (pending == null) {
            return;
        }
        lastHealthFlushEpochMillisBySubject.put(subjectId, nowEpochMillis);
        broadcastToOtherMembers(subjectId,
                seq -> new MemberHealthUpdate(seq, subjectId, pending.health(), pending.maxHealth()));
    }

    private void sendSnapshotTo(UUID playerId) {
        long sequence = nextSequence(playerId);
        transport.sendToPlayer(playerId, buildSnapshot(playerId, sequence));
    }

    private GroupSnapshotPayload buildSnapshot(UUID playerId, long sequence) {
        Optional<Group> group = groupService.findGroupOfPlayer(playerId);
        if (group.isEmpty()) {
            return GroupSnapshotPayload.noGroup(sequence);
        }
        List<MemberSnapshot> members = new ArrayList<>();
        for (GroupMember member : group.get().members()) {
            MemberLiveState live = stateLookup.liveState(member.id());
            members.add(new MemberSnapshot(
                    member.id(),
                    member.profile().displayName(),
                    live.online(),
                    live.dimensionKey(),
                    live.health(),
                    live.maxHealth(),
                    live.skinTextureValue(),
                    live.skinTextureSignature(),
                    live.effects()));
        }
        return GroupSnapshotPayload.of(sequence, group.get().name().raw(), members);
    }

    /**
     * Sends a payload built by {@code payloadFactory} (given that recipient's next sequence number)
     * to every current member of {@code subjectId}'s group other than {@code subjectId} itself. A
     * no-op if {@code subjectId} does not currently belong to a group.
     */
    private void broadcastToOtherMembers(UUID subjectId, LongFunction<GroupSyncPayload> payloadFactory) {
        Optional<Group> group = groupService.findGroupOfPlayer(subjectId);
        if (group.isEmpty()) {
            return;
        }
        for (UUID recipientId : group.get().memberIds()) {
            if (recipientId.equals(subjectId)) {
                continue;
            }
            long sequence = nextSequence(recipientId);
            transport.sendToPlayer(recipientId, payloadFactory.apply(sequence));
        }
    }

    private long nextSequence(UUID playerId) {
        return nextSequenceByPlayer.merge(playerId, 1L, Long::sum);
    }

    private record PendingHealth(float health, float maxHealth) {
    }

    /**
     * What one subject's group was last actually told about their effects: the identity fingerprint
     * (for cheap change detection), the exact effects that were sent (for end-time drift
     * comparison), and when they were sent (for the bounded corrective re-anchor).
     */
    private record EffectBroadcast(String fingerprint, List<MemberEffect> effects, long sentAtEpochMillis) {
    }
}
