package com.groupexp.persistence.minecraft;

import com.groupexp.group.MemberProfile;
import com.groupexp.group.GroupService;
import com.groupexp.persistence.PersistentDataException;
import com.groupexp.persistence.PersistentValue;
import com.groupexp.persistence.PersistentValue.Compound;
import com.groupexp.persistence.group.GroupPersistenceCodec;
import com.groupexp.persistence.privatexp.PrivateXpPersistenceCodec;
import com.groupexp.xp.privatexp.PrivateXpService;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the NBT bridge that lets the loader-neutral repositories live in a world's authoritative
 * saved data: every value kind must survive a full round trip unchanged, real encoded group and
 * private XP snapshots must decode back into equivalent services, and anything this mod never writes
 * must be rejected loudly rather than silently reinterpreted.
 */
class NbtPersistentValuesTest {

    private static final String OVERWORLD = "minecraft:overworld";

    @Test
    void roundTripsEveryValueKind() {
        Compound original = Compound.builder()
                .putString("name", "adventurers")
                .putInt("version", 3)
                .putLong("createdAt", 1_234_567_890_123L)
                .putList("members", List.of(
                        Compound.builder().putString("id", "a").putInt("rank", 1).build(),
                        Compound.builder().putString("id", "b").putInt("rank", 2).build()))
                .put("nested", Compound.builder().putString("deep", "value").build())
                .build();

        Compound roundTripped = NbtPersistentValues.fromTag(NbtPersistentValues.toTag(original));

        assertEquals(original, roundTripped);
        assertEquals("adventurers", roundTripped.getString("name"));
        assertEquals(3, roundTripped.getInt("version"));
        assertEquals(1_234_567_890_123L, roundTripped.getLong("createdAt"));
        assertEquals(2, roundTripped.getList("members").size());
        // List order is significant for persisted collections and must be preserved exactly.
        assertEquals("a", roundTripped.getList("members").getCompound(0).getString("id"));
        assertEquals("b", roundTripped.getList("members").getCompound(1).getString("id"));
    }

    @Test
    void roundTripsAnEmptyCompound() {
        assertEquals(Compound.empty(), NbtPersistentValues.fromTag(NbtPersistentValues.toTag(Compound.empty())));
    }

    @Test
    void roundTripsARealEncodedGroupSnapshot() {
        GroupService service = new GroupService();
        UUID memberId = UUID.randomUUID();
        assertTrue(service.createGroup("adventurers", MemberProfile.of(memberId, "Steve", 42L), 42L).isSuccess());

        Compound encoded = GroupPersistenceCodec.encode(service);
        Compound decoded = NbtPersistentValues.fromTag(NbtPersistentValues.toTag(encoded));

        GroupPersistenceCodec.DecodeResult result = GroupPersistenceCodec.decode(decoded);

        assertFalse(result.hadCorrections(), "a clean snapshot must survive the NBT bridge without corrections");
        assertEquals(1, result.service().groupCount());
        assertEquals("adventurers", result.service().findGroupOfPlayer(memberId).orElseThrow().name().raw());
    }

    @Test
    void roundTripsARealEncodedPrivateXpSnapshot() {
        PrivateXpService service = new PrivateXpService();
        UUID ownerId = UUID.randomUUID();
        service.create(ownerId, 7, OVERWORLD, 1.5, 64.0, -2.5, 1_000L);

        Compound encoded = PrivateXpPersistenceCodec.encode(service);
        Compound decoded = NbtPersistentValues.fromTag(NbtPersistentValues.toTag(encoded));

        PrivateXpPersistenceCodec.DecodeResult result = PrivateXpPersistenceCodec.decode(decoded);

        assertFalse(result.hadCorrections(), "a clean snapshot must survive the NBT bridge without corrections");
        assertEquals(1, result.service().count());
        assertEquals(7, result.service().allocationsForOwner(ownerId).get(0).amount());
        assertEquals(1.5, result.service().allocationsForOwner(ownerId).get(0).currentX());
    }

    @Test
    void rejectsTagTypesThisModNeverWrites() {
        CompoundTag foreign = new CompoundTag();
        foreign.put("unexpected", DoubleTag.valueOf(1.5));

        PersistentDataException failure =
                assertThrows(PersistentDataException.class, () -> NbtPersistentValues.fromTag(foreign));
        assertTrue(failure.getMessage().contains("DoubleTag"));
    }

    @Test
    void producesNativeTagTypesSoOtherToolsCanReadTheData() {
        CompoundTag tag = NbtPersistentValues.toTag(Compound.builder()
                .putString("s", "x")
                .putInt("i", 1)
                .putLong("l", 2L)
                .put("list", new PersistentValue.ListValue(List.of(Compound.empty())))
                .build());

        assertEquals("x", tag.getString("s").orElseThrow());
        assertEquals(1, tag.getInt("i").orElseThrow());
        assertEquals(2L, tag.getLong("l").orElseThrow());
        assertEquals(1, tag.getList("list").orElseThrow().size());
    }
}
