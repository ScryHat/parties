package com.groupexp.networking.privatexp.sync;

import com.groupexp.networking.privatexp.PrivateXpBatchUpdatePayload;
import com.groupexp.networking.privatexp.PrivateXpRemovePayload;
import com.groupexp.networking.privatexp.PrivateXpRemoveReason;
import com.groupexp.networking.privatexp.PrivateXpSpawnPayload;
import com.groupexp.networking.privatexp.PrivateXpUpdatePayload;
import com.groupexp.networking.privatexp.sync.ClientPrivateXpStore.VisualState;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the client half of batched movement: applying a batch must be indistinguishable from
 * applying the same updates one by one, and every visual must keep enough state for a renderer to
 * interpolate between position updates instead of snapping once per received payload.
 */
class ClientPrivateXpStoreTest {

    private static final String OVERWORLD = "minecraft:overworld";

    @Test
    void aBatchUpdatesEveryKnownAllocationAtOnce() {
        ClientPrivateXpStore store = new ClientPrivateXpStore();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID neverSpawned = UUID.randomUUID();

        assertTrue(store.apply(new PrivateXpSpawnPayload(1L, first, 5, OVERWORLD, 0, 0, 0)));
        assertTrue(store.apply(new PrivateXpSpawnPayload(2L, second, 6, OVERWORLD, 10, 0, 0)));

        assertTrue(store.apply(new PrivateXpBatchUpdatePayload(3L, List.of(
                new PrivateXpBatchUpdatePayload.Entry(first, 1, 2, 3, false),
                new PrivateXpBatchUpdatePayload.Entry(second, 4, 5, 6, true),
                new PrivateXpBatchUpdatePayload.Entry(neverSpawned, 7, 8, 9, false)))));

        VisualState firstState = store.find(first).orElseThrow();
        assertEquals(1.0, firstState.x());
        assertEquals(3.0, firstState.z());
        assertEquals(5, firstState.amount(), "a batch entry must not disturb data only the spawn carried");
        assertFalse(firstState.reserved());

        VisualState secondState = store.find(second).orElseThrow();
        assertEquals(4.0, secondState.x());
        assertTrue(secondState.reserved());

        assertTrue(store.find(neverSpawned).isEmpty(),
                "an entry for an unknown allocation must be ignored, never invented");
        assertEquals(3L, store.appliedStateVersion());
    }

    @Test
    void aStaleBatchIsIgnoredWholesale() {
        ClientPrivateXpStore store = new ClientPrivateXpStore();
        UUID allocationId = UUID.randomUUID();
        store.apply(new PrivateXpSpawnPayload(1L, allocationId, 5, OVERWORLD, 0, 0, 0));
        store.apply(new PrivateXpUpdatePayload(4L, allocationId, 2, 2, 2, false));

        assertFalse(store.apply(new PrivateXpBatchUpdatePayload(4L, List.of(
                new PrivateXpBatchUpdatePayload.Entry(allocationId, 99, 99, 99, true)))));

        assertEquals(2.0, store.find(allocationId).orElseThrow().x());
        assertEquals(4L, store.appliedStateVersion());
    }

    @Test
    void everyVisualKeepsThePreviousPositionSoMotionCanBeInterpolated() {
        ClientPrivateXpStore store = new ClientPrivateXpStore();
        UUID allocationId = UUID.randomUUID();
        store.apply(new PrivateXpSpawnPayload(1L, allocationId, 5, OVERWORLD, 0, 0, 0));

        VisualState spawned = store.find(allocationId).orElseThrow();
        assertEquals(0.0, spawned.interpolatedX(0.0));
        assertEquals(0.0, spawned.interpolatedX(1.0), "a brand-new visual has nothing to move between");

        store.apply(new PrivateXpUpdatePayload(2L, allocationId, 10, 20, -30, false));
        VisualState moved = store.find(allocationId).orElseThrow();

        assertEquals(0.0, moved.previousX());
        assertEquals(10.0, moved.x());
        assertEquals(0.0, moved.interpolatedX(0.0));
        assertEquals(5.0, moved.interpolatedX(0.5));
        assertEquals(10.0, moved.interpolatedX(1.0));
        assertEquals(10.0, moved.interpolatedY(0.5));
        assertEquals(-15.0, moved.interpolatedZ(0.5));

        // Out-of-range or nonsensical alphas clamp instead of extrapolating past the real positions.
        assertEquals(0.0, moved.interpolatedX(-1.0));
        assertEquals(10.0, moved.interpolatedX(2.0));
        assertEquals(0.0, moved.interpolatedX(Double.NaN));

        store.apply(new PrivateXpBatchUpdatePayload(3L, List.of(
                new PrivateXpBatchUpdatePayload.Entry(allocationId, 20, 20, -30, false))));
        assertEquals(10.0, store.find(allocationId).orElseThrow().previousX(),
                "a batched move must also leave a position to interpolate from");
    }

    @Test
    void resetClearsEverythingSoAFreshConnectionStartsClean() {
        ClientPrivateXpStore store = new ClientPrivateXpStore();
        UUID allocationId = UUID.randomUUID();
        store.apply(new PrivateXpSpawnPayload(9L, allocationId, 5, OVERWORLD, 0, 0, 0));

        store.reset();

        assertEquals(0L, store.appliedStateVersion());
        assertTrue(store.all().isEmpty());
        assertTrue(store.apply(new PrivateXpSpawnPayload(1L, allocationId, 5, OVERWORLD, 0, 0, 0)));
        assertTrue(store.apply(new PrivateXpRemovePayload(2L, allocationId, PrivateXpRemoveReason.COLLECTED)));
        assertTrue(store.all().isEmpty());
    }
}
