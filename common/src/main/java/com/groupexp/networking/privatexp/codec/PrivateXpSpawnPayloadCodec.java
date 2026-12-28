package com.groupexp.networking.privatexp.codec;

import com.groupexp.networking.PayloadDecodeException;
import com.groupexp.networking.PayloadReader;
import com.groupexp.networking.PayloadWriter;
import com.groupexp.networking.privatexp.PrivateXpSpawnPayload;

/**
 * {@link PrivateXpPayloadCodec} for {@link PrivateXpSpawnPayload}.
 */
public final class PrivateXpSpawnPayloadCodec implements PrivateXpPayloadCodec<PrivateXpSpawnPayload> {

    public static final PrivateXpSpawnPayloadCodec INSTANCE = new PrivateXpSpawnPayloadCodec();

    private PrivateXpSpawnPayloadCodec() {
    }

    @Override
    public void encode(PrivateXpSpawnPayload payload, PayloadWriter writer) {
        writer.writeVarInt(payload.schemaVersion());
        writer.writeVarLong(payload.stateVersion());
        writer.writeUuid(payload.allocationId());
        writer.writeVarInt(payload.amount());
        writer.writeUtf(payload.dimensionId());
        writer.writeDouble(payload.x());
        writer.writeDouble(payload.y());
        writer.writeDouble(payload.z());
    }

    @Override
    public PrivateXpSpawnPayload decode(PayloadReader reader) {
        int schemaVersion = reader.readVarInt();
        if (schemaVersion > PrivateXpSpawnPayload.SCHEMA_VERSION) {
            throw new PayloadDecodeException(
                    "Cannot decode PrivateXpSpawnPayload schema version " + schemaVersion
                            + "; this build only understands up to " + PrivateXpSpawnPayload.SCHEMA_VERSION);
        }
        long stateVersion = reader.readVarLong();
        try {
            return new PrivateXpSpawnPayload(
                    stateVersion, reader.readUuid(), reader.readVarInt(), reader.readUtf(),
                    reader.readDouble(), reader.readDouble(), reader.readDouble());
        } catch (IllegalArgumentException e) {
            throw new PayloadDecodeException("Malformed private XP spawn payload: " + e.getMessage(), e);
        }
    }
}
