package com.groupexp.networking.codec;

import com.groupexp.networking.ByteArrayPayloadWriter;
import com.groupexp.networking.GroupSnapshotPayload;
import com.groupexp.networking.GroupSyncPayload;
import com.groupexp.networking.GroupSyncPayloadType;
import com.groupexp.networking.MemberEffect;
import com.groupexp.networking.MemberEffects;
import com.groupexp.networking.MemberEffectsUpdate;
import com.groupexp.networking.MemberSnapshot;
import com.groupexp.networking.PayloadDecodeException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the wire format for member effects: exact round trips of both the incremental update and
 * the full snapshot, the version-safe layout that keeps a pre-effects snapshot readable, and the
 * strict rejection of malformed data -- while still accepting registry ids this build cannot
 * resolve.
 */
class MemberEffectCodecTest {

    private static final String OVERWORLD = "minecraft:overworld";
    private static final UUID MEMBER = UUID.fromString("00000000-0000-4000-8000-000000000001");

    private static MemberEffectsUpdate update(List<MemberEffect> effects) {
        return new MemberEffectsUpdate(7L, MEMBER, effects);
    }

    private static GroupSyncPayload roundTrip(GroupSyncPayload payload) {
        return GroupSyncPayloadCodecs.decodeFromBytes(GroupSyncPayloadCodecs.encodeToBytes(payload));
    }

    @Test
    void anEffectsUpdateRoundTripsEveryFieldExactly() {
        MemberEffectsUpdate original = update(List.of(
                MemberEffect.finite("minecraft:speed", 2, false, 600, 1_000L),
                MemberEffect.infinite("minecraft:night_vision", 0, true),
                MemberEffect.finite("minecraft:regeneration", 255, true, 1, 999_999L)));

        GroupSyncPayload decoded = roundTrip(original);

        assertEquals(original, decoded);
        assertEquals(GroupSyncPayloadType.MEMBER_EFFECTS, decoded.type());
        assertEquals(MemberEffectsUpdate.SCHEMA_VERSION, decoded.schemaVersion());
        MemberEffect speed = ((MemberEffectsUpdate) decoded).effects().get(2);
        assertEquals("minecraft:speed", speed.effectId());
        assertEquals(2, speed.amplifier());
        assertEquals(1_600L, speed.endGameTick());
        assertEquals(600, speed.remainingTicks());
    }

    @Test
    void anEmptyEffectsUpdateIsTheClearInstructionAndCostsAlmostNothing() {
        MemberEffectsUpdate cleared = update(List.of());

        assertEquals(cleared, roundTrip(cleared));
        assertTrue(((MemberEffectsUpdate) roundTrip(cleared)).effects().isEmpty());
        assertTrue(GroupSyncPayloadCodecs.encodeToBytes(cleared).length
                < GroupSyncPayloadCodecs.encodeToBytes(update(List.of(
                        MemberEffect.infinite("minecraft:speed", 0, false)))).length);
    }

    @Test
    void effectsFromModsThisBuildDoesNotHaveDecodeNormally() {
        MemberEffectsUpdate original = update(List.of(
                MemberEffect.finite("some_mod:arcane_haste", 4, false, 240, 12L),
                MemberEffect.infinite("another.mod:deep/curse-2", 0, true)));

        MemberEffectsUpdate decoded = (MemberEffectsUpdate) roundTrip(original);

        assertEquals(original, decoded);
        assertEquals(List.of("another.mod:deep/curse-2", "some_mod:arcane_haste"),
                decoded.effects().stream().map(MemberEffect::effectId).toList());
    }

    @Test
    void aSnapshotCarriesEachMembersEffectsAtTheCurrentSchemaVersion() {
        GroupSnapshotPayload original = GroupSnapshotPayload.of(3L, "Crew", List.of(
                new MemberSnapshot(MEMBER, "Ada", true, OVERWORLD, 18f, 20f, "tex", "sig",
                        List.of(MemberEffect.finite("minecraft:speed", 1, false, 400, 50L))),
                new MemberSnapshot(UUID.randomUUID(), "Bob", false, "", 0f, 0f, "cached", "")));

        GroupSnapshotPayload decoded = (GroupSnapshotPayload) roundTrip(original);

        assertEquals(original, decoded);
        assertEquals(GroupSnapshotPayload.SCHEMA_VERSION, decoded.schemaVersion());
        assertEquals(450L, decoded.members().get(0).effects().get(0).endGameTick());
        assertTrue(decoded.members().get(1).effects().isEmpty());
    }

    @Test
    void aSnapshotFromBeforeEffectSynchronizationStillDecodes() {
        byte[] legacy = legacySnapshotBytes(5L, "Crew", MEMBER, "Ada");

        GroupSnapshotPayload decoded = (GroupSnapshotPayload) GroupSyncPayloadCodecs.decodeFromBytes(legacy);

        assertEquals(1, decoded.schemaVersion());
        assertEquals("Crew", decoded.groupName());
        assertEquals(1, decoded.members().size());
        assertEquals("Ada", decoded.members().get(0).displayName());
        assertTrue(decoded.members().get(0).effects().isEmpty(), "an older sender simply knows no effects");
        assertArrayEquals(legacy, GroupSyncPayloadCodecs.encodeToBytes(decoded),
                "a decoded legacy snapshot must re-encode in the layout it arrived in");
    }

    @Test
    void aSnapshotVersionThatCannotCarryEffectsRejectsThem() {
        MemberSnapshot withEffects = new MemberSnapshot(MEMBER, "Ada", true, OVERWORLD, 20f, 20f, "", "",
                List.of(MemberEffect.infinite("minecraft:speed", 0, false)));

        assertThrows(IllegalArgumentException.class,
                () -> new GroupSnapshotPayload(1, 1L, true, "Crew", List.of(withEffects)));
        assertThrows(IllegalArgumentException.class,
                () -> new GroupSnapshotPayload(0, 1L, true, "Crew", List.of()));
    }

    @Test
    void payloadsFromANewerBuildAreRejectedRatherThanMisread() {
        ByteArrayPayloadWriter writer = new ByteArrayPayloadWriter();
        writer.writeVarInt(GroupSyncPayloadType.MEMBER_EFFECTS.id());
        writer.writeVarInt(MemberEffectsUpdate.SCHEMA_VERSION + 1);
        writer.writeVarLong(1L);
        writer.writeUuid(MEMBER);
        writer.writeVarInt(0);

        assertThrows(PayloadDecodeException.class,
                () -> GroupSyncPayloadCodecs.decodeFromBytes(writer.toByteArray()));
    }

    @Test
    void malformedEffectDataIsRejectedInsteadOfCorruptingState() {
        assertThrows(PayloadDecodeException.class,
                () -> GroupSyncPayloadCodecs.decodeFromBytes(effectsUpdateBytes("minecraft:speed nope", 0, 10, 10L)),
                "a malformed registry id is not the same as an unknown one");
        assertThrows(PayloadDecodeException.class,
                () -> GroupSyncPayloadCodecs.decodeFromBytes(effectsUpdateBytes("", 0, 10, 10L)));
        assertThrows(PayloadDecodeException.class,
                () -> GroupSyncPayloadCodecs.decodeFromBytes(
                        effectsUpdateBytes("minecraft:speed", MemberEffect.MAX_AMPLIFIER + 1, 10, 10L)));
    }

    @Test
    void anUnreasonableEffectCountIsRejectedBeforeAnythingIsAllocated() {
        ByteArrayPayloadWriter writer = new ByteArrayPayloadWriter();
        writer.writeVarInt(GroupSyncPayloadType.MEMBER_EFFECTS.id());
        writer.writeVarInt(MemberEffectsUpdate.SCHEMA_VERSION);
        writer.writeVarLong(1L);
        writer.writeUuid(MEMBER);
        writer.writeVarInt(MemberEffects.MAX_EFFECTS_PER_MEMBER + 1);

        PayloadDecodeException failure = assertThrows(PayloadDecodeException.class,
                () -> GroupSyncPayloadCodecs.decodeFromBytes(writer.toByteArray()));
        assertTrue(failure.getMessage().contains("effect count"), failure.getMessage());
    }

    @Test
    void truncatedAndOverlongEffectPayloadsAreRejected() {
        byte[] valid = GroupSyncPayloadCodecs.encodeToBytes(update(List.of(
                MemberEffect.finite("minecraft:speed", 1, true, 300, 20L))));

        for (int length = 1; length < valid.length; length++) {
            byte[] truncated = new byte[length];
            System.arraycopy(valid, 0, truncated, 0, length);
            assertThrows(PayloadDecodeException.class, () -> GroupSyncPayloadCodecs.decodeFromBytes(truncated),
                    "truncating to " + length + " byte(s) must not decode");
        }

        byte[] withTrailingGarbage = new byte[valid.length + 1];
        System.arraycopy(valid, 0, withTrailingGarbage, 0, valid.length);
        assertThrows(PayloadDecodeException.class,
                () -> GroupSyncPayloadCodecs.decodeFromBytes(withTrailingGarbage));
    }

    @Test
    void theEffectsUpdateDiscriminatorIsStableAndUnknownOnesStillFail() {
        assertEquals(5, GroupSyncPayloadType.MEMBER_EFFECTS.id());
        assertEquals(GroupSyncPayloadType.MEMBER_EFFECTS, GroupSyncPayloadType.fromId(5));
        assertThrows(PayloadDecodeException.class, () -> GroupSyncPayloadType.fromId(99));
    }

    @Test
    void anEffectSetStaysCompactOnTheWire() {
        List<MemberEffect> effects = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            effects.add(MemberEffect.finite("minecraft:effect_" + i, i, false, 1_200, 100_000L));
        }

        byte[] bytes = GroupSyncPayloadCodecs.encodeToBytes(update(effects));

        assertTrue(bytes.length < 300, "eight effects encoded to " + bytes.length + " bytes");
    }

    private static byte[] effectsUpdateBytes(String effectId, int amplifier, int remainingTicks, long endGameTick) {
        ByteArrayPayloadWriter writer = new ByteArrayPayloadWriter();
        writer.writeVarInt(GroupSyncPayloadType.MEMBER_EFFECTS.id());
        writer.writeVarInt(MemberEffectsUpdate.SCHEMA_VERSION);
        writer.writeVarLong(1L);
        writer.writeUuid(MEMBER);
        writer.writeVarInt(1);
        writer.writeUtf(effectId);
        writer.writeVarInt(amplifier);
        writer.writeBoolean(false);
        writer.writeBoolean(false);
        writer.writeVarInt(remainingTicks);
        writer.writeVarLong(endGameTick);
        return writer.toByteArray();
    }

    /** The exact bytes a build from before effect synchronization would have produced. */
    private static byte[] legacySnapshotBytes(long stateVersion, String groupName, UUID memberId, String displayName) {
        ByteArrayPayloadWriter writer = new ByteArrayPayloadWriter();
        writer.writeVarInt(GroupSyncPayloadType.SNAPSHOT.id());
        writer.writeVarInt(1);
        writer.writeVarLong(stateVersion);
        writer.writeBoolean(true);
        writer.writeUtf(groupName);
        writer.writeVarInt(1);
        writer.writeUuid(memberId);
        writer.writeUtf(displayName);
        writer.writeBoolean(true);
        writer.writeUtf(OVERWORLD);
        writer.writeFloat(18f);
        writer.writeFloat(20f);
        writer.writeUtf("tex");
        writer.writeUtf("sig");
        return writer.toByteArray();
    }
}
