package com.groupexp.networking.codec;

import com.groupexp.networking.MemberEffect;
import com.groupexp.networking.MemberEffects;
import com.groupexp.networking.PayloadDecodeException;
import com.groupexp.networking.PayloadReader;
import com.groupexp.networking.PayloadWriter;

import java.util.ArrayList;
import java.util.List;

/**
 * Shared encode/decode logic for {@link MemberEffect}, which is embedded (repeated) inside both a
 * {@code GroupSnapshotPayload}'s members and a {@code MemberEffectsUpdate}. Not a
 * {@link PayloadCodec} itself, since a single effect is not a top-level payload.
 * <p>
 * The effect's registry id travels as a plain string and is never resolved here, so an effect from
 * a mod the reader does not have decodes normally instead of failing the whole payload. Structural
 * limits (list size, id length, amplifier range, non-negative timings) are enforced strictly and
 * surface as {@link PayloadDecodeException}.
 */
final class MemberEffectIo {

    private MemberEffectIo() {
    }

    static void encodeList(List<MemberEffect> effects, PayloadWriter writer) {
        writer.writeVarInt(effects.size());
        for (MemberEffect effect : effects) {
            encode(effect, writer);
        }
    }

    static List<MemberEffect> decodeList(PayloadReader reader) {
        int count = reader.readVarInt();
        if (count < 0 || count > MemberEffects.MAX_EFFECTS_PER_MEMBER) {
            throw new PayloadDecodeException("Malformed member effect count " + count);
        }
        if (count == 0) {
            return List.of();
        }
        List<MemberEffect> effects = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            effects.add(decode(reader));
        }
        return effects;
    }

    static void encode(MemberEffect effect, PayloadWriter writer) {
        writer.writeUtf(effect.effectId());
        writer.writeVarInt(effect.amplifier());
        writer.writeBoolean(effect.ambient());
        writer.writeBoolean(effect.infinite());
        writer.writeVarInt(effect.remainingTicks());
        writer.writeVarLong(effect.endGameTick());
    }

    static MemberEffect decode(PayloadReader reader) {
        String effectId = reader.readUtf();
        int amplifier = reader.readVarInt();
        boolean ambient = reader.readBoolean();
        boolean infinite = reader.readBoolean();
        int remainingTicks = reader.readVarInt();
        long endGameTick = reader.readVarLong();
        try {
            return new MemberEffect(effectId, amplifier, ambient, infinite, remainingTicks, endGameTick);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new PayloadDecodeException("Malformed member effect: " + e.getMessage(), e);
        }
    }
}
