package com.groupexp.networking.privatexp.sync;

import com.groupexp.config.GroupExpConfig;
import com.groupexp.networking.privatexp.PrivateXpBatchUpdatePayload;
import com.groupexp.networking.privatexp.PrivateXpPayload;
import com.groupexp.networking.privatexp.PrivateXpRemovePayload;
import com.groupexp.networking.privatexp.PrivateXpRemoveReason;
import com.groupexp.networking.privatexp.PrivateXpSpawnPayload;
import com.groupexp.networking.privatexp.PrivateXpTransport;
import com.groupexp.networking.privatexp.PrivateXpUpdatePayload;
import com.groupexp.xp.PlayerSnapshot;
import com.groupexp.xp.privatexp.PrivateXpAllocation;
import com.groupexp.xp.privatexp.PrivateXpCollectResult;
import com.groupexp.xp.privatexp.PrivateXpService;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that {@link PrivateXpSyncCoordinator} only ever sends a given allocation's payloads to
 * its assigned owner, and that {@link ClientPrivateXpStore} correctly applies (and safely ignores
 * stale/out-of-order) targeted payloads -- the networking half of the ownership/visibility
 * guarantee this feature depends on.
 */
class PrivateXpSyncCoordinatorTest {

    private static final String OVERWORLD = "minecraft:overworld";

    /** Fake transport that records every send, so tests can assert exactly who received what. */
    private static final class RecordingTransport implements PrivateXpTransport {
        final List<UUID> recipients = new ArrayList<>();
        final List<PrivateXpPayload> payloads = new ArrayList<>();

        @Override
        public void sendToPlayer(UUID playerId, PrivateXpPayload payload) {
            recipients.add(playerId);
            payloads.add(payload);
        }

        void clear() {
            recipients.clear();
            payloads.clear();
        }
    }

    @Test
    void onlyTheOwnerEverReceivesPayloadsForTheirAllocation() {
        PrivateXpService service = new PrivateXpService();
        RecordingTransport transport = new RecordingTransport();
        PrivateXpSyncCoordinator coordinator = new PrivateXpSyncCoordinator(service, transport);

        UUID owner = UUID.randomUUID();
        UUID otherPlayer = UUID.randomUUID();

        PrivateXpAllocation allocation = coordinator.createAndSpawn(owner, 9, OVERWORLD, 0, 0, 0, 0L);
        assertEquals(1, transport.recipients.size());
        assertEquals(owner, transport.recipients.get(0));
        assertTrue(transport.payloads.get(0) instanceof PrivateXpSpawnPayload);

        PlayerSnapshot ownerSnapshot = new PlayerSnapshot(owner, true, true, OVERWORLD, 50, 0, 0, 20f);
        coordinator.tick(Map.of(owner, ownerSnapshot), GroupExpConfig.defaults(), 100L);

        PlayerSnapshot atOwnerPosition = new PlayerSnapshot(owner, true, true, OVERWORLD,
                allocation.currentX(), allocation.currentY(), allocation.currentZ(), 20f);

        // An unrelated player attempting collection is rejected and never messaged about it.
        PrivateXpCollectResult intruderAttempt = coordinator.attemptCollect(
                allocation.allocationId(), otherPlayer, atOwnerPosition, 200L);
        assertTrue(intruderAttempt.isSuccess() == false);

        for (UUID recipient : transport.recipients) {
            assertEquals(owner, recipient, "no payload for this allocation may ever be sent to anyone but its owner");
        }
    }

    @Test
    void collectingSendsARemovePayloadWithCollectedReason() {
        PrivateXpService service = new PrivateXpService();
        RecordingTransport transport = new RecordingTransport();
        PrivateXpSyncCoordinator coordinator = new PrivateXpSyncCoordinator(service, transport);

        UUID owner = UUID.randomUUID();
        PrivateXpAllocation allocation = coordinator.createAndSpawn(owner, 9, OVERWORLD, 5, 5, 5, 0L);
        PlayerSnapshot ownerAtAllocation = new PlayerSnapshot(owner, true, true, OVERWORLD, 5, 5, 5, 20f);

        PrivateXpCollectResult result = coordinator.attemptCollect(allocation.allocationId(), owner, ownerAtAllocation, 10L);
        assertTrue(result.isSuccess());

        PrivateXpPayload last = transport.payloads.get(transport.payloads.size() - 1);
        assertTrue(last instanceof PrivateXpRemovePayload);
        assertEquals(PrivateXpRemoveReason.COLLECTED, ((PrivateXpRemovePayload) last).reason());
    }

    @Test
    void expiryTickSendsARemovePayloadWithExpiredReason() {
        PrivateXpService service = new PrivateXpService();
        RecordingTransport transport = new RecordingTransport();
        PrivateXpSyncCoordinator coordinator = new PrivateXpSyncCoordinator(service, transport);
        GroupExpConfig shortLifetime = GroupExpConfig.of(1, 128.0, 2.0, 1L); // 1 second lifetime

        UUID owner = UUID.randomUUID();
        coordinator.createAndSpawn(owner, 9, OVERWORLD, 0, 0, 0, 0L);

        coordinator.tick(Map.of(), shortLifetime, 0L); // reserved at t=0
        coordinator.tick(Map.of(), shortLifetime, 1_000L); // past 1s lifetime -> expires

        boolean sawExpiredRemove = transport.payloads.stream()
                .anyMatch(p -> p instanceof PrivateXpRemovePayload remove && remove.reason() == PrivateXpRemoveReason.EXPIRED);
        assertTrue(sawExpiredRemove);
        assertEquals(0, service.count());
    }

    @Test
    void clientStoreAppliesOnlyStrictlyNewerPayloadsAndIgnoresStaleOnes() {
        ClientPrivateXpStore store = new ClientPrivateXpStore();
        UUID allocationId = UUID.randomUUID();

        PrivateXpSpawnPayload spawn = new PrivateXpSpawnPayload(1L, allocationId, 9, OVERWORLD, 0, 0, 0);
        assertTrue(store.apply(spawn));
        assertEquals(1, store.all().size());

        PrivateXpUpdatePayload update = new PrivateXpUpdatePayload(2L, allocationId, 5, 5, 5, false);
        assertTrue(store.apply(update));
        assertEquals(5.0, store.find(allocationId).orElseThrow().x());

        // A stale, already-applied sequence number must be ignored, not silently re-applied.
        PrivateXpUpdatePayload staleUpdate = new PrivateXpUpdatePayload(2L, allocationId, 99, 99, 99, false);
        assertTrue(!store.apply(staleUpdate));
        assertEquals(5.0, store.find(allocationId).orElseThrow().x(), "stale update must not overwrite newer state");

        PrivateXpRemovePayload remove = new PrivateXpRemovePayload(3L, allocationId, PrivateXpRemoveReason.COLLECTED);
        assertTrue(store.apply(remove));
        assertTrue(store.find(allocationId).isEmpty());
    }

    @Test
    void movementIsCoalescedIntoOneBatchedPayloadPerOwnerPerSendInterval() {
        PrivateXpService service = new PrivateXpService();
        RecordingTransport transport = new RecordingTransport();
        PrivateXpSyncCoordinator coordinator = new PrivateXpSyncCoordinator(service, transport);

        UUID owner = UUID.randomUUID();
        for (int i = 0; i < 3; i++) {
            coordinator.createAndSpawn(owner, 5, OVERWORLD, 40 + i, 0, 0, 0L);
        }
        transport.clear();

        PlayerSnapshot ownerSnapshot = new PlayerSnapshot(owner, true, true, OVERWORLD, 0, 0, 0, 20f);
        long now = 0L;
        for (int tick = 0; tick < PrivateXpSyncCoordinator.SEND_INTERVAL_TICKS; tick++) {
            now += 50L;
            coordinator.tick(Map.of(owner, ownerSnapshot), GroupExpConfig.defaults(), now);
        }

        assertEquals(1, transport.payloads.size(),
                "three allocations moving twice must still cost exactly one payload per send interval");
        assertEquals(List.of(owner), transport.recipients);
        PrivateXpBatchUpdatePayload batch = assertBatch(transport.payloads.get(0));
        assertEquals(3, batch.entries().size());
        // Every entry carries the latest authoritative position, not a queued backlog of old ones.
        for (PrivateXpBatchUpdatePayload.Entry entry : batch.entries()) {
            PrivateXpAllocation live = service.find(entry.allocationId()).orElseThrow();
            assertEquals(live.currentX(), entry.x());
            assertEquals(live.currentY(), entry.y());
            assertEquals(live.currentZ(), entry.z());
            assertEquals(live.reserved(), entry.reserved());
        }
    }

    @Test
    void aSingleMovingAllocationStillUsesThePlainUpdatePayload() {
        PrivateXpService service = new PrivateXpService();
        RecordingTransport transport = new RecordingTransport();
        PrivateXpSyncCoordinator coordinator = new PrivateXpSyncCoordinator(service, transport);

        UUID owner = UUID.randomUUID();
        coordinator.createAndSpawn(owner, 5, OVERWORLD, 40, 0, 0, 0L);
        transport.clear();

        PlayerSnapshot ownerSnapshot = new PlayerSnapshot(owner, true, true, OVERWORLD, 0, 0, 0, 20f);
        long now = 0L;
        for (int tick = 0; tick < PrivateXpSyncCoordinator.SEND_INTERVAL_TICKS; tick++) {
            now += 50L;
            coordinator.tick(Map.of(owner, ownerSnapshot), GroupExpConfig.defaults(), now);
        }

        assertEquals(1, transport.payloads.size());
        assertTrue(transport.payloads.get(0) instanceof PrivateXpUpdatePayload);
    }

    @Test
    void eachOwnersBatchOnlyEverContainsTheirOwnAllocations() {
        PrivateXpService service = new PrivateXpService();
        RecordingTransport transport = new RecordingTransport();
        PrivateXpSyncCoordinator coordinator = new PrivateXpSyncCoordinator(service, transport);

        UUID owner = UUID.randomUUID();
        UUID otherOwner = UUID.randomUUID();
        List<UUID> ownersAllocations = List.of(
                coordinator.createAndSpawn(owner, 3, OVERWORLD, 30, 0, 0, 0L).allocationId(),
                coordinator.createAndSpawn(owner, 4, OVERWORLD, 31, 0, 0, 0L).allocationId());
        List<UUID> othersAllocations = List.of(
                coordinator.createAndSpawn(otherOwner, 5, OVERWORLD, 32, 0, 0, 0L).allocationId(),
                coordinator.createAndSpawn(otherOwner, 6, OVERWORLD, 33, 0, 0, 0L).allocationId());
        transport.clear();

        Map<UUID, PlayerSnapshot> snapshots = Map.of(
                owner, new PlayerSnapshot(owner, true, true, OVERWORLD, 0, 0, 0, 20f),
                otherOwner, new PlayerSnapshot(otherOwner, true, true, OVERWORLD, 100, 0, 0, 20f));
        long now = 0L;
        for (int tick = 0; tick < PrivateXpSyncCoordinator.SEND_INTERVAL_TICKS; tick++) {
            now += 50L;
            coordinator.tick(snapshots, GroupExpConfig.defaults(), now);
        }

        assertEquals(2, transport.payloads.size(), "one payload per owner, never a shared broadcast");
        for (int i = 0; i < transport.payloads.size(); i++) {
            UUID recipient = transport.recipients.get(i);
            List<UUID> allowed = recipient.equals(owner) ? ownersAllocations : othersAllocations;
            for (PrivateXpBatchUpdatePayload.Entry entry : assertBatch(transport.payloads.get(i)).entries()) {
                assertTrue(allowed.contains(entry.allocationId()),
                        "a batch must never mention an allocation its recipient does not own");
            }
        }
    }

    @Test
    void removalsAreSentImmediatelyAndDropAnyPendingMovementForThatAllocation() {
        PrivateXpService service = new PrivateXpService();
        RecordingTransport transport = new RecordingTransport();
        PrivateXpSyncCoordinator coordinator = new PrivateXpSyncCoordinator(service, transport);

        UUID owner = UUID.randomUUID();
        PrivateXpAllocation allocation = coordinator.createAndSpawn(owner, 8, OVERWORLD, 1, 0, 0, 0L);
        transport.clear();

        PlayerSnapshot approaching = new PlayerSnapshot(owner, true, true, OVERWORLD, 0, 0, 0, 20f);
        coordinator.tick(Map.of(owner, approaching), GroupExpConfig.defaults(), 50L);
        assertTrue(transport.payloads.isEmpty(), "movement waits for the flush interval");

        PlayerSnapshot atAllocation = new PlayerSnapshot(owner, true, true, OVERWORLD,
                service.find(allocation.allocationId()).orElseThrow().currentX(), 0, 0, 20f);
        assertTrue(coordinator.attemptCollect(allocation.allocationId(), owner, atAllocation, 60L).isSuccess());

        assertEquals(1, transport.payloads.size(), "a removal must not wait for the next flush");
        assertTrue(transport.payloads.get(0) instanceof PrivateXpRemovePayload);
        assertEquals(0, coordinator.flushPendingUpdates(), "nothing stale may follow a removal");
        assertEquals(1, transport.payloads.size());
    }

    @Test
    void anAutoCollectedAllocationIsReportedAndRemovedAsCollected() {
        PrivateXpService service = new PrivateXpService();
        RecordingTransport transport = new RecordingTransport();
        PrivateXpSyncCoordinator coordinator = new PrivateXpSyncCoordinator(service, transport);
        GroupExpConfig slowMagnet = GroupExpConfig.of(1, 128.0, 0.01, 300L);

        UUID owner = UUID.randomUUID();
        coordinator.createAndSpawn(owner, 13, OVERWORLD, 0, 0, 0, 0L);
        transport.clear();
        PlayerSnapshot farButReachable = new PlayerSnapshot(owner, true, true, OVERWORLD, 100_000, 0, 0, 20f);

        long now = 0L;
        PrivateXpService.TickReport lastReport = null;
        while (now < PrivateXpService.MAX_ACTIVE_HOMING_MILLIS) {
            now += 50L;
            lastReport = coordinator.tick(Map.of(owner, farButReachable), slowMagnet, now);
        }

        assertEquals(1, lastReport.autoCollected().size());
        assertEquals(13, lastReport.autoCollected().get(0).amount());
        PrivateXpPayload last = transport.payloads.get(transport.payloads.size() - 1);
        assertTrue(last instanceof PrivateXpRemovePayload);
        assertEquals(PrivateXpRemoveReason.COLLECTED, ((PrivateXpRemovePayload) last).reason(),
                "an auto-collected allocation is awarded to its owner, so the client sees a collection");
        for (UUID recipient : transport.recipients) {
            assertEquals(owner, recipient);
        }
    }

    @Test
    void sequenceNumbersStayStrictlyIncreasingAcrossSpawnsBatchesAndRemovals() {
        PrivateXpService service = new PrivateXpService();
        RecordingTransport transport = new RecordingTransport();
        PrivateXpSyncCoordinator coordinator = new PrivateXpSyncCoordinator(service, transport);

        UUID owner = UUID.randomUUID();
        PrivateXpAllocation first = coordinator.createAndSpawn(owner, 2, OVERWORLD, 20, 0, 0, 0L);
        coordinator.createAndSpawn(owner, 3, OVERWORLD, 21, 0, 0, 0L);

        PlayerSnapshot ownerSnapshot = new PlayerSnapshot(owner, true, true, OVERWORLD, 0, 0, 0, 20f);
        long now = 0L;
        for (int tick = 0; tick < PrivateXpSyncCoordinator.SEND_INTERVAL_TICKS * 2; tick++) {
            now += 50L;
            coordinator.tick(Map.of(owner, ownerSnapshot), GroupExpConfig.defaults(), now);
        }
        coordinator.invalidate(first.allocationId());

        long previous = 0L;
        ClientPrivateXpStore store = new ClientPrivateXpStore();
        for (PrivateXpPayload payload : transport.payloads) {
            assertTrue(payload.stateVersion() > previous,
                    "every payload to one recipient must advance the sequence exactly once");
            previous = payload.stateVersion();
            assertTrue(store.apply(payload), "a client must accept every payload in the order it was sent");
        }
        assertEquals(1, store.all().size(), "the client ends up with exactly what the server still tracks");
        assertEquals(service.count(), store.all().size());
    }

    @Test
    void aFreshLoginDropsMovementLeftPendingFromTheOldConnection() {
        PrivateXpService service = new PrivateXpService();
        RecordingTransport transport = new RecordingTransport();
        PrivateXpSyncCoordinator coordinator = new PrivateXpSyncCoordinator(service, transport);

        UUID owner = UUID.randomUUID();
        coordinator.createAndSpawn(owner, 4, OVERWORLD, 10, 0, 0, 0L);
        PlayerSnapshot ownerSnapshot = new PlayerSnapshot(owner, true, true, OVERWORLD, 0, 0, 0, 20f);
        coordinator.tick(Map.of(owner, ownerSnapshot), GroupExpConfig.defaults(), 50L);
        transport.clear();

        coordinator.onPlayerLogin(owner);
        assertEquals(1, coordinator.resendSpawns(owner));
        assertEquals(0, coordinator.flushPendingUpdates(), "a resync supersedes anything left pending");

        assertEquals(1, transport.payloads.size());
        PrivateXpSpawnPayload spawn = (PrivateXpSpawnPayload) transport.payloads.get(0);
        assertEquals(1L, spawn.stateVersion(), "a fresh connection restarts sequencing at one");
        assertEquals(service.allocationsForOwner(owner).get(0).currentX(), spawn.x(),
                "the resent spawn already carries the newest position");
    }

    private static PrivateXpBatchUpdatePayload assertBatch(PrivateXpPayload payload) {
        assertTrue(payload instanceof PrivateXpBatchUpdatePayload,
                "expected a batched update, but was " + payload.getClass().getSimpleName());
        return (PrivateXpBatchUpdatePayload) payload;
    }
}
