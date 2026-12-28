package com.groupexp.networking.codec;

import com.groupexp.networking.MemberOnlineStatusUpdate;
import com.groupexp.networking.PayloadDecodeException;
import com.groupexp.networking.PayloadReader;
import com.groupexp.networking.PayloadWriter;

/**
 * {@link PayloadCodec} for {@link MemberOnlineStatusUpdate}.
 */
public final class MemberOnlineStatusUpdateCodec implements PayloadCodec<MemberOnlineStatusUpdate> {

    public static final MemberOnlineStatusUpdateCodec INSTANCE = new MemberOnlineStatusUpdateCodec();

    private MemberOnlineStatusUpdateCodec() {
    }

    @Override
    public void encode(MemberOnlineStatusUpdate payload, PayloadWriter writer) {
        writer.writeVarInt(payload.schemaVersion());
        writer.writeVarLong(payload.stateVersion());
        writer.writeUuid(payload.memberId());
        writer.writeBoolean(payload.online());
    }

    @Override
    public MemberOnlineStatusUpdate decode(PayloadReader reader) {
        int schemaVersion = reader.readVarInt();
        if (schemaVersion > MemberOnlineStatusUpdate.SCHEMA_VERSION) {
            throw new PayloadDecodeException(
                    "Cannot decode MemberOnlineStatusUpdate schema version " + schemaVersion
                            + "; this build only understands up to " + MemberOnlineStatusUpdate.SCHEMA_VERSION);
        }
        long stateVersion = reader.readVarLong();
        try {
            return new MemberOnlineStatusUpdate(stateVersion, reader.readUuid(), reader.readBoolean());
        } catch (IllegalArgumentException e) {
            throw new PayloadDecodeException("Malformed member online status update: " + e.getMessage(), e);
        }
    }
}
