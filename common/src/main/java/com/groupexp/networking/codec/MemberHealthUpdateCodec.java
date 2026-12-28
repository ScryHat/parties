package com.groupexp.networking.codec;

import com.groupexp.networking.MemberHealthUpdate;
import com.groupexp.networking.PayloadDecodeException;
import com.groupexp.networking.PayloadReader;
import com.groupexp.networking.PayloadWriter;

/**
 * {@link PayloadCodec} for {@link MemberHealthUpdate}.
 */
public final class MemberHealthUpdateCodec implements PayloadCodec<MemberHealthUpdate> {

    public static final MemberHealthUpdateCodec INSTANCE = new MemberHealthUpdateCodec();

    private MemberHealthUpdateCodec() {
    }

    @Override
    public void encode(MemberHealthUpdate payload, PayloadWriter writer) {
        writer.writeVarInt(payload.schemaVersion());
        writer.writeVarLong(payload.stateVersion());
        writer.writeUuid(payload.memberId());
        writer.writeFloat(payload.health());
        writer.writeFloat(payload.maxHealth());
    }

    @Override
    public MemberHealthUpdate decode(PayloadReader reader) {
        int schemaVersion = reader.readVarInt();
        if (schemaVersion > MemberHealthUpdate.SCHEMA_VERSION) {
            throw new PayloadDecodeException(
                    "Cannot decode MemberHealthUpdate schema version " + schemaVersion
                            + "; this build only understands up to " + MemberHealthUpdate.SCHEMA_VERSION);
        }
        long stateVersion = reader.readVarLong();
        try {
            return new MemberHealthUpdate(stateVersion, reader.readUuid(), reader.readFloat(), reader.readFloat());
        } catch (IllegalArgumentException e) {
            throw new PayloadDecodeException("Malformed member health update: " + e.getMessage(), e);
        }
    }
}
