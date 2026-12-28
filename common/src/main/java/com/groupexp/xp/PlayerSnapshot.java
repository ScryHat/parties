package com.groupexp.xp;

import java.util.Objects;
import java.util.UUID;

/**
 * A loader-neutral, point-in-time snapshot of one player, sufficient to decide whether they are
 * eligible to receive a share of a nearby group kill's experience.
 * <p>
 * Deliberately carries no reference to any Minecraft entity/world so it can be constructed
 * cheaply by loader-specific code from whatever live player data it has and passed into the pure
 * {@link XpAllocationCalculator} / {@link XpSplitService} logic without creating any dependency
 * the other direction.
 *
 * @param playerId    the player's authoritative UUID
 * @param online      {@code true} if the player currently has an active connection to the server
 * @param alive       {@code true} if the player's entity reports itself as alive (not dead, not a
 *                    dummy pre-respawn state); combined with {@link #health()} via
 *                    {@link #isEligibleAlive()} so a stale/inconsistent {@code alive} flag can
 *                    never alone make a zero-health player eligible
 * @param dimensionId a stable identifier for the dimension the player is currently in, comparable
 *                    with {@link XpDropEvent#dimensionId()}
 * @param x           current world X coordinate
 * @param y           current world Y coordinate
 * @param z           current world Z coordinate
 * @param health      current health; used only defensively alongside {@link #alive()}
 */
public record PlayerSnapshot(
        UUID playerId,
        boolean online,
        boolean alive,
        String dimensionId,
        double x,
        double y,
        double z,
        float health
) {

    public PlayerSnapshot {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(dimensionId, "dimensionId");
        if (dimensionId.isBlank()) {
            throw new IllegalArgumentException("dimensionId must not be blank");
        }
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw new IllegalArgumentException(
                    "player coordinates must be finite, but were (" + x + ", " + y + ", " + z + ")");
        }
        if (Float.isNaN(health)) {
            throw new IllegalArgumentException("health must not be NaN");
        }
    }

    /**
     * @return {@code true} if this snapshot represents a player who is genuinely able to receive
     * a share of experience right now: reported alive <em>and</em> holding positive health. Both
     * signals are required so a caller that races an entity's death (setting {@code alive=false}
     * a tick after {@code health} reaches zero, or vice versa) can never make a functionally-dead
     * player eligible.
     */
    public boolean isEligibleAlive() {
        return alive && health > 0f;
    }
}
