package com.groupexp.networking.privatexp.sync;

import com.groupexp.config.GroupExpConfig;
import com.groupexp.networking.privatexp.PrivateXpPayload;
import com.groupexp.networking.privatexp.PrivateXpSpawnPayload;
import com.groupexp.networking.privatexp.PrivateXpTransport;
import com.groupexp.persistence.privatexp.PrivateXpRepository;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the two seams the per-server runtime composition depends on: rebuilding an owner's private
 * XP visuals after a login/respawn/dimension change, and mirroring a tick's state change into the
 * repository's dirty tracking while the coordinator (not the repository) owns the mutation.
 */
class PrivateXpRuntimeIntegrationTest {

    private static final String OVERWORLD = "minecraft:overworld";
    private static final String NETHER = "minecraft:the_nether";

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
    void resendSpawnsRebuildsOnlyTheRequestedOwnersVisuals() {
        PrivateXpService service = new PrivateXpService();
        RecordingTransport transport = new RecordingTransport();
        PrivateXpSyncCoordinator coordinator = new PrivateXpSyncCoordinator(service, transport);

        UUID owner = UUID.randomUUID();
        UUID otherOwner = UUID.randomUUID();
        coordinator.createAndSpawn(owner, 4, OVERWORLD, 1, 2, 3, 0L);
        coordinator.createAndSpawn(owner, 6, NETHER, 4, 5, 6, 0L);
        coordinator.createAndSpawn(otherOwner, 8, OVERWORLD, 7, 8, 9, 0L);
        transport.clear();

        assertEquals(2, coordinator.resendSpawns(owner));

        assertEquals(List.of(owner, owner), transport.recipients);
        assertTrue(transport.payloads.stream().allMatch(payload -> payload instanceof PrivateXpSpawnPayload));
        // A fresh connection restarts sequencing, so the resent spawns must still be strictly newer
        // than anything the client had applied before.
        assertTrue(((PrivateXpSpawnPayload) transport.payloads.get(1)).stateVersion()
                > ((PrivateXpSpawnPayload) transport.payloads.get(0)).stateVersion());
    }

    @Test
    void resendSpawnsIsANoOpForAnOwnerWithNothingOutstanding() {
        RecordingTransport transport = new RecordingTransport();
        PrivateXpSyncCoordinator coordinator = new PrivateXpSyncCoordinator(new PrivateXpService(), transport);

        assertEquals(0, coordinator.resendSpawns(UUID.randomUUID()));
        assertTrue(transport.recipients.isEmpty());
    }

    @Test
    void tickReportsStateChangesSoTheRepositoryCanTrackDirtiness() {
        PrivateXpRepository repository = new PrivateXpRepository();
        RecordingTransport transport = new RecordingTransport();
        PrivateXpSyncCoordinator coordinator = new PrivateXpSyncCoordinator(repository.service(), transport);

        UUID owner = UUID.randomUUID();
        PrivateXpAllocation allocation = coordinator.createAndSpawn(owner, 5, OVERWORLD, 10, 0, 0, 0L);
        // The coordinator owns the mutation, so the runtime is what reports it back to the repository.
        repository.markDirty();
        assertTrue(repository.isDirty());
        repository.markSaved();
        assertFalse(repository.isDirty());

        PlayerSnapshot ownerSnapshot = new PlayerSnapshot(owner, true, true, OVERWORLD, 0, 0, 0, 20f);
        PrivateXpService.TickReport moved =
                coordinator.tick(Map.of(owner, ownerSnapshot), GroupExpConfig.defaults(), 50L);

        assertEquals(1, moved.updated().size());
        assertTrue(moved.expired().isEmpty());
        assertTrue(moved.updated().get(0).currentX() < allocation.currentX(), "the allocation should home inward");

        // Nothing outstanding changed state, so a tick must report nothing and leave the repository clean.
        PrivateXpRepository empty = new PrivateXpRepository();
        PrivateXpSyncCoordinator idle = new PrivateXpSyncCoordinator(empty.service(), new RecordingTransport());
        PrivateXpService.TickReport idleReport = idle.tick(Map.of(), GroupExpConfig.defaults(), 60L);
        assertTrue(idleReport.updated().isEmpty());
        assertTrue(idleReport.expired().isEmpty());
        assertTrue(idleReport.autoCollected().isEmpty());
        assertTrue(idleReport.isEmpty());
        assertFalse(empty.isDirty());
    }

    @Test
    void everyPointOfAssignedExperienceIsAccountedForExactlyOnce() {
        PrivateXpRepository repository = new PrivateXpRepository();
        RecordingTransport transport = new RecordingTransport();
        PrivateXpSyncCoordinator coordinator = new PrivateXpSyncCoordinator(repository.service(), transport);
        GroupExpConfig config = GroupExpConfig.of(1, 128.0, 2.0, 1L); // 1s reservation, so expiry is reachable

        UUID collector = UUID.randomUUID();
        UUID absentOwner = UUID.randomUUID();
        int assigned = 0;
        for (int amount : new int[] {3, 5, 7}) {
            coordinator.createAndSpawn(collector, amount, OVERWORLD, 2, 0, 0, 0L);
            assigned += amount;
        }
        coordinator.createAndSpawn(absentOwner, 11, OVERWORLD, 50, 0, 0, 0L);
        assigned += 11;

        // The collector walks their allocations in; the absent owner never comes back.
        int awarded = 0;
        int lostToExpiry = 0;
        long now = 0L;
        for (int tick = 0; tick < 200; tick++) {
            now += 50L;
            PlayerSnapshot atAllocations = new PlayerSnapshot(collector, true, true, OVERWORLD, 2, 0, 0, 20f);
            PrivateXpService.TickReport report = coordinator.tick(Map.of(collector, atAllocations), config, now);
            for (PrivateXpAllocation allocation : report.autoCollected()) {
                awarded += allocation.amount();
            }
            for (PrivateXpAllocation allocation : report.expired()) {
                lostToExpiry += allocation.amount();
            }
            for (PrivateXpAllocation allocation : repository.allocationsForOwner(collector)) {
                PrivateXpCollectResult result =
                        coordinator.attemptCollect(allocation.allocationId(), collector, atAllocations, now);
                if (result.isSuccess()) {
                    awarded += result.allocation().amount();
                }
            }
        }

        assertEquals(15, awarded, "the collector receives exactly the points assigned to them, no more, no less");
        assertEquals(11, lostToExpiry, "the absent owner's reservation expires unclaimed, and only theirs");
        assertEquals(assigned, awarded + lostToExpiry, "no point of assigned experience may be invented or duplicated");
        assertEquals(0, repository.count());
        // Not one payload about any of this ever went anywhere but the owner it concerned.
        for (int i = 0; i < transport.payloads.size(); i++) {
            assertTrue(transport.recipients.get(i).equals(collector) || transport.recipients.get(i).equals(absentOwner));
        }
    }
}
