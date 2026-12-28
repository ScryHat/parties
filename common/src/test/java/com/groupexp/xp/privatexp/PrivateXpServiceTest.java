package com.groupexp.xp.privatexp;

import com.groupexp.config.GroupExpConfig;
import com.groupexp.xp.PlayerSnapshot;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Focused smoke tests for {@link PrivateXpService}: homing movement, exclusive ownership/proximity
 * collection, reservation pause/resume, and expiry/lifecycle cleanup.
 */
class PrivateXpServiceTest {

    private static final String OVERWORLD = "minecraft:overworld";
    private static final String NETHER = "minecraft:the_nether";

    private final GroupExpConfig config = GroupExpConfig.defaults();

    @Test
    void tickHomesAllocationTowardReachableOwner() {
        PrivateXpService service = new PrivateXpService();
        UUID owner = UUID.randomUUID();
        PrivateXpAllocation allocation = service.create(owner, 10, OVERWORLD, 0, 0, 0, 1000L);

        PlayerSnapshot ownerSnapshot = new PlayerSnapshot(owner, true, true, OVERWORLD, 100, 0, 0, 20f);
        PrivateXpService.TickReport report = service.tick(Map.of(owner, ownerSnapshot), config, 1050L);

        assertEquals(1, report.updated().size());
        assertTrue(report.expired().isEmpty());
        PrivateXpAllocation moved = report.updated().get(0);
        assertTrue(moved.currentX() > allocation.currentX(), "allocation should have moved toward the owner");
        assertFalse(moved.reserved());
    }

    @Test
    void homingNeverOvershootsOwnerAcrossManyTicks() {
        PrivateXpService service = new PrivateXpService();
        UUID owner = UUID.randomUUID();
        service.create(owner, 5, OVERWORLD, 0, 0, 0, 0L);
        PlayerSnapshot ownerSnapshot = new PlayerSnapshot(owner, true, true, OVERWORLD, 3, 0, 0, 20f);

        long now = 0L;
        for (int tick = 0; tick < 500; tick++) {
            now += 50L;
            service.tick(Map.of(owner, ownerSnapshot), config, now);
        }
        PrivateXpAllocation finalState = service.allAllocations().get(0);
        assertEquals(3.0, finalState.currentX(), 1e-9);
    }

    @Test
    void onlyOwnerCanCollectAndOnlyWithinProximity() {
        PrivateXpService service = new PrivateXpService();
        UUID owner = UUID.randomUUID();
        UUID intruder = UUID.randomUUID();
        PrivateXpAllocation allocation = service.create(owner, 7, OVERWORLD, 50, 64, 50, 0L);

        // Another player, even standing right on top of it, must never be able to collect it.
        PlayerSnapshot intruderSnapshot = new PlayerSnapshot(intruder, true, true, OVERWORLD, 50, 64, 50, 20f);
        PrivateXpCollectResult intruderAttempt =
                service.attemptCollect(allocation.allocationId(), intruder, intruderSnapshot, 0L);
        assertFalse(intruderAttempt.isSuccess());
        assertEquals(PrivateXpCollectOutcome.NOT_OWNER, intruderAttempt.outcome());

        // The owner standing far away must not be able to collect it either.
        PlayerSnapshot farOwnerSnapshot = new PlayerSnapshot(owner, true, true, OVERWORLD, 500, 64, 500, 20f);
        PrivateXpCollectResult tooFar =
                service.attemptCollect(allocation.allocationId(), owner, farOwnerSnapshot, 0L);
        assertFalse(tooFar.isSuccess());
        assertEquals(PrivateXpCollectOutcome.TOO_FAR, tooFar.outcome());

        // The owner standing right on top of it succeeds and it is now gone.
        PlayerSnapshot closeOwnerSnapshot = new PlayerSnapshot(owner, true, true, OVERWORLD, 50, 64, 50, 20f);
        PrivateXpCollectResult success =
                service.attemptCollect(allocation.allocationId(), owner, closeOwnerSnapshot, 0L);
        assertTrue(success.isSuccess());
        assertEquals(7, success.allocation().amount());
        assertTrue(service.find(allocation.allocationId()).isEmpty());
    }

    @Test
    void collectionFailsWhenOwnerUnreachable() {
        PrivateXpService service = new PrivateXpService();
        UUID owner = UUID.randomUUID();
        PrivateXpAllocation allocation = service.create(owner, 3, OVERWORLD, 0, 0, 0, 0L);

        // Dead: reports alive=false.
        PlayerSnapshot dead = new PlayerSnapshot(owner, true, false, OVERWORLD, 0, 0, 0, 0f);
        assertEquals(PrivateXpCollectOutcome.OWNER_UNREACHABLE,
                service.attemptCollect(allocation.allocationId(), owner, dead, 0L).outcome());

        // Wrong dimension.
        PlayerSnapshot wrongDim = new PlayerSnapshot(owner, true, true, NETHER, 0, 0, 0, 20f);
        assertEquals(PrivateXpCollectOutcome.OWNER_UNREACHABLE,
                service.attemptCollect(allocation.allocationId(), owner, wrongDim, 0L).outcome());
    }

    @Test
    void reservesWhenOwnerOfflineDeadOrInAnotherDimensionAndResumesWhenReachableAgain() {
        PrivateXpService service = new PrivateXpService();
        UUID owner = UUID.randomUUID();
        PrivateXpAllocation allocation = service.create(owner, 4, OVERWORLD, 0, 0, 0, 0L);

        // Owner offline: no snapshot at all.
        PrivateXpService.TickReport offlineTick = service.tick(Map.of(), config, 100L);
        assertEquals(1, offlineTick.updated().size());
        assertTrue(offlineTick.updated().get(0).reserved());
        assertTrue(offlineTick.expired().isEmpty());

        // Still offline the next tick: already reserved, so nothing new is reported (idempotent).
        PrivateXpService.TickReport stillOfflineTick = service.tick(Map.of(), config, 200L);
        assertTrue(stillOfflineTick.updated().isEmpty());
        assertTrue(stillOfflineTick.expired().isEmpty());

        // Owner comes back online, alive, same dimension: resumes and homes again.
        PlayerSnapshot backOnline = new PlayerSnapshot(owner, true, true, OVERWORLD, 100, 0, 0, 20f);
        PrivateXpService.TickReport resumedTick = service.tick(Map.of(owner, backOnline), config, 300L);
        assertEquals(1, resumedTick.updated().size());
        assertFalse(resumedTick.updated().get(0).reserved(), "should have resumed homing");
        assertTrue(resumedTick.updated().get(0).currentX() > allocation.currentX());
    }

    @Test
    void reservedAllocationDoesNotMoveWhileParked() {
        PrivateXpService service = new PrivateXpService();
        UUID owner = UUID.randomUUID();
        service.create(owner, 4, OVERWORLD, 10, 20, 30, 0L);

        service.tick(Map.of(), config, 100L); // becomes reserved, parked at (10, 20, 30)
        PrivateXpAllocation parked = service.allAllocations().get(0);
        assertEquals(10.0, parked.currentX());
        assertEquals(20.0, parked.currentY());
        assertEquals(30.0, parked.currentZ());
    }

    @Test
    void expiresAndIsDiscardedAfterReservationLifetimeElapses() {
        PrivateXpService service = new PrivateXpService();
        UUID owner = UUID.randomUUID();
        GroupExpConfig shortLifetimeConfig = GroupExpConfig.of(1, 128.0, 2.0, 5L); // 5 second lifetime
        service.create(owner, 6, OVERWORLD, 0, 0, 0, 0L);

        // Owner offline the whole time: becomes reserved at t=0.
        PrivateXpService.TickReport reserveTick = service.tick(Map.of(), shortLifetimeConfig, 0L);
        assertTrue(reserveTick.updated().get(0).reserved());

        // Still within the 5-second window: not expired yet.
        PrivateXpService.TickReport withinWindow = service.tick(Map.of(), shortLifetimeConfig, 4_999L);
        assertTrue(withinWindow.expired().isEmpty());
        assertTrue(service.find(reserveTick.updated().get(0).allocationId()).isPresent());

        // Past the 5-second window: discarded.
        PrivateXpService.TickReport pastWindow = service.tick(Map.of(), shortLifetimeConfig, 5_000L);
        assertFalse(pastWindow.expired().isEmpty());
        assertTrue(service.find(reserveTick.updated().get(0).allocationId()).isEmpty());
        assertEquals(0, service.count());
    }

    @Test
    void invalidateAndRemoveAllForOwnerCleanUpOutstandingAllocations() {
        PrivateXpService service = new PrivateXpService();
        UUID owner = UUID.randomUUID();
        UUID otherOwner = UUID.randomUUID();
        PrivateXpAllocation a1 = service.create(owner, 1, OVERWORLD, 0, 0, 0, 0L);
        service.create(owner, 2, OVERWORLD, 1, 1, 1, 0L);
        service.create(otherOwner, 3, OVERWORLD, 2, 2, 2, 0L);

        assertTrue(service.invalidate(a1.allocationId()).isPresent());
        assertTrue(service.find(a1.allocationId()).isEmpty());

        assertEquals(1, service.removeAllForOwner(owner).size());
        assertEquals(1, service.count(), "only the other owner's allocation should remain");
        assertTrue(service.allocationsForOwner(otherOwner).size() == 1);
    }

    @Test
    void ownerIndexTracksExactlyWhatEachOwnerOwns() {
        PrivateXpService service = new PrivateXpService();
        UUID owner = UUID.randomUUID();
        UUID otherOwner = UUID.randomUUID();
        PrivateXpAllocation first = service.create(owner, 1, OVERWORLD, 0, 0, 0, 0L);
        service.create(owner, 2, OVERWORLD, 1, 1, 1, 0L);
        PrivateXpAllocation othersOnly = service.create(otherOwner, 3, OVERWORLD, 2, 2, 2, 0L);

        assertEquals(Set.of(owner, otherOwner), Set.copyOf(service.ownerIds()));
        assertEquals(2, service.countForOwner(owner));
        assertEquals(1, service.countForOwner(otherOwner));
        assertEquals(List.of(othersOnly), service.allocationsForOwner(otherOwner));

        // Every removal path must keep the index consistent, including emptying an owner out.
        service.invalidate(first.allocationId());
        assertEquals(1, service.countForOwner(owner));

        PlayerSnapshot atAllocation = new PlayerSnapshot(otherOwner, true, true, OVERWORLD, 2, 2, 2, 20f);
        assertTrue(service.attemptCollect(othersOnly.allocationId(), otherOwner, atAllocation, 0L).isSuccess());
        assertEquals(0, service.countForOwner(otherOwner));
        assertEquals(Set.of(owner), Set.copyOf(service.ownerIds()));
        assertTrue(service.allocationsForOwner(otherOwner).isEmpty());

        service.removeAllForOwner(owner);
        assertTrue(service.ownerIds().isEmpty(), "owners with nothing outstanding must leave the index");
    }

    @Test
    void autoCollectsForAReachableOwnerOnceItHasHomedForTooLong() {
        PrivateXpService service = new PrivateXpService();
        UUID owner = UUID.randomUUID();
        // A crawling magnet speed and a very distant owner: homing itself can never finish here, so
        // only the bounded-lifetime backstop can end this allocation.
        GroupExpConfig slowMagnet = GroupExpConfig.of(1, 128.0, 0.01, 300L);
        PrivateXpAllocation allocation = service.create(owner, 11, OVERWORLD, 0, 0, 0, 0L);
        PlayerSnapshot farButReachable = new PlayerSnapshot(owner, true, true, OVERWORLD, 100_000, 0, 0, 20f);

        long now = 0L;
        PrivateXpService.TickReport lastReport = null;
        // Real server cadence: one tick every 50ms, for exactly the bounded homing window.
        while (now < PrivateXpService.MAX_ACTIVE_HOMING_MILLIS) {
            now += 50L;
            lastReport = service.tick(Map.of(owner, farButReachable), slowMagnet, now);
            if (now < PrivateXpService.MAX_ACTIVE_HOMING_MILLIS) {
                assertTrue(lastReport.autoCollected().isEmpty(),
                        "must keep homing until the bound is actually reached, but stopped at t=" + now);
            }
        }

        assertEquals(1, lastReport.autoCollected().size());
        assertTrue(lastReport.expired().isEmpty(), "a reachable owner's allocation is awarded, never discarded");
        PrivateXpAllocation collected = lastReport.autoCollected().get(0);
        assertEquals(allocation.allocationId(), collected.allocationId());
        assertEquals(owner, collected.ownerId());
        assertEquals(11, collected.amount(), "the exact recorded amount must still be awarded");
        assertEquals(0, service.count());
    }

    @Test
    void timeWhileNothingWasTickingDoesNotConsumeTheHomingBudget() {
        PrivateXpService service = new PrivateXpService();
        UUID owner = UUID.randomUUID();
        service.create(owner, 6, OVERWORLD, 0, 0, 0, 0L);
        PlayerSnapshot reachable = new PlayerSnapshot(owner, true, true, OVERWORLD, 100_000, 0, 0, 20f);

        // A gap far longer than the homing bound, e.g. a server that was switched off overnight.
        long backAt = PrivateXpService.MAX_ACTIVE_HOMING_MILLIS * 10;
        PrivateXpService.TickReport report = service.tick(Map.of(owner, reachable), config, backAt);

        assertTrue(report.autoCollected().isEmpty(), "downtime is not flight time");
        assertEquals(1, report.updated().size());
        assertEquals(backAt, report.updated().get(0).homingSinceEpochMillis());
    }

    @Test
    void resumingFromAReservationRestartsTheBoundedHomingWindow() {
        PrivateXpService service = new PrivateXpService();
        UUID owner = UUID.randomUUID();
        service.create(owner, 4, OVERWORLD, 0, 0, 0, 0L);
        PlayerSnapshot reachable = new PlayerSnapshot(owner, true, true, OVERWORLD, 5_000, 0, 0, 20f);

        long reservedAt = 30_000L;
        service.tick(Map.of(), config, reservedAt); // owner offline: parked
        long resumedAt = 100_000L; // already past MAX_ACTIVE_HOMING_MILLIS since creation

        PrivateXpService.TickReport resumed = service.tick(Map.of(owner, reachable), config, resumedAt);
        assertEquals(1, resumed.updated().size(), "coming back must resume homing, not instantly auto-collect");
        assertTrue(resumed.autoCollected().isEmpty());
        assertEquals(resumedAt, resumed.updated().get(0).homingSinceEpochMillis());
    }

    @Test
    void anExplicitReservationIsNeverCutShortByTheAbsoluteLifetimeBound() {
        PrivateXpService service = new PrivateXpService();
        UUID owner = UUID.randomUUID();
        long now = 10_000_000L;
        long createdAt = now - (PrivateXpService.MAX_TOTAL_LIFETIME_MILLIS * 2);
        // A long-lived allocation that is currently reserved with time still left on its five-minute
        // window: the absolute lifetime bound only ever applies while the owner is reachable.
        service.restore(new PrivateXpAllocation(
                UUID.randomUUID(), owner, 8, OVERWORLD,
                0, 0, 0, 0, 0, 0,
                createdAt, now - 1_000L,
                now - 1_000L, createdAt,
                true, now + 60_000L));

        PrivateXpService.TickReport report = service.tick(Map.of(), config, now);

        assertTrue(report.isEmpty(), "a reservation that has not expired must be left completely alone");
        assertEquals(1, service.count());
    }
}
