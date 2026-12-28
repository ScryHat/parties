package com.groupexp.networking.sync;

import com.groupexp.group.GroupService;
import com.groupexp.group.MemberProfile;
import com.groupexp.networking.GroupMemberStateLookup;
import com.groupexp.networking.GroupSnapshotPayload;
import com.groupexp.networking.GroupSyncPayload;
import com.groupexp.networking.GroupSyncTransport;
import com.groupexp.networking.MemberDimensionUpdate;
import com.groupexp.networking.MemberHealthUpdate;
import com.groupexp.networking.MemberLiveState;
import com.groupexp.networking.MemberOnlineStatusUpdate;
import com.groupexp.networking.MemberProfileUpdate;
import com.groupexp.networking.MemberSnapshot;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers what the server actually puts on the wire: snapshots scoped to a single recipient and a
 * single group, incremental deltas that only ever reach the subject's peers, per-recipient
 * sequence numbering that restarts on a fresh connection, and coalesced health updates.
 */
class GroupSyncCoordinatorTest {

    private static final String OVERWORLD = "minecraft:overworld";
    private static final String NETHER = "minecraft:the_nether";
    private static final long NOW = 1_000L;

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
    private final GroupSyncCoordinator coordinator = new GroupSyncCoordinator(groupService, transport, lookup);

    private UUID join(String group, String name) {
        UUID id = UUID.randomUUID();
        groupService.joinGroup(group, MemberProfile.of(id, name, NOW), NOW);
        return id;
    }

    private void online(UUID id, String dimension, float health, float maxHealth) {
        lookup.states.put(id, new MemberLiveState(true, dimension, health, maxHealth, "skin", "sig"));
    }

    @Test
    void loginSendsTheJoinerAFullSnapshotAndTellsPeersTheyAreOnlineAndWhere() {
        groupService.createGroup("Crew", NOW);
        UUID joiner = join("Crew", "Ada");
        UUID peer = join("Crew", "Bob");
        online(joiner, OVERWORLD, 15f, 20f);
        online(peer, NETHER, 20f, 20f);

        coordinator.onPlayerLogin(joiner, OVERWORLD);

        List<GroupSyncPayload> toJoiner = transport.to(joiner);
        assertEquals(1, toJoiner.size());
        GroupSnapshotPayload snapshot = (GroupSnapshotPayload) toJoiner.get(0);
        assertTrue(snapshot.hasGroup());
        assertEquals("Crew", snapshot.groupName());
        assertEquals(List.of(joiner, peer), snapshot.members().stream().map(MemberSnapshot::id).toList());
        MemberSnapshot self = snapshot.members().get(0);
        assertEquals(15f, self.health());
        assertEquals(20f, self.maxHealth());
        assertEquals("skin", self.skinTextureValue());

        // Peers last saw the joiner as offline with no known dimension, so both deltas are needed.
        List<GroupSyncPayload> toPeer = transport.to(peer);
        assertEquals(2, toPeer.size());
        MemberOnlineStatusUpdate onlineUpdate = (MemberOnlineStatusUpdate) toPeer.get(0);
        assertTrue(onlineUpdate.online());
        assertEquals(joiner, onlineUpdate.memberId());
        MemberDimensionUpdate dimensionUpdate = (MemberDimensionUpdate) toPeer.get(1);
        assertEquals(OVERWORLD, dimensionUpdate.dimensionKey());
        assertEquals(joiner, dimensionUpdate.memberId());
    }

    @Test
    void offlineMembersStayInTheSnapshotWithNoHealthAndTheirCachedSkin() {
        groupService.createGroup("Crew", NOW);
        UUID viewer = join("Crew", "Ada");
        UUID absent = join("Crew", "Bob");
        online(viewer, OVERWORLD, 20f, 20f);
        lookup.states.put(absent, new MemberLiveState(false, "", 0f, 0f, "cached-skin", ""));

        coordinator.onPlayerLogin(viewer, OVERWORLD);

        GroupSnapshotPayload snapshot = (GroupSnapshotPayload) transport.to(viewer).get(0);
        MemberSnapshot offline = snapshot.members().get(1);
        assertEquals(absent, offline.id());
        assertFalse(offline.online());
        assertEquals(0f, offline.health());
        assertEquals(0f, offline.maxHealth());
        assertEquals("Bob", offline.displayName());
        assertEquals("cached-skin", offline.skinTextureValue());
    }

    @Test
    void aPlayerWithoutAGroupIsToldSoAndNoDeltasAreBroadcast() {
        UUID loner = UUID.randomUUID();

        coordinator.onPlayerLogin(loner, OVERWORLD);
        coordinator.onPlayerProfileChanged(loner);
        coordinator.onPlayerHealthChanged(loner, 5f, 20f, NOW);
        coordinator.onPlayerLogout(loner);

        assertEquals(List.of(loner), transport.recipients);
        GroupSnapshotPayload snapshot = (GroupSnapshotPayload) transport.payloads.get(0);
        assertFalse(snapshot.hasGroup());
        assertTrue(snapshot.members().isEmpty());
    }

    @Test
    void snapshotsNeverLeakAnotherGroupsMembers() {
        groupService.createGroup("Crew", NOW);
        groupService.createGroup("Rivals", NOW);
        UUID crewMember = join("Crew", "Ada");
        UUID rival = join("Rivals", "Bob");
        online(crewMember, OVERWORLD, 20f, 20f);
        online(rival, OVERWORLD, 20f, 20f);

        coordinator.onPlayerLogin(crewMember, OVERWORLD);

        GroupSnapshotPayload snapshot = (GroupSnapshotPayload) transport.to(crewMember).get(0);
        assertEquals(List.of(crewMember), snapshot.members().stream().map(MemberSnapshot::id).toList());
        assertTrue(transport.to(rival).isEmpty());
    }

    @Test
    void respawnDimensionChangeAndMembershipChangeAllResendFullSnapshots() {
        groupService.createGroup("Crew", NOW);
        UUID subject = join("Crew", "Ada");
        UUID peer = join("Crew", "Bob");
        online(subject, OVERWORLD, 20f, 20f);
        online(peer, OVERWORLD, 20f, 20f);

        coordinator.onPlayerRespawn(subject);
        coordinator.onPlayerDimensionChanged(subject, NETHER);
        coordinator.onGroupMembershipChanged(List.of(subject, peer));

        assertEquals(3, transport.to(subject).size());
        assertTrue(transport.to(subject).stream().allMatch(payload -> payload instanceof GroupSnapshotPayload));
        // The peer only sees the cheap dimension delta plus their own membership-change snapshot.
        assertEquals(2, transport.to(peer).size());
        assertTrue(transport.to(peer).get(0) instanceof MemberDimensionUpdate);
        assertTrue(transport.to(peer).get(1) instanceof GroupSnapshotPayload);
    }

    @Test
    void deletingAGroupResyncsEveryFormerMemberToNoGroup() {
        groupService.createGroup("Doomed", NOW);
        UUID first = join("Doomed", "Ada");
        UUID second = join("Doomed", "Bob");
        groupService.addLifecycleListener(coordinator);

        groupService.deleteGroup("Doomed");

        assertEquals(List.of(first, second), transport.recipients);
        assertTrue(transport.payloads.stream()
                .allMatch(payload -> payload instanceof GroupSnapshotPayload snapshot && !snapshot.hasGroup()));
    }

    @Test
    void profileUpdatesReachPeersOnlyAndCarryTheCachedNameAndLiveSkin() {
        groupService.createGroup("Crew", NOW);
        UUID subject = join("Crew", "Ada");
        UUID peer = join("Crew", "Bob");
        online(subject, OVERWORLD, 20f, 20f);

        coordinator.onPlayerProfileChanged(subject);

        assertTrue(transport.to(subject).isEmpty());
        MemberProfileUpdate update = (MemberProfileUpdate) transport.to(peer).get(0);
        assertEquals(subject, update.memberId());
        assertEquals("Ada", update.displayName());
        assertEquals("skin", update.skinTextureValue());
        assertEquals("sig", update.skinTextureSignature());
    }

    @Test
    void healthUpdatesAreCoalescedPerSubjectAndFlushedOnceTheIntervalElapses() {
        GroupSyncCoordinator coalescing = new GroupSyncCoordinator(groupService, transport, lookup, 500L);
        groupService.createGroup("Crew", NOW);
        UUID subject = join("Crew", "Ada");
        UUID peer = join("Crew", "Bob");

        coalescing.onPlayerHealthChanged(subject, 19f, 20f, NOW);
        assertEquals(1, transport.to(peer).size(), "the first change is sent immediately");

        coalescing.onPlayerHealthChanged(subject, 18f, 20f, NOW + 100);
        coalescing.onPlayerHealthChanged(subject, 17f, 20f, NOW + 200);
        coalescing.tick(NOW + 300);
        assertEquals(1, transport.to(peer).size(), "changes inside the window are coalesced, not spammed");

        coalescing.tick(NOW + 501);
        List<GroupSyncPayload> toPeer = transport.to(peer);
        assertEquals(2, toPeer.size());
        MemberHealthUpdate flushed = (MemberHealthUpdate) toPeer.get(1);
        assertEquals(17f, flushed.health(), "only the newest coalesced value is sent");
        assertEquals(20f, flushed.maxHealth());

        // Nothing left pending: further ticks are silent.
        coalescing.tick(NOW + 5_000);
        assertEquals(2, transport.to(peer).size());
    }

    @Test
    void aLogoutClearsPendingHealthAndPerConnectionSequencing() {
        groupService.createGroup("Crew", NOW);
        UUID subject = join("Crew", "Ada");
        UUID peer = join("Crew", "Bob");
        online(subject, OVERWORLD, 20f, 20f);
        online(peer, OVERWORLD, 20f, 20f);

        coordinator.onPlayerLogin(subject, OVERWORLD);
        coordinator.onPlayerHealthChanged(subject, 19f, 20f, NOW);
        coordinator.onPlayerHealthChanged(subject, 18f, 20f, NOW + 1);
        transport.clear();

        coordinator.onPlayerLogout(subject);
        coordinator.tick(NOW + 10_000);

        // Exactly one payload: the offline delta. The coalesced health value was dropped with the
        // connection instead of being flushed about an already-disconnected player.
        assertEquals(1, transport.to(peer).size());
        assertFalse(((MemberOnlineStatusUpdate) transport.to(peer).get(0)).online());
    }

    @Test
    void sequenceNumbersAreStrictlyIncreasingPerRecipientAndRestartOnANewConnection() {
        groupService.createGroup("Crew", NOW);
        UUID subject = join("Crew", "Ada");
        UUID peer = join("Crew", "Bob");
        online(subject, OVERWORLD, 20f, 20f);
        online(peer, OVERWORLD, 20f, 20f);

        coordinator.onPlayerLogin(subject, OVERWORLD);
        coordinator.onPlayerRespawn(subject);
        coordinator.onPlayerDimensionChanged(subject, NETHER);

        assertEquals(List.of(1L, 2L, 3L),
                transport.to(subject).stream().map(GroupSyncPayload::stateVersion).toList());
        assertEquals(List.of(1L, 2L, 3L),
                transport.to(peer).stream().map(GroupSyncPayload::stateVersion).toList());

        // A reconnect restarts numbering at 1, which the client store only accepts after a reset.
        transport.clear();
        coordinator.onPlayerLogout(subject);
        coordinator.onPlayerLogin(subject, OVERWORLD);
        assertEquals(1L, transport.to(subject).get(0).stateVersion());
    }
}
