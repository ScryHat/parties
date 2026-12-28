package com.groupexp.persistence.privatexp;

import com.groupexp.config.GroupExpConfig;
import com.groupexp.persistence.PersistentValue.Compound;
import com.groupexp.xp.PlayerSnapshot;
import com.groupexp.xp.privatexp.PrivateXpAllocation;
import com.groupexp.xp.privatexp.PrivateXpService;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the timing half of persistence: an allocation's five-minute reservation must keep ageing
 * while the server itself is down, so a restart (or a run of them) can never hand an unavailable
 * owner an endless series of fresh windows.
 * <p>
 * Each test simulates a restart the way the loader adapter does -- export a snapshot, throw the
 * repository away, load a brand-new one from that snapshot -- and then ticks it with the owner
 * still absent, which is exactly the state a server comes back up in before anybody reconnects.
 */
class PrivateXpRestartTimingTest {

    private static final String OVERWORLD = "minecraft:overworld";
    private static final long LIFETIME_SECONDS = GroupExpConfig.DEFAULT_RESERVATION_LIFETIME_SECONDS;
    private static final long LIFETIME_MILLIS = LIFETIME_SECONDS * 1000L;

    private final GroupExpConfig config = GroupExpConfig.defaults();

    /** Simulates a full server restart: persist, discard, and reload into a fresh repository. */
    private static PrivateXpRepository restart(PrivateXpRepository repository) {
        Compound snapshot = repository.exportSnapshot();
        PrivateXpRepository restarted = new PrivateXpRepository();
        restarted.loadFrom(snapshot);
        return restarted;
    }

    @Test
    void downtimeLongerThanTheLifetimeExpiresAnAllocationOnTheFirstTickBack() {
        PrivateXpRepository repository = new PrivateXpRepository();
        UUID owner = UUID.randomUUID();
        PrivateXpAllocation allocation = repository.create(owner, 9, OVERWORLD, 0, 0, 0, 0L);

        // The owner was right there when the server went down, so it was still actively homing.
        PlayerSnapshot online = new PlayerSnapshot(owner, true, true, OVERWORLD, 100, 0, 0, 20f);
        repository.tick(Map.of(owner, online), config, 1_000L);
        assertFalse(repository.find(allocation.allocationId()).orElseThrow().reserved());

        // Server is down for twice the reservation lifetime, then comes back with nobody connected.
        long backUpAt = 1_000L + (LIFETIME_MILLIS * 2);
        PrivateXpRepository restarted = restart(repository);
        PrivateXpService.TickReport report = restarted.tick(Map.of(), config, backUpAt);

        assertEquals(1, report.expired().size(), "downtime must count against the five-minute reservation");
        assertTrue(report.autoCollected().isEmpty(), "an absent owner is never awarded anything");
        assertEquals(0, restarted.count());
    }

    @Test
    void repeatedRestartsCannotKeepResettingTheFiveMinuteWindow() {
        PrivateXpRepository repository = new PrivateXpRepository();
        UUID owner = UUID.randomUUID();
        long lastOnlineAt = 5_000L;
        repository.create(owner, 3, OVERWORLD, 0, 0, 0, 0L);
        PlayerSnapshot online = new PlayerSnapshot(owner, true, true, OVERWORLD, 10, 0, 0, 20f);
        repository.tick(Map.of(owner, online), config, lastOnlineAt);

        // Restart every minute for four minutes; the owner never comes back.
        long now = lastOnlineAt;
        long oneMinute = 60_000L;
        for (int restartNumber = 1; restartNumber <= 4; restartNumber++) {
            now += oneMinute;
            repository = restart(repository);
            PrivateXpService.TickReport report = repository.tick(Map.of(), config, now);
            assertTrue(report.expired().isEmpty(),
                    "still inside the window " + restartNumber + " restart(s) in, at t=" + now);
            PrivateXpAllocation reserved = repository.allAllocations().get(0);
            assertTrue(reserved.reserved());
            assertEquals(lastOnlineAt + LIFETIME_MILLIS, reserved.reservationExpiresAtEpochMillis(),
                    "the deadline must stay anchored to when the owner was last reachable");
        }

        // The sixth minute crosses the original five-minute deadline, no matter how many restarts
        // happened in between.
        now += oneMinute * 2;
        repository = restart(repository);
        PrivateXpService.TickReport report = repository.tick(Map.of(), config, now);
        assertEquals(1, report.expired().size());
        assertEquals(0, repository.count());
    }

    @Test
    void anOwnerWhoReconnectsAfterDowntimeKeepsTheirAllocation() {
        PrivateXpRepository repository = new PrivateXpRepository();
        UUID owner = UUID.randomUUID();
        repository.create(owner, 12, OVERWORLD, 0, 0, 0, 0L);
        PlayerSnapshot online = new PlayerSnapshot(owner, true, true, OVERWORLD, 20, 0, 0, 20f);
        repository.tick(Map.of(owner, online), config, 1_000L);

        // Long downtime, but this time the owner is already back when the first tick runs.
        long backUpAt = 1_000L + (LIFETIME_MILLIS * 3);
        PrivateXpRepository restarted = restart(repository);
        PrivateXpService.TickReport report = restarted.tick(Map.of(owner, online), config, backUpAt);

        assertTrue(report.expired().isEmpty(), "a reachable owner never loses their assigned XP to downtime");
        assertEquals(1, report.updated().size());
        assertEquals(1, restarted.count());
        assertEquals(12, restarted.allAllocations().get(0).amount(), "the exact amount is untouched by a restart");
    }

    @Test
    void anAlreadyReservedAllocationKeepsItsOriginalDeadlineAcrossARestart() {
        PrivateXpRepository repository = new PrivateXpRepository();
        UUID owner = UUID.randomUUID();
        repository.create(owner, 5, OVERWORLD, 0, 0, 0, 0L);
        repository.tick(Map.of(), config, 2_000L); // owner already gone: reserved at t=2s
        long deadline = repository.allAllocations().get(0).reservationExpiresAtEpochMillis();

        PrivateXpRepository restarted = restart(repository);
        restarted.tick(Map.of(), config, deadline - 1);

        assertEquals(1, restarted.count());
        assertEquals(deadline, restarted.allAllocations().get(0).reservationExpiresAtEpochMillis());

        assertEquals(1, restarted.tick(Map.of(), config, deadline).expired().size());
    }
}
