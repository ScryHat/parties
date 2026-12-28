package com.groupexp.networking.privatexp.codec;

import com.groupexp.networking.PayloadDecodeException;
import com.groupexp.networking.PayloadReader;
import com.groupexp.networking.PayloadWriter;
import com.groupexp.networking.privatexp.PrivateXpRemovePayload;
import com.groupexp.networking.privatexp.PrivateXpRemoveReason;

/**
 * {@link PrivateXpPayloadCodec} for {@link PrivateXpRemovePayload}.
 */
public final class PrivateXpRemovePayloadCodec implements PrivateXpPayloadCodec<PrivateXpRemovePayload> {

    public static final PrivateXpRemovePayloadCodec INSTANCE = new PrivateXpRemovePayloadCodec();

    private PrivateXpRemovePayloadCodec() {
    }

    @Override
    public void encode(PrivateXpRemovePayload payload, PayloadWriter writer) {
        writer.writeVarInt(payload.schemaVersion());
        writer.writeVarLong(payload.stateVersion());
        writer.writeUuid(payload.allocationId());
        writer.writeVarInt(payload.reason().ordinal());
    }

    @Override
    public PrivateXpRemovePayload decode(PayloadReader reader) {
        int schemaVersion = reader.readVarInt();
        if (schemaVersion > PrivateXpRemovePayload.SCHEMA_VERSION) {
            throw new PayloadDecodeException(
                    "Cannot decode PrivateXpRemovePayload schema version " + schemaVersion
                            + "; this build only understands up to " + PrivateXpRemovePayload.SCHEMA_VERSION);
        }
        long stateVersion = reader.readVarLong();
        try {
            var allocationId = reader.readUuid();
            int reasonOrdinal = reader.readVarInt();
            PrivateXpRemoveReason[] reasons = PrivateXpRemoveReason.values();
            if (reasonOrdinal < 0 || reasonOrdinal >= reasons.length) {
                throw new PayloadDecodeException("Unknown private XP remove reason ordinal " + reasonOrdinal);
            }
            return new PrivateXpRemovePayload(stateVersion, allocationId, reasons[reasonOrdinal]);
        } catch (IllegalArgumentException e) {
            throw new PayloadDecodeException("Malformed private XP remove payload: " + e.getMessage(), e);
        }
    }
}
