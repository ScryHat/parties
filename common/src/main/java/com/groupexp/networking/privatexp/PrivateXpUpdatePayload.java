package com.groupexp.networking.privatexp;

import java.util.Objects;
import java.util.UUID;

/**
 * Tells the recipient (always the allocation's owner) that an already-known private XP
 * allocation's position and/or reservation state changed, so their client can move (or freeze) its
 * visual accordingly.
 *
 * @param stateVersion the recipient-scoped sequence number; see {@link PrivateXpPayload#stateVersion()}
 * @param allocationId the allocation being updated; the client should ignore this update if it has
 *                     not previously applied a spawn for this id (e.g. it arrived just before a
 *                     removal)
 * @param x            current world X coordinate
 * @param y            current world Y coordinate
 * @param z            current world Z coordinate
 * @param reserved     {@code true} if the allocation is currently reserved/paused (its owner is
 *                     momentarily unreachable), which a render hook may use to visually indicate a
 *                     paused/dormant state rather than active homing
 */
public record PrivateXpUpdatePayload(long stateVersion, UUID allocationId, double x, double y, double z, boolean reserved)
        implements PrivateXpPayload {

    /** Current wire layout version for this payload type. */
    public static final int SCHEMA_VERSION = 1;

    public PrivateXpUpdatePayload {
        Objects.requireNonNull(allocationId, "allocationId");
        if (stateVersion < 1) {
            throw new IllegalArgumentException("stateVersion must be positive, but was " + stateVersion);
        }
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw new IllegalArgumentException("position must be finite, but was (" + x + ", " + y + ", " + z + ")");
        }
    }

    @Override
    public int schemaVersion() {
        return SCHEMA_VERSION;
    }

    @Override
    public PrivateXpPayloadType type() {
        return PrivateXpPayloadType.UPDATE;
    }
}
