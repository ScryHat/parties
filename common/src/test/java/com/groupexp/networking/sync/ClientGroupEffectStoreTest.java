package com.groupexp.networking.sync;

import com.groupexp.networking.GroupSnapshotPayload;
import com.groupexp.networking.MemberEffect;
import com.groupexp.networking.MemberEffectsUpdate;
import com.groupexp.networking.MemberHealthUpdate;
import com.groupexp.networking.MemberOnlineStatusUpdate;
import com.groupexp.networking.MemberSnapshot;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the client's view of its group members' status effects: the local countdown derived from
 * the synchronized end tick (no packet per tick), whole-set replacement, clearing when a member goes
 * offline, and the same strict ordering and unknown-member safety the rest of the store enforces.
 */
class ClientGroupEffectStoreTest {

    private static final String OVERWORLD = "minecraft:overworld";
    private static final String SPEED = "minecraft:speed";
    private static final String STRENGTH = "minecraft:strength";

    private final UUID self = UUID.randomUUID();
    private final UUID peer = UUID.randomUUID();
    private final UUID stranger = UUID.randomUUID();
    private final ClientGroupStateStore store = new ClientGroupStateStore();

    private MemberSnapshot member(UUID id, String name, boolean online, List<MemberEffect> effects) {
        return new MemberSnapshot(id, name, online, online ? OVERWORLD : "", online ? 20f : 0f, online ? 20f : 0f,
                "skin", "sig", effects);
    }

    private GroupSnapshotPayload snapshot(long sequence, List<MemberEffect> peerEffects) {
        return GroupSnapshotPayload.of(sequence, "Crew", List.of(
                member(self, "Ada", true, List.of()),
                member(peer, "Bob", true, peerEffects)));
    }

    private static List<MemberEffect> speed(int remainingTicks, long gameTick) {
        return List.of(MemberEffect.finite(SPEED, 0, false, remainingTicks, gameTick));
    }

    @Test
    void aSnapshotCarriesEachMembersEffects() {
        store.apply(snapshot(1L, speed(600, 100L)));

        assertEquals(1, store.effects(peer).size());
        assertEquals(SPEED, store.effects(peer).get(0).effectId());
        assertTrue(store.effects(self).isEmpty());
        assertEquals(store.effects(peer), store.currentGroup().orElseThrow().members().get(1).effects());
    }

    @Test
    void remainingDurationIsDerivedLocallyBetweenUpdates() {
        store.apply(snapshot(1L, speed(600, 100L)));

        MemberEffect effect = store.effects(peer).get(0);
        assertEquals(600, effect.remainingTicksAt(100L));
        assertEquals(300, effect.remainingTicksAt(400L), "the countdown needs no further packets");
        assertEquals(0, effect.remainingTicksAt(700L));

        assertEquals(1, store.activeEffects(peer, 699L).size());
        assertTrue(store.activeEffects(peer, 700L).isEmpty(), "an expired effect drops out on its own");
        assertEquals(1L, store.appliedStateVersion(), "and none of that applied any payload");
    }

    @Test
    void anEffectsUpdateReplacesTheWholeSet() {
        store.apply(snapshot(1L, speed(600, 100L)));

        assertTrue(store.apply(new MemberEffectsUpdate(2L, peer, List.of(
                MemberEffect.finite(SPEED, 1, false, 400, 300L),
                MemberEffect.infinite(STRENGTH, 0, true)))));

        assertEquals(List.of(SPEED, STRENGTH), store.effects(peer).stream().map(MemberEffect::effectId).toList());
        assertEquals(1, store.effects(peer).get(0).amplifier());
        assertEquals(700L, store.effects(peer).get(0).endGameTick());
        assertTrue(store.effects(peer).get(1).infinite());

        assertTrue(store.apply(new MemberEffectsUpdate(3L, peer, List.of())));
        assertTrue(store.effects(peer).isEmpty(), "an empty update removes every effect");
    }

    @Test
    void otherIncrementalUpdatesLeaveEffectsAlone() {
        store.apply(snapshot(1L, speed(600, 100L)));

        store.apply(new MemberHealthUpdate(2L, peer, 7f, 20f));
        store.apply(new com.groupexp.networking.MemberDimensionUpdate(3L, peer, "minecraft:the_nether"));
        store.apply(new com.groupexp.networking.MemberProfileUpdate(4L, peer, "Bobby", "new-skin", "new-sig"));

        assertEquals(1, store.effects(peer).size());
        assertEquals(700L, store.effects(peer).get(0).endGameTick());
    }

    @Test
    void aMemberGoingOfflineLosesEveryEffect() {
        store.apply(snapshot(1L, speed(600, 100L)));

        assertTrue(store.apply(new MemberOnlineStatusUpdate(2L, peer, false)));

        assertTrue(store.effects(peer).isEmpty(), "effects only exist while a member is connected");
        assertFalse(store.currentGroup().orElseThrow().members().get(1).online());

        // An effects update that races the disconnect cannot resurrect them either.
        assertTrue(store.apply(new MemberEffectsUpdate(3L, peer, speed(600, 100L))));
        assertTrue(store.effects(peer).isEmpty());

        assertTrue(store.apply(new MemberOnlineStatusUpdate(4L, peer, true)));
        assertTrue(store.apply(new MemberEffectsUpdate(5L, peer, speed(600, 900L))));
        assertEquals(1, store.effects(peer).size(), "coming back online lets effects be synchronized again");
    }

    @Test
    void staleOrOutOfOrderEffectUpdatesAreIgnored() {
        store.apply(snapshot(5L, speed(600, 100L)));

        assertFalse(store.apply(new MemberEffectsUpdate(5L, peer, List.of())), "same sequence is stale");
        assertFalse(store.apply(new MemberEffectsUpdate(4L, peer, List.of())), "older sequence is stale");
        assertEquals(1, store.effects(peer).size());
        assertEquals(5L, store.appliedStateVersion());

        assertTrue(store.apply(new MemberEffectsUpdate(6L, peer, List.of())));
        assertTrue(store.effects(peer).isEmpty());
    }

    @Test
    void effectsAboutAnUnknownMemberAreHarmlesslyIgnoredButStillAdvanceOrdering() {
        store.apply(snapshot(1L, List.of()));

        assertTrue(store.apply(new MemberEffectsUpdate(2L, stranger, speed(600, 100L))));

        assertTrue(store.effects(stranger).isEmpty());
        assertEquals(2, store.currentGroup().orElseThrow().members().size());
        assertEquals(2L, store.appliedStateVersion());
        assertTrue(store.apply(new MemberEffectsUpdate(3L, peer, speed(600, 100L))));
        assertEquals(1, store.effects(peer).size());
    }

    @Test
    void resetAndNoGroupSnapshotsDropEveryKnownEffect() {
        store.apply(snapshot(1L, speed(600, 100L)));

        store.apply(GroupSnapshotPayload.noGroup(2L));
        assertTrue(store.effects(peer).isEmpty());

        store.apply(snapshot(3L, speed(600, 100L)));
        store.reset();
        assertTrue(store.effects(peer).isEmpty());
        assertTrue(store.activeEffects(peer, 0L).isEmpty());
    }

    @Test
    void exposedEffectListsAreImmutable() {
        store.apply(snapshot(1L, speed(600, 100L)));

        assertThrows(UnsupportedOperationException.class, () -> store.effects(peer).clear());
        assertThrows(UnsupportedOperationException.class, () -> store.activeEffects(peer, 100L).clear());
        assertThrows(NullPointerException.class, () -> store.effects(null));
    }

    @Test
    void effectsFromAnUnknownRegistryIdAreStoredAndCountedDownLikeAnyOther() {
        store.apply(snapshot(1L, List.of()));

        store.apply(new MemberEffectsUpdate(2L, peer, List.of(
                MemberEffect.finite("some_mod:arcane_haste", 2, false, 200, 1_000L))));

        MemberEffect effect = store.effects(peer).get(0);
        assertEquals("some_mod:arcane_haste", effect.effectId());
        assertEquals(2, effect.amplifier());
        assertEquals(100, effect.remainingTicksAt(1_100L));
        assertTrue(store.activeEffects(peer, 1_300L).isEmpty());
    }
}
