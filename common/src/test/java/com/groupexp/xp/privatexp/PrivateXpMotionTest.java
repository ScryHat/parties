package com.groupexp.xp.privatexp;

import com.groupexp.config.GroupExpConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PrivateXpMotionTest {

    @Test
    void stepsTowardTargetWithoutOvershooting() {
        PrivateXpMotion.Position first = PrivateXpMotion.stepToward(0, 0, 0, 10, 0, 0, 1.0);
        double firstDistance = 10 - first.x();
        assertTrue(firstDistance > 0 && firstDistance < 10, "should move closer without reaching immediately");

        // Repeatedly stepping must monotonically decrease distance and never overshoot the target.
        PrivateXpMotion.Position current = first;
        double previousDistance = firstDistance;
        for (int i = 0; i < 200; i++) {
            current = PrivateXpMotion.stepToward(current.x(), current.y(), current.z(), 10, 0, 0, 1.0);
            double distance = 10 - current.x();
            assertTrue(distance >= 0, "must never overshoot the target");
            assertTrue(distance <= previousDistance, "distance must never increase");
            previousDistance = distance;
        }
        assertEquals(10.0, current.x(), 1e-9, "should eventually reach the target exactly");
    }

    @Test
    void higherSpeedMultiplierClosesDistanceFaster() {
        PrivateXpMotion.Position slow = PrivateXpMotion.stepToward(0, 0, 0, 100, 0, 0, 1.0);
        PrivateXpMotion.Position fast = PrivateXpMotion.stepToward(0, 0, 0, 100, 0, 0, 4.0);
        assertTrue(fast.x() > slow.x(), "a larger magnet multiplier should move further in one tick");
    }

    @Test
    void speedGrowsWithDistanceAndStaysBounded() {
        double multiplier = GroupExpConfig.DEFAULT_XP_MAGNET_SPEED_MULTIPLIER;

        assertEquals(multiplier * PrivateXpMotion.BASE_SPEED_BLOCKS_PER_TICK,
                PrivateXpMotion.speedFor(0.0, multiplier), 1e-9,
                "an allocation on top of its owner moves at the base speed");

        double previous = PrivateXpMotion.speedFor(0.0, multiplier);
        for (double distance = 1.0; distance <= 20.0; distance += 1.0) {
            double speed = PrivateXpMotion.speedFor(distance, multiplier);
            assertTrue(speed >= previous, "speed must never decrease as distance grows");
            previous = speed;
        }

        // Bounded no matter how far away, and bounded again regardless of a huge configured
        // multiplier, so a single tick can never teleport an allocation across the world.
        assertEquals(multiplier * PrivateXpMotion.MAX_SPEED_BLOCKS_PER_TICK,
                PrivateXpMotion.speedFor(10_000.0, multiplier), 1e-9);
        assertEquals(PrivateXpMotion.ABSOLUTE_MAX_SPEED_BLOCKS_PER_TICK,
                PrivateXpMotion.speedFor(10_000.0, 1_000.0), 1e-9);
        assertTrue(PrivateXpMotion.speedFor(128.0, 0.01) > 0.0, "even a tiny multiplier still makes progress");
    }

    @Test
    void catchesUpWithAnOwnerRunningAwayAtFullSprintSpeed() {
        // Vanilla sprint speed is ~0.28 blocks/tick; a fixed-speed magnet at the default 2.0x
        // multiplier used to trail such an owner forever instead of ever reaching them.
        double ownerSpeedPerTick = 0.28;
        double ownerX = 0.0;
        double allocationX = 0.0;

        double closestApproach = Double.MAX_VALUE;
        for (int tick = 0; tick < 200; tick++) {
            ownerX += ownerSpeedPerTick;
            allocationX = PrivateXpMotion.stepToward(
                    allocationX, 0, 0, ownerX, 0, 0,
                    GroupExpConfig.DEFAULT_XP_MAGNET_SPEED_MULTIPLIER).x();
            closestApproach = Math.min(closestApproach, ownerX - allocationX);
        }

        assertTrue(closestApproach <= PrivateXpService.DEFAULT_PICKUP_RADIUS_BLOCKS,
                "homing must close to within pickup range of a sprinting owner, but only got within "
                        + closestApproach + " blocks");
    }

    @Test
    void trailingDistanceStaysBoundedEvenForAnOwnerFasterThanTheMagnet() {
        // Sustained elytra-class speed: the allocation cannot quite touch them while they fly, but
        // the gap must settle at a small, finite distance rather than growing without limit.
        double ownerSpeedPerTick = 1.2;
        double ownerX = 0.0;
        double allocationX = 0.0;

        for (int tick = 0; tick < 400; tick++) {
            ownerX += ownerSpeedPerTick;
            allocationX = PrivateXpMotion.stepToward(
                    allocationX, 0, 0, ownerX, 0, 0,
                    GroupExpConfig.DEFAULT_XP_MAGNET_SPEED_MULTIPLIER).x();
        }
        double gap = ownerX - allocationX;
        assertTrue(gap <= 8.0, "the trailing gap must stay bounded, but was " + gap + " blocks");

        // ...and the moment the owner stops, it arrives.
        for (int tick = 0; tick < 200; tick++) {
            allocationX = PrivateXpMotion.stepToward(
                    allocationX, 0, 0, ownerX, 0, 0,
                    GroupExpConfig.DEFAULT_XP_MAGNET_SPEED_MULTIPLIER).x();
        }
        assertEquals(ownerX, allocationX, 1e-9);
    }

    @Test
    void singleStepNeverExceedsTheAbsoluteSpeedCap() {
        PrivateXpMotion.Position next = PrivateXpMotion.stepToward(0, 0, 0, 5_000, 0, 0, 500.0);
        assertTrue(next.x() <= PrivateXpMotion.ABSOLUTE_MAX_SPEED_BLOCKS_PER_TICK + 1e-9,
                "one tick must never move further than the absolute cap, but moved " + next.x());
    }

    @Test
    void snapsExactlyToTargetWhenAlreadyClose() {
        PrivateXpMotion.Position result = PrivateXpMotion.stepToward(9.999, 0, 0, 10, 0, 0, 1.0);
        assertEquals(10.0, result.x());
        assertEquals(0.0, result.y());
        assertEquals(0.0, result.z());
    }

    @Test
    void staysPutWhenAlreadyAtTarget() {
        PrivateXpMotion.Position result = PrivateXpMotion.stepToward(5, 5, 5, 5, 5, 5, 2.0);
        assertEquals(5.0, result.x());
        assertEquals(5.0, result.y());
        assertEquals(5.0, result.z());
    }

    @Test
    void rejectsNonPositiveSpeedMultiplier() {
        assertThrows(IllegalArgumentException.class, () -> PrivateXpMotion.stepToward(0, 0, 0, 1, 1, 1, 0.0));
        assertThrows(IllegalArgumentException.class, () -> PrivateXpMotion.stepToward(0, 0, 0, 1, 1, 1, -1.0));
    }
}
