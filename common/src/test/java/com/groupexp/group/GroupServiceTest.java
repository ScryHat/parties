package com.groupexp.group;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the group domain invariants the whole mod relies on: unique case-insensitive names,
 * one group per player, empty-group lifecycle, explicit failure results, deterministic ordering,
 * and fair remainder rotation (including the eligible-subset overload used by XP splitting).
 */
class GroupServiceTest {

    private static final long NOW = 1_000L;

    private static MemberProfile profile(UUID id, String name) {
        return MemberProfile.of(id, name, NOW);
    }

    @Test
    void createRejectsInvalidAndDuplicateNamesCaseInsensitively() {
        GroupService service = new GroupService();

        assertTrue(service.createGroup("valid_name", NOW).isSuccess());
        assertEquals(GroupOperationError.DUPLICATE_GROUP,
                service.createGroup("VALID_NAME", NOW).error(), "names are case-insensitively unique");
        assertEquals(GroupOperationError.INVALID_NAME, service.createGroup("has space", NOW).error());
        assertEquals(1, service.groupCount());
    }

    @Test
    void anEmptyGroupIsAValidPermanentState() {
        GroupService service = new GroupService();
        UUID player = UUID.randomUUID();

        Group group = service.createGroup("Solo", NOW).value();
        assertTrue(group.isEmpty());

        assertTrue(service.joinGroup("solo", profile(player, "Ada"), NOW).isSuccess());
        assertEquals(1, group.size());

        assertTrue(service.leaveGroup(player).isSuccess());
        assertTrue(group.isEmpty());
        // Emptying a group must never delete it: it stays addressable until an explicit delete.
        assertTrue(service.findGroup("SOLO").isPresent());
        assertEquals(1, service.groupCount());
    }

    @Test
    void aPlayerCanOnlyBelongToOneGroup() {
        GroupService service = new GroupService();
        UUID player = UUID.randomUUID();
        service.createGroup("First", NOW);
        service.createGroup("Second", NOW);
        service.joinGroup("First", profile(player, "Ada"), NOW);

        assertEquals(GroupOperationError.ALREADY_MEMBER,
                service.joinGroup("first", profile(player, "Ada"), NOW).error());
        assertEquals(GroupOperationError.MEMBER_OF_OTHER_GROUP,
                service.joinGroup("Second", profile(player, "Ada"), NOW).error());
        assertEquals(GroupOperationError.MEMBER_OF_OTHER_GROUP,
                service.createGroup("Third", profile(player, "Ada"), NOW).error());
        assertEquals("First", service.findGroupOfPlayer(player).orElseThrow().name().raw());
    }

    @Test
    void joinAndLeaveReportExplicitErrorsForUnknownGroupsAndPlayers() {
        GroupService service = new GroupService();
        UUID player = UUID.randomUUID();

        assertEquals(GroupOperationError.UNKNOWN_GROUP,
                service.joinGroup("ghost", profile(player, "Ada"), NOW).error());
        assertEquals(GroupOperationError.UNKNOWN_PLAYER, service.leaveGroup(player).error());
        assertEquals(GroupOperationError.UNKNOWN_GROUP, service.deleteGroup("ghost").error());
        assertEquals(GroupOperationError.INVALID_NAME, service.deleteGroup("bad name").error());

        service.createGroup("Real", NOW);
        assertEquals(GroupOperationError.UNKNOWN_MEMBERSHIP, service.removeMember("Real", player).error());
    }

    @Test
    void deleteClearsEveryMembershipAndNotifiesListenersOnceWithTheFormerRoster() {
        GroupService service = new GroupService();
        List<List<UUID>> deletions = new ArrayList<>();
        service.addLifecycleListener(group -> deletions.add(group.memberIds()));

        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        service.createGroup("Doomed", NOW);
        service.joinGroup("Doomed", profile(first, "Ada"), NOW);
        service.joinGroup("Doomed", profile(second, "Bob"), NOW + 1);

        assertTrue(service.deleteGroup("DOOMED").isSuccess());

        // Former members must still be listed so callers can resync exactly those clients.
        assertEquals(List.of(List.of(first, second)), deletions);
        assertTrue(service.findGroupOfPlayer(first).isEmpty());
        assertTrue(service.findGroupOfPlayer(second).isEmpty());
        assertEquals(0, service.groupCount());
        // Freed players can immediately join something else.
        service.createGroup("Fresh", NOW);
        assertTrue(service.joinGroup("Fresh", profile(first, "Ada"), NOW).isSuccess());
    }

    @Test
    void removedListenersStopReceivingDeletions() {
        GroupService service = new GroupService();
        List<Group> seen = new ArrayList<>();
        GroupLifecycleListener listener = seen::add;
        service.addLifecycleListener(listener);
        service.removeLifecycleListener(listener);

        service.createGroup("Doomed", NOW);
        service.deleteGroup("Doomed");

        assertTrue(seen.isEmpty());
    }

    @Test
    void leaveGroupMutatesTheLiveGroupInstanceSoCallersMustSnapshotFirst() {
        GroupService service = new GroupService();
        UUID leaver = UUID.randomUUID();
        UUID stayer = UUID.randomUUID();
        service.createGroup("Crew", NOW);
        service.joinGroup("Crew", profile(leaver, "Ada"), NOW);
        service.joinGroup("Crew", profile(stayer, "Bob"), NOW + 1);

        Group live = service.findGroupOfPlayer(leaver).orElseThrow();
        List<UUID> capturedBefore = live.memberIds();
        assertSame(live, service.findGroup("Crew").orElseThrow());

        assertTrue(service.leaveGroup(leaver).isSuccess());

        // memberIds() hands back a detached copy, so a pre-leave capture still contains the leaver
        // (which is what lets a command resync the departing player's own client).
        assertEquals(List.of(leaver, stayer), capturedBefore);
        assertEquals(List.of(stayer), live.memberIds());
        assertEquals(1, live.size());
    }

    @Test
    void removeMemberOnlyAffectsTheNamedGroup() {
        GroupService service = new GroupService();
        UUID player = UUID.randomUUID();
        service.createGroup("Crew", NOW);
        service.createGroup("Other", NOW);
        service.joinGroup("Crew", profile(player, "Ada"), NOW);

        assertEquals(GroupOperationError.UNKNOWN_MEMBERSHIP, service.removeMember("Other", player).error());
        assertTrue(service.findGroupOfPlayer(player).isPresent());

        assertTrue(service.removeMember("crew", player).isSuccess());
        assertTrue(service.findGroupOfPlayer(player).isEmpty());
        assertTrue(service.findGroup("Crew").orElseThrow().isEmpty());
    }

    @Test
    void membersAndGroupsAreListedInDeterministicOrder() {
        GroupService service = new GroupService();
        service.createGroup("Zulu", NOW);
        service.createGroup("Alpha", NOW + 1);

        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID third = UUID.randomUUID();
        service.joinGroup("Zulu", profile(first, "One"), NOW);
        service.joinGroup("Zulu", profile(second, "Two"), NOW + 1);
        service.joinGroup("Zulu", profile(third, "Three"), NOW + 2);

        // Groups in creation order, members in join order, regardless of UUID ordering.
        assertEquals(List.of("Zulu", "Alpha"),
                service.listGroups().stream().map(group -> group.name().raw()).toList());
        assertEquals(List.of(first, second, third), service.findGroup("zulu").orElseThrow().memberIds());
    }

    @Test
    void profileRefreshUpdatesNameAndSkinWithoutChangingJoinOrder() {
        GroupService service = new GroupService();
        UUID player = UUID.randomUUID();
        service.createGroup("Crew", NOW);
        service.joinGroup("Crew", profile(player, "OldName"), NOW);

        assertTrue(service.updateMemberProfile(player, "NewName", "skin-value", "skin-sig", NOW + 5).isSuccess());

        GroupMember member = service.findGroup("Crew").orElseThrow().member(player).orElseThrow();
        assertEquals("NewName", member.profile().displayName());
        assertEquals("skin-value", member.profile().skinTextureValue().orElseThrow());
        assertEquals("skin-sig", member.profile().skinTextureSignature().orElseThrow());
        assertEquals(NOW, member.joinedAtEpochMillis(), "refreshing a profile must not re-stamp the join time");
    }

    @Test
    void profileRefreshWithoutSkinDataKeepsThePreviouslyCachedSkin() {
        GroupService service = new GroupService();
        UUID player = UUID.randomUUID();
        service.createGroup("Crew", NOW);
        service.joinGroup("Crew", MemberProfile.of(player, "Ada", NOW, "cached-value", "cached-sig"), NOW);

        assertTrue(service.updateMemberProfile(player, "Ada", null, null, NOW + 5).isSuccess());
        assertTrue(service.updateMemberProfile(player, "Ada", "  ", null, NOW + 6).isSuccess());

        MemberProfile refreshed = service.findGroup("Crew").orElseThrow().member(player).orElseThrow().profile();
        assertEquals("cached-value", refreshed.skinTextureValue().orElseThrow());
        assertEquals("cached-sig", refreshed.skinTextureSignature().orElseThrow());
    }

    @Test
    void profileRefreshFailsForAPlayerWithoutAGroup() {
        GroupService service = new GroupService();
        assertEquals(GroupOperationError.UNKNOWN_PLAYER,
                service.updateMemberProfile(UUID.randomUUID(), "Ada", null, null, NOW).error());
    }

    @Test
    void remainderRotationHandsExtraUnitsOutFairlyOverRepeatedSplits() {
        GroupService service = new GroupService();
        List<UUID> members = new ArrayList<>();
        service.createGroup("Crew", NOW);
        for (int i = 0; i < 3; i++) {
            UUID id = UUID.randomUUID();
            members.add(id);
            service.joinGroup("Crew", profile(id, "P" + i), NOW + i);
        }

        Map<UUID, Integer> extrasByMember = new HashMap<>();
        for (int split = 0; split < 9; split++) {
            List<UUID> recipients = service.nextRemainderRecipients("Crew", 1).value();
            assertEquals(1, recipients.size());
            extrasByMember.merge(recipients.get(0), 1, Integer::sum);
        }

        // Nine single-unit remainders across three members: perfectly even, never the same member.
        for (UUID member : members) {
            assertEquals(3, extrasByMember.get(member));
        }
    }

    @Test
    void remainderRotationIsEmptyForZeroRemaindersOrEmptyGroups() {
        GroupService service = new GroupService();
        service.createGroup("Empty", NOW);
        assertTrue(service.nextRemainderRecipients("Empty", 3).value().isEmpty());

        service.joinGroup("Empty", profile(UUID.randomUUID(), "Ada"), NOW);
        assertTrue(service.nextRemainderRecipients("Empty", 0).value().isEmpty());
        assertEquals(GroupOperationError.UNKNOWN_GROUP, service.nextRemainderRecipients("ghost", 1).error());
    }

    @Test
    void remainderRotationOverAnEligibleSubsetOnlyEverPicksFromThatSubset() {
        GroupService service = new GroupService();
        List<UUID> members = new ArrayList<>();
        service.createGroup("Crew", NOW);
        for (int i = 0; i < 4; i++) {
            UUID id = UUID.randomUUID();
            members.add(id);
            service.joinGroup("Crew", profile(id, "P" + i), NOW + i);
        }
        List<UUID> eligible = List.of(members.get(1), members.get(2));

        Map<UUID, Integer> extrasByMember = new HashMap<>();
        for (int split = 0; split < 6; split++) {
            for (UUID recipient : service.nextRemainderRecipients("Crew", eligible, 1).value()) {
                extrasByMember.merge(recipient, 1, Integer::sum);
            }
        }

        assertEquals(eligible.size(), extrasByMember.size(), "ineligible members must never receive a remainder");
        assertTrue(extrasByMember.keySet().containsAll(eligible));
        // Fair within the eligible subset, even though the cursor is shared with the whole group.
        assertEquals(3, extrasByMember.get(eligible.get(0)));
        assertEquals(3, extrasByMember.get(eligible.get(1)));
    }

    @Test
    void remainderRotationOverAnEmptyEligibleSubsetHandsOutNothing() {
        GroupService service = new GroupService();
        service.createGroup("Crew", NOW);
        service.joinGroup("Crew", profile(UUID.randomUUID(), "Ada"), NOW);

        assertTrue(service.nextRemainderRecipients("Crew", List.of(), 2).value().isEmpty());
    }

    @Test
    void remainderCursorIsNormalizedAfterMembershipShrinksBelowIt() {
        GroupService service = new GroupService();
        List<UUID> members = new ArrayList<>();
        service.createGroup("Crew", NOW);
        for (int i = 0; i < 3; i++) {
            UUID id = UUID.randomUUID();
            members.add(id);
            service.joinGroup("Crew", profile(id, "P" + i), NOW + i);
        }

        // Advances the cursor to 2, which is only valid while the group still has 3+ members.
        assertEquals(2, service.nextRemainderRecipients("Crew", 2).value().size());
        assertEquals(2, service.findGroup("Crew").orElseThrow().remainderRotationCursor());

        // Shrinking the group to a single member leaves the stored cursor (2) out of range.
        assertTrue(service.leaveGroup(members.get(1)).isSuccess());
        assertTrue(service.leaveGroup(members.get(2)).isSuccess());

        List<UUID> recipients = service.nextRemainderRecipients("Crew", 1).value();

        assertEquals(List.of(members.get(0)), recipients,
                "the out-of-range cursor must be normalized rather than throwing");
    }

    @Test
    void remainderCursorIsNormalizedForTheEligibleSubsetOverloadWhenMembersAreRemoved() {
        GroupService service = new GroupService();
        List<UUID> members = new ArrayList<>();
        service.createGroup("Crew", NOW);
        for (int i = 0; i < 3; i++) {
            UUID id = UUID.randomUUID();
            members.add(id);
            service.joinGroup("Crew", profile(id, "P" + i), NOW + i);
        }
        assertEquals(2, service.nextRemainderRecipients("Crew", 2).value().size());

        assertTrue(service.leaveGroup(members.get(1)).isSuccess());
        assertTrue(service.leaveGroup(members.get(2)).isSuccess());
        List<UUID> soleEligible = List.of(members.get(0));

        List<UUID> recipients = service.nextRemainderRecipients("Crew", soleEligible, 1).value();

        assertEquals(soleEligible, recipients,
                "the eligible-subset overload must also normalize an out-of-range cursor rather than throwing");
    }

    @Test
    void restoringAGroupWithACursorLargerThanItsFinalMemberCountStillSelectsRecipientsWithoutThrowing() {
        GroupService service = new GroupService();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();

        // A corrupted or hand-edited save can restore a cursor from when the group had more
        // members than it is being restored with here.
        service.restoreGroup("Crew", NOW, 5);
        assertTrue(service.restoreMember("Crew", profile(first, "Ada"), NOW).isSuccess());
        assertTrue(service.restoreMember("Crew", profile(second, "Bob"), NOW + 1).isSuccess());

        List<UUID> recipients = service.nextRemainderRecipients("Crew", 1).value();

        assertEquals(1, recipients.size());
        assertTrue(recipients.get(0).equals(first) || recipients.get(0).equals(second));
    }

    @Test
    void restoreRebuildsGroupsWithTheirOriginalTimestampsAndRotationState() {
        GroupService service = new GroupService();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();

        Group restored = service.restoreGroup("Crew", 4_242L, 1).value();
        assertTrue(service.restoreMember("Crew", profile(first, "Ada"), 10L).isSuccess());
        assertTrue(service.restoreMember("crew", profile(second, "Bob"), 20L).isSuccess());

        assertEquals(4_242L, restored.createdAtEpochMillis());
        assertEquals(1, restored.remainderRotationCursor());
        assertEquals(List.of(first, second), restored.memberIds());
        assertEquals(List.of(second), service.nextRemainderRecipients("Crew", 1).value(),
                "a restored cursor must keep the rotation where it left off");
    }

    @Test
    void restoreRefusesInconsistentSavedData() {
        GroupService service = new GroupService();
        UUID player = UUID.randomUUID();
        service.restoreGroup("Crew", NOW, 0);
        service.restoreGroup("Other", NOW, 0);
        service.restoreMember("Crew", profile(player, "Ada"), NOW);

        assertEquals(GroupOperationError.DUPLICATE_GROUP, service.restoreGroup("CREW", NOW, 0).error());
        assertEquals(GroupOperationError.UNKNOWN_GROUP,
                service.restoreMember("ghost", profile(UUID.randomUUID(), "Bob"), NOW).error());
        assertEquals(GroupOperationError.ALREADY_MEMBER,
                service.restoreMember("Crew", profile(player, "Ada"), NOW).error());
        assertEquals(GroupOperationError.MEMBER_OF_OTHER_GROUP,
                service.restoreMember("Other", profile(player, "Ada"), NOW).error());
        assertEquals(GroupOperationError.INVALID_NAME, service.restoreGroup("bad name", NOW, 0).error());
    }

    @Test
    void memberViewsAreUnmodifiableSnapshots() {
        GroupService service = new GroupService();
        service.createGroup("Crew", NOW);
        UUID player = UUID.randomUUID();
        service.joinGroup("Crew", profile(player, "Ada"), NOW);
        Group group = service.findGroup("Crew").orElseThrow();

        List<UUID> ids = group.memberIds();
        assertThrows(UnsupportedOperationException.class, () -> ids.add(UUID.randomUUID()));
        assertThrows(UnsupportedOperationException.class, () -> service.listGroups().clear());
        assertFalse(group.members().isEmpty());
    }
}
