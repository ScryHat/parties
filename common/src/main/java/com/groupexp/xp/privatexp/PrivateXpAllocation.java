package com.groupexp.xp.privatexp;

import java.util.Objects;
import java.util.UUID;

/**
 * A single unit of server-authoritative, owner-exclusive experience: XP that has already been
 * decided (typically by {@code com.groupexp.xp.XpSplitService}) to belong to exactly one player,
 * represented as a homing token that flies to them instead of a vanilla, publicly visible orb.
 * <p>
 * Instances are immutable value objects; every state transition (moving, entering/leaving a
 * reservation) is expressed as a method that returns a new instance, mirroring the rest of the
 * {@code com.groupexp.xp} package. {@link PrivateXpService} is the sole mutable owner of the
 * authoritative {@code Map<UUID, PrivateXpAllocation>} that tracks these across time; nothing in
 * this class itself is stateful.
 *
 * @param allocationId                  a unique, stable identifier for this allocation, used as
 *                                      the correlation key for every targeted network payload and
 *                                      persisted entry concerning it
 * @param ownerId                       the sole player permitted to see or collect this allocation
 * @param amount                        the XP amount this allocation carries; always strictly
 *                                      positive, matching {@code com.groupexp.xp.XpAllocation}
 * @param dimensionId                   the stable dimension identifier this allocation lives in;
 *                                      an owner in a different dimension can never see, home
 *                                      toward, or collect it (see {@link #reservedNow})
 * @param originX                       world X coordinate where this allocation was created
 * @param originY                       world Y coordinate where this allocation was created
 * @param originZ                       world Z coordinate where this allocation was created
 * @param currentX                      current world X coordinate, updated every tick it homes
 * @param currentY                      current world Y coordinate, updated every tick it homes
 * @param currentZ                      current world Z coordinate, updated every tick it homes
 * @param createdAtEpochMillis          epoch millis at which this allocation was first created
 * @param updatedAtEpochMillis          epoch millis at which this allocation's position or
 *                                      reservation state last changed
 * @param lastReachableAtEpochMillis    epoch millis at which this allocation's owner was last
 *                                      confirmed reachable (online, alive, same dimension). This is
 *                                      the anchor every reservation deadline is measured from, so
 *                                      time the owner spent unavailable while the <em>server</em>
 *                                      was down still counts against the reservation lifetime and
 *                                      repeated restarts cannot keep resetting it (see
 *                                      {@link #reservedNow})
 * @param homingSinceEpochMillis        epoch millis at which the current uninterrupted homing
 *                                      period began (creation, or the moment a reservation
 *                                      resumed). Bounds how long an allocation whose owner stays
 *                                      reachable may keep flying before
 *                                      {@link PrivateXpService} safely auto-collects it instead of
 *                                      letting it live forever
 * @param reserved                      {@code true} if the owner is currently unreachable (offline,
 *                                      dead, or in another dimension), in which case homing is
 *                                      paused in place until the owner becomes reachable again or
 *                                      {@link #reservationExpiresAtEpochMillis} passes
 * @param reservationExpiresAtEpochMillis the epoch millis at which this allocation must be
 *                                      discarded if it is still {@link #reserved} then; meaningless
 *                                      (and always {@code 0}) while not reserved
 */
public record PrivateXpAllocation(
        UUID allocationId,
        UUID ownerId,
        int amount,
        String dimensionId,
        double originX,
        double originY,
        double originZ,
        double currentX,
        double currentY,
        double currentZ,
        long createdAtEpochMillis,
        long updatedAtEpochMillis,
        long lastReachableAtEpochMillis,
        long homingSinceEpochMillis,
        boolean reserved,
        long reservationExpiresAtEpochMillis
) {

    public PrivateXpAllocation {
        Objects.requireNonNull(allocationId, "allocationId");
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(dimensionId, "dimensionId");
        if (dimensionId.isBlank()) {
            throw new IllegalArgumentException("dimensionId must not be blank");
        }
        if (amount <= 0) {
            throw new IllegalArgumentException("amount must be positive, but was " + amount);
        }
        if (!Double.isFinite(originX) || !Double.isFinite(originY) || !Double.isFinite(originZ)) {
            throw new IllegalArgumentException("origin coordinates must be finite, but were ("
                    + originX + ", " + originY + ", " + originZ + ")");
        }
        if (!Double.isFinite(currentX) || !Double.isFinite(currentY) || !Double.isFinite(currentZ)) {
            throw new IllegalArgumentException("current coordinates must be finite, but were ("
                    + currentX + ", " + currentY + ", " + currentZ + ")");
        }
        if (reservationExpiresAtEpochMillis < 0) {
            throw new IllegalArgumentException(
                    "reservationExpiresAtEpochMillis must not be negative, but was " + reservationExpiresAtEpochMillis);
        }
        if (lastReachableAtEpochMillis < 0) {
            throw new IllegalArgumentException(
                    "lastReachableAtEpochMillis must not be negative, but was " + lastReachableAtEpochMillis);
        }
        if (homingSinceEpochMillis < 0) {
            throw new IllegalArgumentException(
                    "homingSinceEpochMillis must not be negative, but was " + homingSinceEpochMillis);
        }
    }

    /**
     * Creates a brand-new, unreserved allocation at rest at its own origin point. An allocation is
     * only ever created for an owner who is reachable right now, so {@code nowEpochMillis} anchors
     * both its reachability and its homing period.
     */
    public static PrivateXpAllocation create(
            UUID allocationId, UUID ownerId, int amount, String dimensionId,
            double x, double y, double z, long nowEpochMillis
    ) {
        return new PrivateXpAllocation(
                allocationId, ownerId, amount, dimensionId,
                x, y, z,
                x, y, z,
                nowEpochMillis, nowEpochMillis,
                nowEpochMillis, nowEpochMillis,
                false, 0L);
    }

    /**
     * @return a copy that has homed one step to a new current position, recording that its owner
     * was confirmed reachable at {@code nowEpochMillis}. The homing period start and every other
     * field, including {@link #reserved}, are unchanged.
     */
    public PrivateXpAllocation homedTo(double x, double y, double z, long nowEpochMillis) {
        return new PrivateXpAllocation(
                allocationId, ownerId, amount, dimensionId,
                originX, originY, originZ,
                x, y, z,
                createdAtEpochMillis, nowEpochMillis,
                nowEpochMillis, homingSinceEpochMillis,
                reserved, reservationExpiresAtEpochMillis);
    }

    /**
     * Enters (or remains in) the reserved/paused state, in which homing stops in place because the
     * owner is currently unreachable.
     * <p>
     * Idempotent by design: if already reserved, this returns {@code this} unchanged rather than
     * pushing the expiry further out, so an owner who stays unreachable is guaranteed to expire
     * {@code lifetimeSeconds} after they <em>first</em> became unreachable, not after every
     * subsequent tick that merely confirms they still are.
     * <p>
     * The deadline is measured from {@link #lastReachableAtEpochMillis} rather than from
     * {@code nowEpochMillis}, so an allocation restored from disk resumes the countdown its owner
     * had already accrued: a server that was down for longer than {@code lifetimeSeconds} expires
     * it on the first tick after restart instead of granting a fresh full window, and restarting
     * repeatedly can never reset the rule. A {@link #lastReachableAtEpochMillis} in the future
     * (e.g. after the host clock moved backwards) is clamped to {@code nowEpochMillis} so it can
     * never extend the window either.
     *
     * @param lifetimeSeconds the configured reservation lifetime (see
     *                        {@code com.groupexp.config.GroupExpConfig#reservationLifetimeSeconds()})
     */
    public PrivateXpAllocation reservedNow(long nowEpochMillis, long lifetimeSeconds) {
        if (reserved) {
            return this;
        }
        long anchor = Math.max(0L, Math.min(lastReachableAtEpochMillis, nowEpochMillis));
        return new PrivateXpAllocation(
                allocationId, ownerId, amount, dimensionId,
                originX, originY, originZ,
                currentX, currentY, currentZ,
                createdAtEpochMillis, nowEpochMillis,
                lastReachableAtEpochMillis, homingSinceEpochMillis,
                true, anchor + (lifetimeSeconds * 1000L));
    }

    /**
     * Leaves the reserved/paused state because the owner has become reachable again, resetting the
     * reservation expiry so homing can resume for a fresh, full lifetime the next time it is needed
     * and restarting the bounded homing period. A no-op (returns {@code this}) if not currently
     * reserved.
     */
    public PrivateXpAllocation resumed(long nowEpochMillis) {
        if (!reserved) {
            return this;
        }
        return new PrivateXpAllocation(
                allocationId, ownerId, amount, dimensionId,
                originX, originY, originZ,
                currentX, currentY, currentZ,
                createdAtEpochMillis, nowEpochMillis,
                nowEpochMillis, nowEpochMillis,
                false, 0L);
    }

    /**
     * @return a copy whose bounded homing period restarts at {@code nowEpochMillis}, for an
     * allocation that was not actually being ticked in the meantime (a server restart or a long
     * pause between ticks). Position, reservation state, and every other timestamp are unchanged, so
     * this only ever affects how much of its homing budget it has left -- wall-clock time nothing
     * was flying must not count against it.
     */
    public PrivateXpAllocation homingRestartedAt(long nowEpochMillis) {
        return new PrivateXpAllocation(
                allocationId, ownerId, amount, dimensionId,
                originX, originY, originZ,
                currentX, currentY, currentZ,
                createdAtEpochMillis, updatedAtEpochMillis,
                lastReachableAtEpochMillis, nowEpochMillis,
                reserved, reservationExpiresAtEpochMillis);
    }

    /**
     * @return {@code true} if this allocation is currently reserved and its reservation lifetime
     * has passed, meaning it must be discarded rather than continuing to wait for the owner
     */
    public boolean isExpired(long nowEpochMillis) {
        return reserved && nowEpochMillis >= reservationExpiresAtEpochMillis;
    }

    /**
     * @return how long, in millis, this allocation has been homing uninterrupted, never negative
     * (a clock that moved backwards reads as {@code 0} rather than as a negative duration)
     */
    public long homingDurationMillis(long nowEpochMillis) {
        return Math.max(0L, nowEpochMillis - homingSinceEpochMillis);
    }

    /**
     * @return how long, in millis, since this allocation was created, never negative
     */
    public long ageMillis(long nowEpochMillis) {
        return Math.max(0L, nowEpochMillis - createdAtEpochMillis);
    }
}
