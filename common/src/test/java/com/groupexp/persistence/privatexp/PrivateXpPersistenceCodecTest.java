package com.groupexp.persistence.privatexp;

import com.groupexp.persistence.PersistentValue.Compound;
import com.groupexp.xp.privatexp.PrivateXpAllocation;
import com.groupexp.xp.privatexp.PrivateXpService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that outstanding and reserved private XP allocations survive an encode/decode round
 * trip exactly, simulating what a loader adapter does across a server restart.
 */
class PrivateXpPersistenceCodecTest {

    private static final String OVERWORLD = "minecraft:overworld";

    @Test
    void outstandingAndReservedAllocationsSurviveARoundTrip() {
        PrivateXpRepository repository = new PrivateXpRepository();
        UUID owner = UUID.randomUUID();
        PrivateXpAllocation active = repository.create(owner, 12, OVERWORLD, 100.5, 64.0, -32.25, 1_000L);

        // Force a reservation by ticking with the owner unreachable, so a reserved allocation is
        // also covered by the round trip (not just plain active ones).
        repository.tick(java.util.Map.of(), com.groupexp.config.GroupExpConfig.defaults(), 2_000L);
        PrivateXpAllocation reserved = repository.find(active.allocationId()).orElseThrow();
        assertTrue(reserved.reserved());

        assertTrue(repository.isDirty());
        Compound snapshot = repository.exportSnapshot();
        repository.markSaved();
        assertFalse(repository.isDirty());

        // Simulate a server restart: a brand-new repository loading only the exported snapshot.
        PrivateXpRepository restarted = new PrivateXpRepository();
        restarted.loadFrom(snapshot);
        assertFalse(restarted.isDirty(), "a clean round trip should not require an immediate re-save");

        List<PrivateXpAllocation> restoredAllocations = restarted.allAllocations();
        assertEquals(1, restoredAllocations.size());
        PrivateXpAllocation restoredAllocation = restoredAllocations.get(0);

        assertEquals(reserved.allocationId(), restoredAllocation.allocationId());
        assertEquals(reserved.ownerId(), restoredAllocation.ownerId());
        assertEquals(reserved.amount(), restoredAllocation.amount());
        assertEquals(reserved.dimensionId(), restoredAllocation.dimensionId());
        assertEquals(reserved.originX(), restoredAllocation.originX());
        assertEquals(reserved.originY(), restoredAllocation.originY());
        assertEquals(reserved.originZ(), restoredAllocation.originZ());
        assertEquals(reserved.currentX(), restoredAllocation.currentX());
        assertEquals(reserved.currentY(), restoredAllocation.currentY());
        assertEquals(reserved.currentZ(), restoredAllocation.currentZ());
        assertEquals(reserved.createdAtEpochMillis(), restoredAllocation.createdAtEpochMillis());
        assertEquals(reserved.updatedAtEpochMillis(), restoredAllocation.updatedAtEpochMillis());
        assertEquals(reserved.lastReachableAtEpochMillis(), restoredAllocation.lastReachableAtEpochMillis());
        assertEquals(reserved.homingSinceEpochMillis(), restoredAllocation.homingSinceEpochMillis());
        assertEquals(reserved.reserved(), restoredAllocation.reserved());
        assertEquals(reserved.reservationExpiresAtEpochMillis(), restoredAllocation.reservationExpiresAtEpochMillis());
    }

    @Test
    void versionOneDataIsUpgradedWithReconstructedTimestamps() {
        UUID id = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        long createdAt = 1_000L;
        long updatedAt = 61_000L;

        // Exactly what version 1 wrote: no lastReachableAt and no homingSince.
        Compound legacyEntry = Compound.builder()
                .putString("id", id.toString())
                .putString("owner", owner.toString())
                .putInt("amount", 7)
                .putString("dimension", OVERWORLD)
                .putLong("originX", Double.doubleToLongBits(1.0))
                .putLong("originY", Double.doubleToLongBits(2.0))
                .putLong("originZ", Double.doubleToLongBits(3.0))
                .putLong("currentX", Double.doubleToLongBits(4.0))
                .putLong("currentY", Double.doubleToLongBits(5.0))
                .putLong("currentZ", Double.doubleToLongBits(6.0))
                .putLong("createdAt", createdAt)
                .putLong("updatedAt", updatedAt)
                .putInt("reserved", 0)
                .putLong("reservationExpiresAt", 0L)
                .build();
        Compound legacySnapshot = Compound.builder()
                .putInt("version", 1)
                .putList("allocations", List.of(legacyEntry))
                .build();

        PrivateXpPersistenceCodec.DecodeResult result = PrivateXpPersistenceCodec.decode(legacySnapshot);

        assertEquals(1, result.service().count());
        PrivateXpAllocation restored = result.service().find(id).orElseThrow();
        assertEquals(7, restored.amount());
        assertEquals(4.0, restored.currentX());
        assertEquals(updatedAt, restored.lastReachableAtEpochMillis(),
                "the last write is the best evidence of when the owner was last reachable");
        assertEquals(createdAt, restored.homingSinceEpochMillis(),
                "an unknown homing start falls back to creation, which can only bound it sooner");
        assertTrue(result.hadCorrections(), "an upgraded schema should be written back promptly");

        // Re-encoding stores the reconstructed values, so the next load needs no upgrade at all.
        Compound reEncoded = PrivateXpPersistenceCodec.encode(result.service());
        assertEquals(PrivateXpPersistenceCodec.CURRENT_VERSION, reEncoded.getInt("version"));
        PrivateXpPersistenceCodec.DecodeResult reloaded = PrivateXpPersistenceCodec.decode(reEncoded);
        assertFalse(reloaded.hadCorrections());
        assertEquals(updatedAt, reloaded.service().find(id).orElseThrow().lastReachableAtEpochMillis());
    }

    @Test
    void malformedEntryIsSkippedWithoutLosingOtherAllocations() {
        PrivateXpService service = new PrivateXpService();
        UUID goodOwner = UUID.randomUUID();
        service.create(goodOwner, 5, OVERWORLD, 0, 0, 0, 0L);
        Compound goodSnapshot = PrivateXpPersistenceCodec.encode(service);

        // Inject a second, malformed entry (missing the required amount field) alongside the good one.
        Compound malformedEntry = Compound.builder()
                .putString("id", UUID.randomUUID().toString())
                .putString("owner", UUID.randomUUID().toString())
                .putString("dimension", OVERWORLD)
                .build();
        List<com.groupexp.persistence.PersistentValue> entries =
                new java.util.ArrayList<>(goodSnapshot.getList("allocations").items());
        entries.add(malformedEntry);
        Compound corruptedSnapshot = Compound.builder()
                .putInt("version", PrivateXpPersistenceCodec.CURRENT_VERSION)
                .putList("allocations", entries)
                .build();

        PrivateXpPersistenceCodec.DecodeResult result = PrivateXpPersistenceCodec.decode(corruptedSnapshot);
        assertTrue(result.hadCorrections());
        assertEquals(1, result.service().count());
        assertEquals(1, result.service().allocationsForOwner(goodOwner).size());
    }

    @Test
    void refusesToLoadANewerSchemaVersion() {
        Compound futureSnapshot = Compound.builder()
                .putInt("version", PrivateXpPersistenceCodec.CURRENT_VERSION + 1)
                .putList("allocations", List.of())
                .build();
        org.junit.jupiter.api.Assertions.assertThrows(PrivateXpPersistenceException.class,
                () -> PrivateXpPersistenceCodec.decode(futureSnapshot));
    }
}
