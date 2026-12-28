package com.groupexp.networking.codec;

import com.groupexp.networking.MemberDimensionUpdate;
import com.groupexp.networking.PayloadDecodeException;
import com.groupexp.networking.PayloadReader;
import com.groupexp.networking.PayloadWriter;

/**
 * {@link PayloadCodec} for {@link MemberDimensionUpdate}.
 */
public final class MemberDimensionUpdateCodec implements PayloadCodec<MemberDimensionUpdate> {

    public static final MemberDimensionUpdateCodec INSTANCE = new MemberDimensionUpdateCodec();

    private MemberDimensionUpdateCodec() {
    }

    @Override
    public void encode(MemberDimensionUpdate payload, PayloadWriter writer) {
        writer.writeVarInt(payload.schemaVersion());
        writer.writeVarLong(payload.stateVersion());
        writer.writeUuid(payload.memberId());
        writer.writeUtf(payload.dimensionKey());
    }

    @Override
    public MemberDimensionUpdate decode(PayloadReader reader) {
        int schemaVersion = reader.readVarInt();
        if (schemaVersion > MemberDimensionUpdate.SCHEMA_VERSION) {
            throw new PayloadDecodeException(
                    "Cannot decode MemberDimensionUpdate schema version " + schemaVersion
                            + "; this build only understands up to " + MemberDimensionUpdate.SCHEMA_VERSION);
        }
        long stateVersion = reader.readVarLong();
        try {
            return new MemberDimensionUpdate(stateVersion, reader.readUuid(), reader.readUtf());
        } catch (IllegalArgumentException e) {
            throw new PayloadDecodeException("Malformed member dimension update: " + e.getMessage(), e);
        }
    }
}
