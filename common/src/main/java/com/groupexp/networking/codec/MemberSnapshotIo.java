package com.groupexp.networking.codec;

import com.groupexp.networking.GroupSnapshotPayload;
import com.groupexp.networking.MemberEffect;
import com.groupexp.networking.MemberSnapshot;
import com.groupexp.networking.PayloadDecodeException;
import com.groupexp.networking.PayloadReader;
import com.groupexp.networking.PayloadWriter;

import java.util.List;
import java.util.UUID;

/**
 * Shared encode/decode logic for {@link MemberSnapshot}, the record embedded (repeated) inside a
 * {@code GroupSnapshotPayload}. Not a {@link PayloadCodec} itself since {@link MemberSnapshot} is
 * not a top-level {@link com.groupexp.networking.GroupSyncPayload}.
 * <p>
 * The member's effect list is governed by the enclosing snapshot's schema version: it is only
 * present from {@link GroupSnapshotPayload#SCHEMA_VERSION_WITH_EFFECTS} onwards, so an older
 * snapshot still decodes cleanly (with no effects) instead of being misread.
 */
final class MemberSnapshotIo {

    private MemberSnapshotIo() {
    }

    static void encode(MemberSnapshot snapshot, PayloadWriter writer, int schemaVersion) {
        writer.writeUuid(snapshot.id());
        writer.writeUtf(snapshot.displayName());
        writer.writeBoolean(snapshot.online());
        writer.writeUtf(snapshot.dimensionKey());
        writer.writeFloat(snapshot.health());
        writer.writeFloat(snapshot.maxHealth());
        writer.writeUtf(snapshot.skinTextureValue());
        writer.writeUtf(snapshot.skinTextureSignature());
        if (carriesEffects(schemaVersion)) {
            MemberEffectIo.encodeList(snapshot.effects(), writer);
        }
    }

    static MemberSnapshot decode(PayloadReader reader, int schemaVersion) {
        UUID id = reader.readUuid();
        String displayName = reader.readUtf();
        boolean online = reader.readBoolean();
        String dimensionKey = reader.readUtf();
        float health = reader.readFloat();
        float maxHealth = reader.readFloat();
        String skinTextureValue = reader.readUtf();
        String skinTextureSignature = reader.readUtf();
        List<MemberEffect> effects = carriesEffects(schemaVersion) ? MemberEffectIo.decodeList(reader) : List.of();
        try {
            return new MemberSnapshot(id, displayName, online, dimensionKey, health, maxHealth, skinTextureValue,
                    skinTextureSignature, effects);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new PayloadDecodeException("Malformed member snapshot: " + e.getMessage(), e);
        }
    }

    private static boolean carriesEffects(int schemaVersion) {
        return schemaVersion >= GroupSnapshotPayload.SCHEMA_VERSION_WITH_EFFECTS;
    }
}
