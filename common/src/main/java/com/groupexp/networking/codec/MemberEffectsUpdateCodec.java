package com.groupexp.networking.codec;

import com.groupexp.networking.MemberEffect;
import com.groupexp.networking.MemberEffectsUpdate;
import com.groupexp.networking.PayloadDecodeException;
import com.groupexp.networking.PayloadReader;
import com.groupexp.networking.PayloadWriter;

import java.util.List;
import java.util.UUID;

/**
 * {@link PayloadCodec} for {@link MemberEffectsUpdate}.
 */
public final class MemberEffectsUpdateCodec implements PayloadCodec<MemberEffectsUpdate> {

    public static final MemberEffectsUpdateCodec INSTANCE = new MemberEffectsUpdateCodec();

    private MemberEffectsUpdateCodec() {
    }

    @Override
    public void encode(MemberEffectsUpdate payload, PayloadWriter writer) {
        writer.writeVarInt(payload.schemaVersion());
        writer.writeVarLong(payload.stateVersion());
        writer.writeUuid(payload.memberId());
        MemberEffectIo.encodeList(payload.effects(), writer);
    }

    @Override
    public MemberEffectsUpdate decode(PayloadReader reader) {
        int schemaVersion = reader.readVarInt();
        if (schemaVersion > MemberEffectsUpdate.SCHEMA_VERSION) {
            throw new PayloadDecodeException(
                    "Cannot decode MemberEffectsUpdate schema version " + schemaVersion
                            + "; this build only understands up to " + MemberEffectsUpdate.SCHEMA_VERSION);
        }
        long stateVersion = reader.readVarLong();
        try {
            UUID memberId = reader.readUuid();
            List<MemberEffect> effects = MemberEffectIo.decodeList(reader);
            return new MemberEffectsUpdate(stateVersion, memberId, effects);
        } catch (IllegalArgumentException e) {
            throw new PayloadDecodeException("Malformed member effects update: " + e.getMessage(), e);
        }
    }
}
