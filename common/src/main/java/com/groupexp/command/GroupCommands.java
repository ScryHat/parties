package com.groupexp.command;

import com.groupexp.group.Group;
import com.groupexp.group.GroupOperationError;
import com.groupexp.group.GroupOperationResult;
import com.groupexp.group.MemberProfile;
import com.groupexp.persistence.group.GroupRepository;
import com.groupexp.server.GroupExpServerContext;
import com.groupexp.server.GroupExpServers;
import com.groupexp.server.MemberProfiles;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.GameProfileArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.NameAndId;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * The operator-only {@code /groupExp} Brigadier command tree, shared unchanged by every loader:
 * <ul>
 *     <li>{@code /groupExp groupCreate <group-name>} creates a new, empty, persistent group</li>
 *     <li>{@code /groupExp groupDelete <group-name>} permanently deletes an existing group</li>
 *     <li>{@code /groupExp groupJoin <group-name> <player>} adds a player to an existing group</li>
 *     <li>{@code /groupExp groupLeave <player>} removes a player from whichever group they
 *     currently belong to, leaving the group itself intact even if now empty</li>
 * </ul>
 * Every subcommand requires the standard operator permission ({@link Commands#LEVEL_GAMEMASTERS},
 * the same level vanilla and this mod family use for other cheat-like admin commands) and mutates
 * state exclusively through this server's {@link GroupRepository}, reached via
 * {@link GroupExpServers#find(MinecraftServer)} (never {@link GroupExpServers#contextFor(MinecraftServer)},
 * which would silently create and bind a throwaway, never-persisted context for a server whose
 * runtime has not started yet), so dirty-tracking for a future persistence adapter stays correct.
 * If the runtime genuinely has not started -- or has already stopped -- every subcommand fails
 * clearly instead of mutating anything. Any player whose membership could have changed is resynced
 * to clients via {@link GroupExpServerContext#notifyMembershipChanged(Iterable)}, which itself only
 * ever reaches clients through the shared, injectable {@code GroupSyncCoordinator} seam -- never by
 * talking to loader networking directly.
 * <p>
 * The {@code <player>} argument accepts anything {@link GameProfileArgument} does: an exact name or
 * UUID (resolved, if necessary, via the server's known/offline profile cache so a currently
 * disconnected player can still be targeted) or an entity selector matching connected players. Each
 * resolved player is processed independently so a selector matching several players reports one
 * outcome per player.
 */
public final class GroupCommands {

    private static final String GROUP_NAME_ARGUMENT = "group-name";
    private static final String PLAYER_ARGUMENT = "player";

    /** Thrown by every subcommand when this server's runtime has not started (or already stopped). */
    private static final SimpleCommandExceptionType RUNTIME_NOT_READY =
            new SimpleCommandExceptionType(Component.literal("Group Experience is not ready on this server"));

    private GroupCommands() {
    }

    /** Registers the full {@code /groupExp} command tree on {@code dispatcher}. */
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(
                Commands.literal("groupExp")
                        .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .then(Commands.literal("groupCreate")
                                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                                .then(Commands.argument(GROUP_NAME_ARGUMENT, StringArgumentType.word())
                                        .executes(GroupCommands::groupCreate)))
                        .then(Commands.literal("groupDelete")
                                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                                .then(Commands.argument(GROUP_NAME_ARGUMENT, StringArgumentType.word())
                                        .suggests(GroupCommands::suggestExistingGroups)
                                        .executes(GroupCommands::groupDelete)))
                        .then(Commands.literal("groupJoin")
                                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                                .then(Commands.argument(GROUP_NAME_ARGUMENT, StringArgumentType.word())
                                        .suggests(GroupCommands::suggestExistingGroups)
                                        .then(Commands.argument(PLAYER_ARGUMENT, GameProfileArgument.gameProfile())
                                                .executes(GroupCommands::groupJoin))))
                        .then(Commands.literal("groupLeave")
                                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                                .then(Commands.argument(PLAYER_ARGUMENT, GameProfileArgument.gameProfile())
                                        .executes(GroupCommands::groupLeave)))
        );
    }

    private static int groupCreate(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        String rawGroupName = StringArgumentType.getString(context, GROUP_NAME_ARGUMENT);
        GroupRepository repository = repository(source);

        GroupOperationResult<Group> result = repository.createGroup(rawGroupName, System.currentTimeMillis());
        if (result.isFailure()) {
            source.sendFailure(Component.literal(result.message()));
            return 0;
        }

        String createdName = result.value().name().raw();
        source.sendSuccess(() -> Component.translatable("commands.groupexp.groupcreate.success", createdName), true);
        return 1;
    }

    private static int groupDelete(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        String rawGroupName = StringArgumentType.getString(context, GROUP_NAME_ARGUMENT);
        GroupRepository repository = repository(source);

        // Looked up only to enrich the success message (member count); deletion itself re-validates
        // the name and re-locates the group, so this read has no bearing on the mutation's outcome.
        Optional<Group> priorGroup = repository.findGroup(rawGroupName);
        GroupOperationResult<Void> result = repository.deleteGroup(rawGroupName);
        if (result.isFailure()) {
            source.sendFailure(Component.literal(result.message()));
            return 0;
        }

        String deletedName = priorGroup.map(group -> group.name().raw()).orElse(rawGroupName);
        int memberCount = priorGroup.map(Group::size).orElse(0);
        source.sendSuccess(
                () -> Component.translatable("commands.groupexp.groupdelete.success", deletedName, memberCount),
                true);
        return 1;
    }

    private static int groupJoin(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        String rawGroupName = StringArgumentType.getString(context, GROUP_NAME_ARGUMENT);
        Collection<NameAndId> targets = GameProfileArgument.getGameProfiles(context, PLAYER_ARGUMENT);
        MinecraftServer server = source.getServer();
        GroupExpServerContext serverContext = requireRuntime(GroupExpServers.find(server));
        GroupRepository repository = serverContext.repository();

        int successCount = 0;
        for (NameAndId target : targets) {
            long now = System.currentTimeMillis();
            MemberProfile profile = MemberProfiles.resolve(server, target, now);
            GroupOperationResult<Group> result = repository.joinGroup(rawGroupName, profile, now);
            if (result.isFailure()) {
                source.sendFailure(Component.literal(playerFacingMessage(result, target)));
                if (result.error() == GroupOperationError.INVALID_NAME
                        || result.error() == GroupOperationError.UNKNOWN_GROUP) {
                    // The group itself is the problem, not this particular player: every remaining
                    // target would fail identically, so stop instead of repeating the same message.
                    break;
                }
                continue;
            }

            successCount++;
            Group group = result.value();
            serverContext.notifyMembershipChanged(group.memberIds());
            String playerName = target.name();
            String groupName = group.name().raw();
            source.sendSuccess(
                    () -> Component.translatable("commands.groupexp.groupjoin.success", playerName, groupName),
                    true);
        }
        return successCount;
    }

    private static int groupLeave(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        Collection<NameAndId> targets = GameProfileArgument.getGameProfiles(context, PLAYER_ARGUMENT);
        GroupExpServerContext serverContext = requireRuntime(GroupExpServers.find(source.getServer()));
        GroupRepository repository = serverContext.repository();

        int successCount = 0;
        for (NameAndId target : targets) {
            // Captured before the mutation: leaveGroup() mutates the very Group instance
            // findGroupOfPlayer() hands back, so the group name, the pre-leave member list (which
            // must still contain the leaver, so their own client is resynced to "no group") and the
            // pre-leave member count are only observable now.
            LeaveContext leaveContext = captureLeaveContext(repository, target.id(), rawFallbackName(target));
            GroupOperationResult<Void> result = repository.leaveGroup(target.id());
            if (result.isFailure()) {
                source.sendFailure(Component.literal(playerFacingMessage(result, target)));
                continue;
            }

            successCount++;
            serverContext.notifyMembershipChanged(leaveContext.affectedMemberIds());
            String playerName = target.name();
            String groupName = leaveContext.groupName();
            int remainingMembers = leaveContext.remainingMembers();
            if (remainingMembers <= 0) {
                source.sendSuccess(
                        () -> Component.translatable("commands.groupexp.groupleave.success_empty", playerName,
                                groupName),
                        true);
            } else {
                source.sendSuccess(
                        () -> Component.translatable("commands.groupexp.groupleave.success", playerName, groupName,
                                remainingMembers),
                        true);
            }
        }
        return successCount;
    }

    private static String rawFallbackName(NameAndId target) {
        // leaveGroup() failing with UNKNOWN_PLAYER after the captured context was empty already
        // produced a sendFailure() above and skipped that branch entirely, so in practice the
        // player's group is always known here; this only guards against that ever being violated.
        return target.name();
    }

    /**
     * Snapshots everything about {@code playerId}'s current membership that
     * {@link GroupRepository#leaveGroup(UUID)} is about to destroy.
     *
     * @param fallbackGroupName reported as the group name if the player belongs to no group (in
     *                          which case the subsequent leave fails and this is never shown)
     */
    static LeaveContext captureLeaveContext(GroupRepository repository, UUID playerId, String fallbackGroupName) {
        Optional<Group> priorGroup = repository.findGroupOfPlayer(playerId);
        if (priorGroup.isEmpty()) {
            return new LeaveContext(fallbackGroupName, List.of(), 0);
        }
        Group group = priorGroup.get();
        // memberIds() is already a detached copy, so it keeps listing the leaver after the removal.
        return new LeaveContext(group.name().raw(), group.memberIds(), group.size());
    }

    /**
     * A pre-leave snapshot of a player's membership.
     *
     * @param groupName         the group's display name at the time of capture
     * @param affectedMemberIds every member that must be resynced afterwards, <em>including</em>
     *                          the leaving player themself
     * @param priorMemberCount  how many members the group had before the leave
     */
    record LeaveContext(String groupName, List<UUID> affectedMemberIds, int priorMemberCount) {

        /** @return how many members remain in the group once the captured player has left */
        int remainingMembers() {
            return Math.max(0, priorMemberCount - 1);
        }
    }

    private static CompletableFuture<Suggestions> suggestExistingGroups(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) throws CommandSyntaxException {
        GroupRepository repository = repository(context.getSource());
        return SharedSuggestionProvider.suggest(
                repository.listGroups().stream().map(group -> group.name().raw()), builder);
    }

    private static GroupRepository repository(CommandSourceStack source) throws CommandSyntaxException {
        return requireRuntime(GroupExpServers.find(source.getServer())).repository();
    }

    /**
     * @return {@code context}, unwrapped
     * @throws CommandSyntaxException if this server's runtime has not started yet (or has already
     * stopped), so every subcommand fails clearly instead of falling back to
     * {@link GroupExpServers#contextFor(MinecraftServer)}, which would otherwise silently create
     * and bind an empty, never-persisted context -- mutating shared server-keyed state as a side
     * effect of a command that should have simply failed
     */
    static GroupExpServerContext requireRuntime(Optional<GroupExpServerContext> context) throws CommandSyntaxException {
        return context.orElseThrow(RUNTIME_NOT_READY::create);
    }

    /**
     * Builds a command-failure message for {@code target}, substituting their display name for
     * their raw UUID wherever {@code result}'s message names them (e.g. "Player &lt;uuid&gt; is
     * already a member of ..."), so operators see who a failure is about at a glance. The
     * underlying {@link GroupOperationResult} and {@link com.groupexp.group.GroupService} remain
     * entirely UUID-authoritative -- this only rewrites the one-off, human-readable string shown
     * back to the command's caller, and is a no-op for messages (such as an unknown or invalid
     * group name) that never mentioned the player's UUID in the first place.
     */
    static String playerFacingMessage(GroupOperationResult<?> result, NameAndId target) {
        return result.message().replace(target.id().toString(), target.name());
    }
}
