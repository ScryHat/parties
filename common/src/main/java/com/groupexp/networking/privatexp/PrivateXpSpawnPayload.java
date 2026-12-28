package com.groupexp.networking.privatexp;

import java.util.Objects;
import java.util.UUID;

/**
 * Tells the recipient (always the allocation's owner -- see {@link PrivateXpTransport}) that a
 * brand-new private XP allocation now exists and where it currently is, so their client can begin
 * rendering a visual for it. No other player is ever sent this payload for a given allocation.
 *
 * @param stateVersion the recipient-scoped sequence number; see {@link PrivateXpPayload#stateVersion()}
 * @param allocationId the allocation's stable id, used to correlate subsequent update/remove
 *                     payloads with the visual created from this one
 * @param amount       the XP amount this allocation carries, for display purposes
 * @param dimensionId  the dimension this allocation lives in; a client should not render it while
 *                     the local player is in a different dimension
 * @param x            current world X coordinate at spawn time
 * @param y            current world Y coordinate at spawn time
 * @param z            current world Z coordinate at spawn time
 */
public record PrivateXpSpawnPayload(
        long stateVersion, UUID allocationId, int amount, String dimensionId, double x, double y, double z
) implements PrivateXpPayload {

    /** Current wire layout version for this payload type. */
    public static final int SCHEMA_VERSION = 1;

    public PrivateXpSpawnPayload {
        Objects.requireNonNull(allocationId, "allocationId");
        Objects.requireNonNull(dimensionId, "dimensionId");
        if (stateVersion < 1) {
            throw new IllegalArgumentException("stateVersion must be positive, but was " + stateVersion);
        }
        if (amount <= 0) {
            throw new IllegalArgumentException("amount must be positive, but was " + amount);
        }
        if (dimensionId.isBlank()) {
            throw new IllegalArgumentException("dimensionId must not be blank");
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
        return PrivateXpPayloadType.SPAWN;
    }
}
