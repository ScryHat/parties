package com.groupexp.networking.privatexp;

import java.util.Objects;
import java.util.UUID;

/**
 * Tells the recipient (always the allocation's former owner) that a private XP allocation is no
 * longer outstanding and its visual should be despawned.
 *
 * @param stateVersion the recipient-scoped sequence number; see {@link PrivateXpPayload#stateVersion()}
 * @param allocationId the allocation being removed
 * @param reason       why it was removed, so a render hook can react appropriately
 */
public record PrivateXpRemovePayload(long stateVersion, UUID allocationId, PrivateXpRemoveReason reason)
        implements PrivateXpPayload {

    /** Current wire layout version for this payload type. */
    public static final int SCHEMA_VERSION = 1;

    public PrivateXpRemovePayload {
        Objects.requireNonNull(allocationId, "allocationId");
        Objects.requireNonNull(reason, "reason");
        if (stateVersion < 1) {
            throw new IllegalArgumentException("stateVersion must be positive, but was " + stateVersion);
        }
    }

    @Override
    public int schemaVersion() {
        return SCHEMA_VERSION;
    }

    @Override
    public PrivateXpPayloadType type() {
        return PrivateXpPayloadType.REMOVE;
    }
}
