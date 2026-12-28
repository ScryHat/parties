package com.groupexp.xp.privatexp;

/**
 * Deterministic, stateless homing math for {@link PrivateXpAllocation}: given a current position
 * and an owner's live position, computes the next position one tick of "flying toward the owner"
 * would produce.
 * <p>
 * This is deliberately collision-independent: it never consults world geometry or entity
 * collision, so a caller applying it (an entity's per-tick position update, in the later
 * loader-integrations todo) must make sure the entity itself does not block on other entities or
 * terrain, matching the requirement that private XP homing is never impeded the way vanilla orb
 * clustering/pushing can be. Like {@code com.groupexp.xp.XpAllocationCalculator}, every method here
 * is a pure function with no I/O and no Minecraft/loader dependency, keeping it trivial to unit
 * test and safe to reuse unchanged from every loader.
 */
public final class PrivateXpMotion {

    /**
     * Homing speed floor, in blocks per tick, before {@code xpMagnetSpeedMultiplier} is applied.
     * Only ever reached when the allocation is already essentially on top of its owner; chosen to
     * be comparable to vanilla's own XP orb magnet speed so a 1.0x multiplier feels familiar at
     * pickup range.
     */
    public static final double BASE_SPEED_BLOCKS_PER_TICK = 0.15;

    /**
     * Extra blocks-per-tick of homing speed gained per block of remaining distance, before
     * {@code xpMagnetSpeedMultiplier} is applied.
     * <p>
     * This is what makes homing catch up with a moving owner instead of trailing them forever: a
     * fixed speed only ever converges on an owner slower than that speed, whereas a
     * distance-responsive speed settles at the (small) distance where the gained speed matches the
     * owner's own. At the default 2.0x multiplier a sprinting player (~0.28 blocks/tick) is caught
     * outright, and even sustained elytra-speed flight leaves only a few blocks of lag that closes
     * the moment they slow down.
     */
    public static final double SPEED_GAIN_PER_BLOCK = 0.1;

    /**
     * Upper bound on the distance-responsive speed, in blocks per tick, before
     * {@code xpMagnetSpeedMultiplier} is applied. Keeps a distant allocation (up to the 128-block
     * sharing radius away) from crossing an unbounded amount of world in a single tick, which would
     * both look like a teleport and defeat client-side interpolation between position updates.
     */
    public static final double MAX_SPEED_BLOCKS_PER_TICK = 1.5;

    /**
     * Absolute ceiling on a single tick's movement, in blocks, regardless of how large a
     * {@code xpMagnetSpeedMultiplier} a server configures (the config only requires it to be finite
     * and positive). Guarantees every step stays interpolatable client-side and bounded
     * server-side.
     */
    public static final double ABSOLUTE_MAX_SPEED_BLOCKS_PER_TICK = 4.0;

    private PrivateXpMotion() {
    }

    /**
     * Computes the homing speed, in blocks per tick, for an allocation currently {@code distance}
     * blocks from its owner.
     * <p>
     * The result grows linearly with distance from {@link #BASE_SPEED_BLOCKS_PER_TICK}, is bounded
     * by {@link #MAX_SPEED_BLOCKS_PER_TICK} (both scaled by {@code speedMultiplier}), and is
     * finally clamped to {@link #ABSOLUTE_MAX_SPEED_BLOCKS_PER_TICK}. Pure and deterministic: the
     * same inputs always produce exactly the same speed.
     *
     * @param distance        remaining distance to the owner, in blocks; must be finite and
     *                        non-negative
     * @param speedMultiplier the configured XP magnet speed multiplier (see
     *                        {@code com.groupexp.config.GroupExpConfig#xpMagnetSpeedMultiplier()});
     *                        must be finite and positive
     */
    public static double speedFor(double distance, double speedMultiplier) {
        if (!Double.isFinite(distance) || distance < 0.0) {
            throw new IllegalArgumentException("distance must be finite and non-negative, but was " + distance);
        }
        requireValidMultiplier(speedMultiplier);

        double unbounded = speedMultiplier * (BASE_SPEED_BLOCKS_PER_TICK + SPEED_GAIN_PER_BLOCK * distance);
        double bounded = Math.min(unbounded, speedMultiplier * MAX_SPEED_BLOCKS_PER_TICK);
        return Math.min(bounded, ABSOLUTE_MAX_SPEED_BLOCKS_PER_TICK);
    }

    /**
     * Computes the position one tick closer to {@code (targetX, targetY, targetZ)}, moving in a
     * straight line at {@link #speedFor(double, double)} blocks per tick.
     * <p>
     * Never overshoots: if the remaining distance is less than or equal to this tick's speed, the
     * target position itself is returned exactly, rather than oscillating past it and back on
     * successive ticks.
     *
     * @param speedMultiplier the configured XP magnet speed multiplier (see
     *                        {@code com.groupexp.config.GroupExpConfig#xpMagnetSpeedMultiplier()});
     *                        must be finite and positive
     * @return the new position after one tick of homing
     */
    public static Position stepToward(
            double x, double y, double z,
            double targetX, double targetY, double targetZ,
            double speedMultiplier
    ) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw new IllegalArgumentException("current position must be finite, but was (" + x + ", " + y + ", " + z + ")");
        }
        if (!Double.isFinite(targetX) || !Double.isFinite(targetY) || !Double.isFinite(targetZ)) {
            throw new IllegalArgumentException(
                    "target position must be finite, but was (" + targetX + ", " + targetY + ", " + targetZ + ")");
        }
        requireValidMultiplier(speedMultiplier);

        double dx = targetX - x;
        double dy = targetY - y;
        double dz = targetZ - z;
        // Nested hypot avoids intermediate overflow/underflow for the extreme coordinate
        // magnitudes a Minecraft world can contain; see XpAllocationCalculator#withinRadius.
        double distance = Math.hypot(Math.hypot(dx, dy), dz);
        double speedThisTick = speedFor(distance, speedMultiplier);

        if (distance <= speedThisTick || distance == 0.0) {
            return new Position(targetX, targetY, targetZ);
        }
        double t = speedThisTick / distance;
        return new Position(x + dx * t, y + dy * t, z + dz * t);
    }

    private static void requireValidMultiplier(double speedMultiplier) {
        if (!Double.isFinite(speedMultiplier) || speedMultiplier <= 0.0) {
            throw new IllegalArgumentException("speedMultiplier must be finite and positive, but was " + speedMultiplier);
        }
    }

    /**
     * An immutable world-space point, returned by {@link #stepToward}.
     */
    public record Position(double x, double y, double z) {

        public Position {
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                throw new IllegalArgumentException("position must be finite, but was (" + x + ", " + y + ", " + z + ")");
            }
        }
    }
}
