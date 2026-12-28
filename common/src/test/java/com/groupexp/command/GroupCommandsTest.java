package com.groupexp.command;

import com.groupexp.command.GroupCommands.LeaveContext;
import com.groupexp.group.GroupOperationError;
import com.groupexp.group.GroupOperationResult;
import com.groupexp.group.MemberProfile;
import com.groupexp.persistence.group.GroupRepository;
import com.groupexp.server.GroupExpServerContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.server.players.NameAndId;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression coverage for {@code GroupCommands}' supporting logic: {@code /groupExp groupLeave}'s
 * bookkeeping ({@code leaveGroup} mutates the very {@code Group} instance the repository hands
 * back, so everything the command reports and resyncs has to be captured <em>before</em> the
 * mutation -- in particular the departing player themself, whose own client must be told they no
 * longer belong to a group), the pre-runtime guard every subcommand relies on to fail clearly
 * instead of mutating a throwaway context, and the player-name substitution applied to failure
 * messages before they reach an operator.
 */
class GroupCommandsTest {

    private static final long NOW = 1_000L;

    private static MemberProfile profile(UUID id, String name) {
        return MemberProfile.of(id, name, NOW);
    }

    @Test
    void theCapturedContextStillIncludesTheDepartingPlayerAfterTheLeave() {
        GroupRepository repository = new GroupRepository();
        UUID leaver = UUID.randomUUID();
        UUID stayer = UUID.randomUUID();
        repository.createGroup("Crew", NOW);
        repository.joinGroup("Crew", profile(leaver, "Ada"), NOW);
        repository.joinGroup("Crew", profile(stayer, "Bob"), NOW + 1);

        LeaveContext context = GroupCommands.captureLeaveContext(repository, leaver, "fallback");
        assertTrue(repository.leaveGroup(leaver).isSuccess());

        assertEquals("Crew", context.groupName());
        assertEquals(List.of(leaver, stayer), context.affectedMemberIds(),
                "the leaver must still be resynced so their own HUD clears");
        assertEquals(1, context.remainingMembers());
    }

    @Test
    void groupNameIsReportedWithItsOriginalCasingRegardlessOfHowItWasTyped() {
        GroupRepository repository = new GroupRepository();
        UUID leaver = UUID.randomUUID();
        repository.createGroup("MiXeD_Crew", NOW);
        repository.joinGroup("mixed_crew", profile(leaver, "Ada"), NOW);

        LeaveContext context = GroupCommands.captureLeaveContext(repository, leaver, "fallback");

        assertEquals("MiXeD_Crew", context.groupName());
    }

    @Test
    void theLastMemberLeavingReportsAnEmptyGroupRatherThanANegativeCount() {
        GroupRepository repository = new GroupRepository();
        UUID leaver = UUID.randomUUID();
        repository.createGroup("Solo", NOW);
        repository.joinGroup("Solo", profile(leaver, "Ada"), NOW);

        LeaveContext context = GroupCommands.captureLeaveContext(repository, leaver, "fallback");
        assertTrue(repository.leaveGroup(leaver).isSuccess());

        assertEquals(0, context.remainingMembers());
        assertEquals(List.of(leaver), context.affectedMemberIds());
        // The group itself survives being emptied and stays addressable.
        assertTrue(repository.findGroup("Solo").isPresent());
    }

    @Test
    void aPlayerWithoutAGroupProducesAnEmptyContextAndTheCallerFallbackName() {
        GroupRepository repository = new GroupRepository();

        LeaveContext context = GroupCommands.captureLeaveContext(repository, UUID.randomUUID(), "Ada");

        assertEquals("Ada", context.groupName());
        assertTrue(context.affectedMemberIds().isEmpty());
        assertEquals(0, context.remainingMembers());
    }

    @Test
    void requireRuntimeFailsClearlyWhenNoRuntimeHasBoundAContextYet() {
        CommandSyntaxException thrown =
                assertThrows(CommandSyntaxException.class, () -> GroupCommands.requireRuntime(Optional.empty()));

        assertEquals("Group Experience is not ready on this server", thrown.getRawMessage().getString());
    }

    @Test
    void requireRuntimeReturnsTheBoundContextUnchangedWithoutMutatingAnything() throws CommandSyntaxException {
        GroupExpServerContext context = new GroupExpServerContext();

        assertSame(context, GroupCommands.requireRuntime(Optional.of(context)));
    }

    @Test
    void playerFacingMessageReplacesARawUuidWithTheKnownDisplayName() {
        UUID playerId = UUID.randomUUID();
        NameAndId target = new NameAndId(playerId, "Ada");
        GroupOperationResult<Void> result = GroupOperationResult.failure(
                GroupOperationError.ALREADY_MEMBER, "Player " + playerId + " is already a member of 'Crew'");

        String message = GroupCommands.playerFacingMessage(result, target);

        assertEquals("Player Ada is already a member of 'Crew'", message);
    }

    @Test
    void playerFacingMessageLeavesGroupNameFailuresUnchanged() {
        NameAndId target = new NameAndId(UUID.randomUUID(), "Ada");
        GroupOperationResult<Void> result =
                GroupOperationResult.failure(GroupOperationError.UNKNOWN_GROUP, "No group named 'ghost' exists");

        String message = GroupCommands.playerFacingMessage(result, target);

        assertEquals("No group named 'ghost' exists", message);
    }
}
