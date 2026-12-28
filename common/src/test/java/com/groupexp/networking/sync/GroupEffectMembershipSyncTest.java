package com.groupexp.networking.sync;

import com.groupexp.group.GroupService;
import com.groupexp.group.MemberProfile;
import com.groupexp.networking.GroupMemberStateLookup;
import com.groupexp.networking.GroupSnapshotPayload;
import com.groupexp.networking.GroupSyncPayload;
import com.groupexp.networking.GroupSyncTransport;
import com.groupexp.networking.MemberEffect;
import com.groupexp.networking.MemberEffectsUpdate;
import com.groupexp.networking.MemberLiveState;
import com.groupexp.networking.MemberSnapshot;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers what happens to synchronized status effects when group <em>membership</em> changes, and
 * what the real server tick loop's effect cadence actually costs.
 * <p>
 * Membership is the one path where effects are never delivered as a delta: joining, leaving, or
 * deleting a group resends a full snapshot to everyone affected, so the guarantee that has to hold
 * is that those snapshots carry exactly the effects each recipient is now entitled to see -- their
 * new group mates' effects, and nothing at all about anyone they no longer share a group with.
 * <p>
 * The cadence test drives the coordinator the way {@code GroupExpRuntime#tick} does (a re-read of
 * every online player's effects every {@code EFFECT_SCAN_INTERVAL_TICKS} ticks) and asserts the
 * resulting packet count stays proportional to the corrective interval rather than to the tick
 * rate, which is the whole point of transporting an absolute end tick.
 */
class GroupEffectMembershipSyncTest {

    private static final String OVERWORLD = "minecraft:overworld";
    private static final String SPEED = "minecraft:speed";
    private static final String POISON = "minecraft:poison";
    private static final long NOW = 1_000L;
    private static final long CORRECTION_INTERVAL_MILLIS = 10_000L;
    private static final int TOLERANCE_TICKS = 20;
    /** Mirrors {@code GroupExpRuntime.EFFECT_SCAN_INTERVAL_TICKS}. */
    private static final int EFFECT_SCAN_INTERVAL_TICKS = 5;

    private static final class RecordingTransport implements GroupSyncTransport {
        final List<UUID> recipients = new ArrayList<>();
        final List<GroupSyncPayload> payloads = new ArrayList<>();

        @Override
        public void sendToPlayer(UUID playerId, GroupSyncPayload payload) {
            recipients.add(playerId);
            payloads.add(payload);
        }

        void clear() {
            recipients.clear();
            payloads.clear();
        }

        List<GroupSyncPayload> to(UUID recipient) {
            List<GroupSyncPayload> result = new ArrayList<>();
            for (int i = 0; i < recipients.size(); i++) {
                if (recipients.get(i).equals(recipient)) {
                    result.add(payloads.get(i));
                }
            }
            return result;
        }

        List<MemberEffectsUpdate> effectUpdatesTo(UUID recipient) {
            return to(recipient).stream()
                    .filter(MemberEffectsUpdate.class::isInstance)
                    .map(MemberEffectsUpdate.class::cast)
                    .toList();
        }

        Optional<GroupSnapshotPayload> lastSnapshotTo(UUID recipient) {
            List<GroupSnapshotPayload> snapshots = to(recipient).stream()
                    .filter(GroupSnapshotPayload.class::isInstance)
                    .map(GroupSnapshotPayload.class::cast)
                    .toList();
            return snapshots.isEmpty() ? Optional.empty() : Optional.of(snapshots.getLast());
        }
    }

    private static final class MutableLookup implements GroupMemberStateLookup {
        final Map<UUID, MemberLiveState> states = new HashMap<>();

        @Override
        public MemberLiveState liveState(UUID playerId) {
            return states.getOrDefault(playerId, MemberLiveState.OFFLINE);
        }
    }

    private final GroupService groupService = new GroupService();
    private final RecordingTransport transport = new RecordingTransport();
    private final MutableLookup lookup = new MutableLookup();
    private final GroupSyncCoordinator coordinator = new GroupSyncCoordinator(groupService, transport, lookup,
            GroupSyncCoordinator.DEFAULT_HEALTH_UPDATE_MIN_INTERVAL_MILLIS, CORRECTION_INTERVAL_MILLIS,
            TOLERANCE_TICKS);

    private UUID join(String group, String name, List<MemberEffect> effects) {
        UUID id = UUID.randomUUID();
        groupService.joinGroup(group, MemberProfile.of(id, name, NOW), NOW);
        lookup.states.put(id, new MemberLiveState(true, OVERWORLD, 20f, 20f, "skin", "sig", effects));
        return id;
    }

    private static List<MemberEffect> speed(int remainingTicks, long gameTick) {
        return List.of(MemberEffect.finite(SPEED, 0, false, remainingTicks, gameTick));
    }

    private static Map<UUID, MemberSnapshot> membersOf(GroupSnapshotPayload snapshot) {
        Map<UUID, MemberSnapshot> members = new HashMap<>();
        for (MemberSnapshot member : snapshot.members()) {
            members.put(member.id(), member);
        }
        return members;
    }

    @Test
    void joiningAGroupImmediatelyShowsTheNewMembersEffectsToEveryoneAndViceVersa() {
        groupService.createGroup("Crew", NOW);
        UUID veteran = join("Crew", "Ada", speed(600, 100L));
        transport.clear();

        UUID newcomer = join("Crew", "Bob",
                List.of(MemberEffect.finite(POISON, 1, false, 120, 100L)));
        coordinator.onGroupMembershipChanged(groupService.findGroupOfPlayer(newcomer).orElseThrow().memberIds());

        Map<UUID, MemberSnapshot> asVeteranSeesIt =
                membersOf(transport.lastSnapshotTo(veteran).orElseThrow());
        assertEquals(220L, asVeteranSeesIt.get(newcomer).effects().getFirst().endGameTick(),
                "an existing member sees the joiner's active effects at once, with no delta needed");

        Map<UUID, MemberSnapshot> asNewcomerSeesIt =
                membersOf(transport.lastSnapshotTo(newcomer).orElseThrow());
        assertEquals(700L, asNewcomerSeesIt.get(veteran).effects().getFirst().endGameTick(),
                "and the joiner sees everyone else's");
    }

    @Test
    void leavingAGroupStopsEveryFurtherEffectUpdateReachingTheOldGroup() {
        groupService.createGroup("Crew", NOW);
        UUID stayer = join("Crew", "Ada", List.of());
        UUID leaver = join("Crew", "Bob", speed(600, 100L));

        coordinator.onPlayerEffectsChanged(leaver, speed(600, 100L), NOW);
        assertEquals(1, transport.effectUpdatesTo(stayer).size(), "peers see effects while grouped");

        List<UUID> affected = List.copyOf(groupService.findGroupOfPlayer(leaver).orElseThrow().memberIds());
        assertTrue(groupService.leaveGroup(leaver).isSuccess());
        coordinator.onGroupMembershipChanged(affected);
        transport.clear();

        // Everything that could still leak: a fresh observation, a refresh, and a removal.
        coordinator.onPlayerEffectsChanged(leaver, speed(600, 100L), NOW + 1_000L);
        coordinator.onPlayerEffectsChanged(leaver, speed(600, 500L), NOW + 2_000L);
        coordinator.onPlayerEffectsChanged(leaver, List.of(), NOW + 3_000L);

        assertTrue(transport.payloads.isEmpty(),
                "a player outside the group must never have their effects broadcast anywhere");
    }

    @Test
    void theSnapshotAfterLeavingNoLongerMentionsTheFormerMemberAtAll() {
        groupService.createGroup("Crew", NOW);
        UUID stayer = join("Crew", "Ada", List.of());
        UUID leaver = join("Crew", "Bob", speed(600, 100L));

        List<UUID> affected = List.copyOf(groupService.findGroupOfPlayer(leaver).orElseThrow().memberIds());
        assertTrue(groupService.leaveGroup(leaver).isSuccess());
        transport.clear();
        coordinator.onGroupMembershipChanged(affected);

        assertFalse(membersOf(transport.lastSnapshotTo(stayer).orElseThrow()).containsKey(leaver));

        GroupSnapshotPayload leaverView = transport.lastSnapshotTo(leaver).orElseThrow();
        assertFalse(leaverView.hasGroup(), "the leaver's own HUD clears");
        assertTrue(leaverView.members().isEmpty());
    }

    @Test
    void deletingAGroupClearsEveryFormerMembersViewOfEveryoneElsesEffects() {
        groupService.createGroup("Crew", NOW);
        UUID first = join("Crew", "Ada", speed(600, 100L));
        UUID second = join("Crew", "Bob", speed(600, 100L));

        groupService.addLifecycleListener(coordinator);
        transport.clear();
        assertTrue(groupService.deleteGroup("Crew").isSuccess());

        for (UUID formerMember : List.of(first, second)) {
            GroupSnapshotPayload view = transport.lastSnapshotTo(formerMember).orElseThrow();
            assertFalse(view.hasGroup());
            assertTrue(view.members().isEmpty());
        }

        transport.clear();
        coordinator.onPlayerEffectsChanged(first, speed(600, 700L), NOW + 5_000L);
        assertTrue(transport.payloads.isEmpty(), "a deleted group has nobody left to tell");
    }

    @Test
    void theRealServerScanCadenceCostsPacketsPerCorrectionIntervalNotPerTick() {
        groupService.createGroup("Crew", NOW);
        UUID subject = join("Crew", "Ada", List.of());
        UUID peer = join("Crew", "Bob", List.of());

        // Five in-game minutes of two long, overlapping effects, re-read exactly as GroupExpRuntime
        // re-reads them: every EFFECT_SCAN_INTERVAL_TICKS ticks, with the true remaining duration.
        int totalTicks = 6_000;
        long startGameTick = 500L;
        int speedDuration = 9_000;
        int poisonDuration = 7_000;
        for (int tick = 0; tick <= totalTicks; tick++) {
            if (tick % EFFECT_SCAN_INTERVAL_TICKS != 0) {
                continue;
            }
            coordinator.onPlayerEffectsChanged(subject, List.of(
                    MemberEffect.finite(SPEED, 0, false, speedDuration - tick, startGameTick + tick),
                    MemberEffect.finite(POISON, 1, true, poisonDuration - tick, startGameTick + tick)),
                    NOW + tick * 50L);
        }

        int sent = transport.effectUpdatesTo(peer).size();
        long elapsedMillis = totalTicks * 50L;
        long allowed = 1 + elapsedMillis / CORRECTION_INTERVAL_MILLIS;
        assertTrue(sent <= allowed,
                "five minutes of countdown must cost at most " + allowed + " packets, but cost " + sent);
        assertTrue(sent * 20L < totalTicks / EFFECT_SCAN_INTERVAL_TICKS,
                "and must be nowhere near one packet per scan");

        for (MemberEffectsUpdate update : transport.effectUpdatesTo(peer)) {
            assertEquals(2, update.effects().size());
            Map<String, MemberEffect> byId = new HashMap<>();
            for (MemberEffect effect : update.effects()) {
                byId.put(effect.effectId(), effect);
            }
            assertEquals(startGameTick + speedDuration, byId.get(SPEED).endGameTick(),
                    "every re-anchor still describes the same absolute end tick");
            assertEquals(startGameTick + poisonDuration, byId.get(POISON).endGameTick());
        }
    }

    @Test
    void anEffectRunningOutIsBroadcastOnceAndOnlyOnce() {
        groupService.createGroup("Crew", NOW);
        UUID subject = join("Crew", "Ada", List.of());
        UUID peer = join("Crew", "Bob", List.of());

        coordinator.onPlayerEffectsChanged(subject, speed(40, 100L), NOW);
        assertEquals(1, transport.effectUpdatesTo(peer).size());

        // Two seconds later vanilla has removed it; every later scan sees the same empty set.
        for (int scan = 0; scan < 40; scan++) {
            coordinator.onPlayerEffectsChanged(subject, List.of(), NOW + 2_000L + scan * 250L);
        }

        List<MemberEffectsUpdate> updates = transport.effectUpdatesTo(peer);
        assertEquals(2, updates.size(), "one packet to add it, one to clear it, and nothing more");
        assertTrue(updates.getLast().effects().isEmpty());
    }
}
