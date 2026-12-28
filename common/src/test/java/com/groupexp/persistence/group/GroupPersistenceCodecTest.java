package com.groupexp.persistence.group;

import com.groupexp.group.Group;
import com.groupexp.group.GroupMember;
import com.groupexp.group.GroupService;
import com.groupexp.group.MemberProfile;
import com.groupexp.persistence.PersistentValue;
import com.groupexp.persistence.PersistentValue.Compound;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that groups, memberships, cached profiles and rotation state survive an encode/decode
 * round trip exactly (the server-restart path), and that malformed saved data is reported as a
 * correction instead of silently resetting or crashing the world.
 */
class GroupPersistenceCodecTest {

    private static final long NOW = 5_000L;

    @Test
    void groupsMembersSkinsAndRotationSurviveARoundTrip() {
        GroupService original = new GroupService();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        original.restoreGroup("Raiders", 1_234L, 0);
        original.restoreMember("Raiders", MemberProfile.of(first, "Ada", NOW, "skin-value", "skin-sig"), 10L);
        original.restoreMember("Raiders", MemberProfile.of(second, "Bob", NOW), 20L);
        original.nextRemainderRecipients("Raiders", 1);
        // An empty group must round trip too: it is a normal, permanently valid state.
        original.restoreGroup("Empty", 9_999L, 0);

        GroupPersistenceCodec.DecodeResult result = GroupPersistenceCodec.decode(GroupPersistenceCodec.encode(original));
        assertFalse(result.hadCorrections());
        GroupService restored = result.service();

        assertEquals(List.of("Raiders", "Empty"),
                restored.listGroups().stream().map(group -> group.name().raw()).toList());

        Group raiders = restored.findGroup("raiders").orElseThrow();
        assertEquals(1_234L, raiders.createdAtEpochMillis());
        assertEquals(1, raiders.remainderRotationCursor());
        assertEquals(List.of(first, second), raiders.memberIds());

        GroupMember restoredFirst = raiders.member(first).orElseThrow();
        assertEquals("Ada", restoredFirst.profile().displayName());
        assertEquals(NOW, restoredFirst.profile().cachedAtEpochMillis());
        assertEquals(10L, restoredFirst.joinedAtEpochMillis());
        assertEquals("skin-value", restoredFirst.profile().skinTextureValue().orElseThrow());
        assertEquals("skin-sig", restoredFirst.profile().skinTextureSignature().orElseThrow());

        GroupMember restoredSecond = raiders.member(second).orElseThrow();
        assertTrue(restoredSecond.profile().skinTextureValue().isEmpty(), "an uncached skin stays absent");
        assertTrue(restored.findGroup("Empty").orElseThrow().isEmpty());
        assertEquals("Raiders", restored.findGroupOfPlayer(first).orElseThrow().name().raw());
    }

    @Test
    void aMalformedMemberIsSkippedWithoutLosingTheRestOfTheWorldsGroups() {
        GroupService original = new GroupService();
        UUID good = UUID.randomUUID();
        original.restoreGroup("Raiders", NOW, 0);
        original.restoreMember("Raiders", MemberProfile.of(good, "Ada", NOW), 10L);
        Compound encoded = GroupPersistenceCodec.encode(original);

        List<PersistentValue> groups = new ArrayList<>(encoded.getList(GroupPersistenceCodec.KEY_GROUPS).items());
        Compound raiders = (Compound) groups.get(0);
        List<PersistentValue> members = new ArrayList<>(raiders.getList(GroupPersistenceCodec.KEY_MEMBERS).items());
        // A member entry with an unparsable UUID and one missing its join time.
        members.add(Compound.builder()
                .putString(GroupPersistenceCodec.KEY_ID, "not-a-uuid")
                .putString(GroupPersistenceCodec.KEY_DISPLAY_NAME, "Broken")
                .putLong(GroupPersistenceCodec.KEY_CACHED_AT, NOW)
                .putLong(GroupPersistenceCodec.KEY_JOINED_AT, NOW)
                .build());
        members.add(Compound.builder()
                .putString(GroupPersistenceCodec.KEY_ID, UUID.randomUUID().toString())
                .putString(GroupPersistenceCodec.KEY_DISPLAY_NAME, "AlsoBroken")
                .putLong(GroupPersistenceCodec.KEY_CACHED_AT, NOW)
                .build());
        groups.set(0, Compound.builder()
                .putString(GroupPersistenceCodec.KEY_NAME, "Raiders")
                .putLong(GroupPersistenceCodec.KEY_CREATED_AT, NOW)
                .putInt(GroupPersistenceCodec.KEY_ROTATION_CURSOR, 0)
                .putList(GroupPersistenceCodec.KEY_MEMBERS, members)
                .build());
        // ...plus an entirely malformed group entry alongside the good one.
        groups.add(Compound.builder().putString(GroupPersistenceCodec.KEY_NAME, "NoOtherFields").build());

        GroupPersistenceCodec.DecodeResult result = GroupPersistenceCodec.decode(Compound.builder()
                .putInt(GroupPersistenceCodec.KEY_VERSION, GroupPersistenceCodec.CURRENT_VERSION)
                .putList(GroupPersistenceCodec.KEY_GROUPS, groups)
                .build());

        assertTrue(result.hadCorrections(), "skipped entries must be reported so the cleaned state is re-saved");
        assertEquals(1, result.service().groupCount());
        assertEquals(List.of(good), result.service().findGroup("Raiders").orElseThrow().memberIds());
    }

    @Test
    void aMissingGroupListIsReportedAsACorrectionRatherThanCrashing() {
        GroupPersistenceCodec.DecodeResult result = GroupPersistenceCodec.decode(Compound.builder()
                .putInt(GroupPersistenceCodec.KEY_VERSION, GroupPersistenceCodec.CURRENT_VERSION)
                .build());

        assertTrue(result.hadCorrections());
        assertEquals(0, result.service().groupCount());
    }

    @Test
    void refusesToLoadDataWrittenByANewerBuild() {
        Compound future = Compound.builder()
                .putInt(GroupPersistenceCodec.KEY_VERSION, GroupPersistenceCodec.CURRENT_VERSION + 1)
                .putList(GroupPersistenceCodec.KEY_GROUPS, List.of())
                .build();

        assertThrows(GroupPersistenceException.class, () -> GroupPersistenceCodec.decode(future));
        assertThrows(GroupPersistenceException.class, () -> GroupPersistenceCodec.decode(Compound.empty()));
    }
}
