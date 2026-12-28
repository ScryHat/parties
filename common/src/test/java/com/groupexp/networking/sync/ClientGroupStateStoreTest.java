package com.groupexp.networking.sync;

import com.groupexp.networking.GroupSnapshotPayload;
import com.groupexp.networking.MemberDimensionUpdate;
import com.groupexp.networking.MemberHealthUpdate;
import com.groupexp.networking.MemberOnlineStatusUpdate;
import com.groupexp.networking.MemberProfileUpdate;
import com.groupexp.networking.MemberSnapshot;
import com.groupexp.networking.sync.ClientGroupStateStore.GroupView;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the client's view of its own group: strict per-connection ordering, incremental updates
 * layered onto the last snapshot, and the reset that a fresh connection depends on (the server
 * restarts sequencing at 1 for every new connection).
 */
class ClientGroupStateStoreTest {

    private static final String OVERWORLD = "minecraft:overworld";
    private static final String NETHER = "minecraft:the_nether";

    private final UUID self = UUID.randomUUID();
    private final UUID peer = UUID.randomUUID();
    private final ClientGroupStateStore store = new ClientGroupStateStore();

    private MemberSnapshot member(UUID id, String name, boolean online) {
        return new MemberSnapshot(id, name, online, online ? OVERWORLD : "", online ? 20f : 0f,
                online ? 20f : 0f, "skin", "sig");
    }

    private GroupSnapshotPayload snapshot(long sequence) {
        return GroupSnapshotPayload.of(sequence, "Crew",
                List.of(member(self, "Ada", true), member(peer, "Bob", false)));
    }

    @Test
    void startsEmptyAndRendersNothingUntilASnapshotArrives() {
        assertFalse(store.hasGroup());
        assertEquals(0L, store.appliedStateVersion());
        assertTrue(store.currentGroup().isEmpty());
    }

    @Test
    void appliesSnapshotsAndLayersIncrementalUpdatesOnTop() {
        assertTrue(store.apply(snapshot(1L)));
        assertTrue(store.apply(new MemberOnlineStatusUpdate(2L, peer, true)));
        assertTrue(store.apply(new MemberDimensionUpdate(3L, peer, NETHER)));
        assertTrue(store.apply(new MemberHealthUpdate(4L, peer, 7.5f, 20f)));
        assertTrue(store.apply(new MemberProfileUpdate(5L, peer, "Bobby", "new-skin", "new-sig")));

        GroupView view = store.currentGroup().orElseThrow();
        assertEquals("Crew", view.groupName());
        assertEquals(List.of(self, peer), view.members().stream().map(MemberSnapshot::id).toList());
        MemberSnapshot updated = view.members().get(1);
        assertTrue(updated.online());
        assertEquals(NETHER, updated.dimensionKey());
        assertEquals(7.5f, updated.health());
        assertEquals(20f, updated.maxHealth());
        assertEquals("Bobby", updated.displayName());
        assertEquals("new-skin", updated.skinTextureValue());
        assertEquals("new-sig", updated.skinTextureSignature());
        assertEquals(5L, store.appliedStateVersion());
    }

    @Test
    void ignoresStaleAndOutOfOrderDeliveriesWithoutCorruptingState() {
        store.apply(snapshot(5L));

        assertFalse(store.apply(new MemberHealthUpdate(5L, peer, 1f, 20f)), "same sequence is stale");
        assertFalse(store.apply(new MemberHealthUpdate(3L, peer, 1f, 20f)), "older sequence is stale");
        assertEquals(5L, store.appliedStateVersion());
        assertEquals(0f, store.currentGroup().orElseThrow().members().get(1).health());

        assertTrue(store.apply(new MemberHealthUpdate(6L, peer, 12f, 20f)));
        assertEquals(12f, store.currentGroup().orElseThrow().members().get(1).health());
    }

    @Test
    void aLaterSnapshotFullyReplacesTheRosterIncludingRemovedMembers() {
        store.apply(snapshot(1L));

        store.apply(GroupSnapshotPayload.of(2L, "Crew", List.of(member(self, "Ada", true))));

        GroupView view = store.currentGroup().orElseThrow();
        assertEquals(List.of(self), view.members().stream().map(MemberSnapshot::id).toList());
        // An update about the now-removed member is harmlessly ignored but still advances ordering.
        assertTrue(store.apply(new MemberHealthUpdate(3L, peer, 1f, 20f)));
        assertEquals(1, store.currentGroup().orElseThrow().members().size());
    }

    @Test
    void aNoGroupSnapshotClearsTheHud() {
        store.apply(snapshot(1L));

        assertTrue(store.apply(GroupSnapshotPayload.noGroup(2L)));

        assertFalse(store.hasGroup());
        assertTrue(store.currentGroup().isEmpty());
    }

    @Test
    void resetLetsAFreshConnectionsFirstSnapshotBeAcceptedAgain() {
        store.apply(snapshot(9L));
        assertTrue(store.hasGroup());

        store.reset();

        assertEquals(0L, store.appliedStateVersion());
        assertFalse(store.hasGroup());
        // Without the reset this sequence-1 snapshot would have been discarded as stale.
        assertTrue(store.apply(snapshot(1L)));
        assertTrue(store.hasGroup());
    }

    @Test
    void theExposedGroupViewIsAnImmutableCopy() {
        store.apply(snapshot(1L));
        List<MemberSnapshot> members = store.currentGroup().orElseThrow().members();

        org.junit.jupiter.api.Assertions.assertThrows(UnsupportedOperationException.class, members::clear);
    }
}
