package com.groupexp.networking.privatexp.codec;

import com.groupexp.networking.PayloadDecodeException;
import com.groupexp.networking.PayloadReader;
import com.groupexp.networking.PayloadWriter;
import com.groupexp.networking.privatexp.PrivateXpUpdatePayload;

/**
 * {@link PrivateXpPayloadCodec} for {@link PrivateXpUpdatePayload}.
 */
public final class PrivateXpUpdatePayloadCodec implements PrivateXpPayloadCodec<PrivateXpUpdatePayload> {

    public static final PrivateXpUpdatePayloadCodec INSTANCE = new PrivateXpUpdatePayloadCodec();

    private PrivateXpUpdatePayloadCodec() {
    }

    @Override
    public void encode(PrivateXpUpdatePayload payload, PayloadWriter writer) {
        writer.writeVarInt(payload.schemaVersion());
        writer.writeVarLong(payload.stateVersion());
        writer.writeUuid(payload.allocationId());
        writer.writeDouble(payload.x());
        writer.writeDouble(payload.y());
        writer.writeDouble(payload.z());
        writer.writeBoolean(payload.reserved());
    }

    @Override
    public PrivateXpUpdatePayload decode(PayloadReader reader) {
        int schemaVersion = reader.readVarInt();
        if (schemaVersion > PrivateXpUpdatePayload.SCHEMA_VERSION) {
            throw new PayloadDecodeException(
                    "Cannot decode PrivateXpUpdatePayload schema version " + schemaVersion
                            + "; this build only understands up to " + PrivateXpUpdatePayload.SCHEMA_VERSION);
        }
        long stateVersion = reader.readVarLong();
        try {
            return new PrivateXpUpdatePayload(
                    stateVersion, reader.readUuid(),
                    reader.readDouble(), reader.readDouble(), reader.readDouble(),
                    reader.readBoolean());
        } catch (IllegalArgumentException e) {
            throw new PayloadDecodeException("Malformed private XP update payload: " + e.getMessage(), e);
        }
    }
}
