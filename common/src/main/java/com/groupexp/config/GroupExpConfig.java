package com.groupexp.config;

/**
 * Server-authoritative configuration for the Group Experience mod.
 * <p>
 * Instances are immutable and can only be constructed via {@link #of(int, double, double, long)} or
 * {@link #defaults()}, both of which validate every field. This guarantees that any {@link GroupExpConfig}
 * reachable by the rest of the mod is already known-good, so callers never need to re-validate values
 * pulled from this object.
 *
 * @param version                    schema version of the persisted configuration, used to support future
 *                                    migrations without breaking existing config files
 * @param sharingRadiusBlocks         radius, in blocks, within which experience and group membership benefits
 *                                    are shared between group members
 * @param xpMagnetSpeedMultiplier     multiplier applied to the speed at which experience orbs are drawn toward
 *                                    a player once grouped ("XP magnet")
 * @param reservationLifetimeSeconds  lifetime, in seconds, of an experience-share reservation before it expires
 */
public record GroupExpConfig(
        int version,
        double sharingRadiusBlocks,
        double xpMagnetSpeedMultiplier,
        long reservationLifetimeSeconds
) {

    /** Current schema version written by this build; bump when the on-disk layout changes incompatibly. */
    public static final int CURRENT_VERSION = 1;

    /** Named default: sharing radius of 128 blocks. */
    public static final double DEFAULT_SHARING_RADIUS_BLOCKS = 128.0;

    /** Named default: XP magnet speed multiplier of 2.0x. */
    public static final double DEFAULT_XP_MAGNET_SPEED_MULTIPLIER = 2.0;

    /** Named default: reservation lifetime of five minutes (300 seconds). */
    public static final long DEFAULT_RESERVATION_LIFETIME_SECONDS = 5L * 60L;

    /** Sharing radius must never be negative; zero disables sharing-by-distance entirely. */
    public static final double MIN_SHARING_RADIUS_BLOCKS = 0.0;

    /** Upper bound for sharing radius, chosen to comfortably exceed loaded chunk ranges. */
    public static final double MAX_SHARING_RADIUS_BLOCKS = 1024.0;

    /** Reservations must last at least one second. */
    public static final long MIN_RESERVATION_LIFETIME_SECONDS = 1L;

    /** Upper bound for reservation lifetime (one hour), well beyond any reasonable play session gap. */
    public static final long MAX_RESERVATION_LIFETIME_SECONDS = 60L * 60L;

    /**
     * Canonical constructor; validates every field so no invalid {@link GroupExpConfig} can ever exist.
     *
     * @throws ConfigValidationException if any field fails validation
     */
    public GroupExpConfig {
        if (!Double.isFinite(sharingRadiusBlocks)
                || sharingRadiusBlocks < MIN_SHARING_RADIUS_BLOCKS
                || sharingRadiusBlocks > MAX_SHARING_RADIUS_BLOCKS) {
            throw new ConfigValidationException(
                    "sharingRadiusBlocks must be a finite number between " + MIN_SHARING_RADIUS_BLOCKS
                            + " and " + MAX_SHARING_RADIUS_BLOCKS + " (inclusive), but was " + sharingRadiusBlocks);
        }
        if (!Double.isFinite(xpMagnetSpeedMultiplier) || xpMagnetSpeedMultiplier <= 0.0) {
            throw new ConfigValidationException(
                    "xpMagnetSpeedMultiplier must be a finite, positive number, but was " + xpMagnetSpeedMultiplier);
        }
        if (reservationLifetimeSeconds < MIN_RESERVATION_LIFETIME_SECONDS
                || reservationLifetimeSeconds > MAX_RESERVATION_LIFETIME_SECONDS) {
            throw new ConfigValidationException(
                    "reservationLifetimeSeconds must be between " + MIN_RESERVATION_LIFETIME_SECONDS
                            + " and " + MAX_RESERVATION_LIFETIME_SECONDS + " (inclusive), but was "
                            + reservationLifetimeSeconds);
        }
    }

    /**
     * Builds a validated configuration.
     *
     * @throws ConfigValidationException if any field fails validation
     */
    public static GroupExpConfig of(
            int version, double sharingRadiusBlocks, double xpMagnetSpeedMultiplier, long reservationLifetimeSeconds
    ) {
        return new GroupExpConfig(version, sharingRadiusBlocks, xpMagnetSpeedMultiplier, reservationLifetimeSeconds);
    }

    /**
     * The named default configuration described in the project design: a 128-block sharing radius, a 2.0x XP
     * magnet speed multiplier, and a five-minute reservation lifetime.
     */
    public static GroupExpConfig defaults() {
        return new GroupExpConfig(
                CURRENT_VERSION,
                DEFAULT_SHARING_RADIUS_BLOCKS,
                DEFAULT_XP_MAGNET_SPEED_MULTIPLIER,
                DEFAULT_RESERVATION_LIFETIME_SECONDS
        );
    }
}
