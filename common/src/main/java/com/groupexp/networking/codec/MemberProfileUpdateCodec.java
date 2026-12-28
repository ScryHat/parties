package com.groupexp.networking.codec;

import com.groupexp.networking.MemberProfileUpdate;
import com.groupexp.networking.PayloadDecodeException;
import com.groupexp.networking.PayloadReader;
import com.groupexp.networking.PayloadWriter;

/**
 * {@link PayloadCodec} for {@link MemberProfileUpdate}.
 */
public final class MemberProfileUpdateCodec implements PayloadCodec<MemberProfileUpdate> {

    public static final MemberProfileUpdateCodec INSTANCE = new MemberProfileUpdateCodec();

    private MemberProfileUpdateCodec() {
    }

    @Override
    public void encode(MemberProfileUpdate payload, PayloadWriter writer) {
        writer.writeVarInt(payload.schemaVersion());
        writer.writeVarLong(payload.stateVersion());
        writer.writeUuid(payload.memberId());
        writer.writeUtf(payload.displayName());
        writer.writeUtf(payload.skinTextureValue());
        writer.writeUtf(payload.skinTextureSignature());
    }

    @Override
    public MemberProfileUpdate decode(PayloadReader reader) {
        int schemaVersion = reader.readVarInt();
        if (schemaVersion > MemberProfileUpdate.SCHEMA_VERSION) {
            throw new PayloadDecodeException(
                    "Cannot decode MemberProfileUpdate schema version " + schemaVersion
                            + "; this build only understands up to " + MemberProfileUpdate.SCHEMA_VERSION);
        }
        long stateVersion = reader.readVarLong();
        try {
            return new MemberProfileUpdate(
                    stateVersion, reader.readUuid(), reader.readUtf(), reader.readUtf(), reader.readUtf());
        } catch (IllegalArgumentException e) {
            throw new PayloadDecodeException("Malformed member profile update: " + e.getMessage(), e);
        }
    }
}
