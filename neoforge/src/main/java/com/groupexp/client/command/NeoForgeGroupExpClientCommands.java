package com.groupexp.client.command;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;

/**
 * Thin NeoForge registration for the shared {@link GroupExpClientCommands} core: registers
 * {@code /groupExpClient effects <on|off>} against NeoForge's client-only Brigadier dispatcher.
 * All actual command behavior lives in the common module.
 * <p>
 * Unlike Fabric, NeoForge's {@link RegisterClientCommandsEvent} still hands out a
 * {@code CommandDispatcher<CommandSourceStack>} -- the same source type the operator-only
 * {@code /groupExp} tree uses -- but this command intentionally never requires a permission level
 * and is registered from client-only code
 * ({@code GroupExperienceNeoForgeClient#register(IEventBus)}, only ever invoked when
 * {@code FMLEnvironment.getDist().isClient()}), so a dedicated server never sees it.
 */
public final class NeoForgeGroupExpClientCommands {

    private NeoForgeGroupExpClientCommands() {
    }

    /** Handles {@link RegisterClientCommandsEvent}, registering the {@code /groupExpClient} tree. */
    public static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(
                Commands.literal(GroupExpClientCommands.COMMAND_NAME)
                        .then(Commands.literal(GroupExpClientCommands.EFFECTS_SUBCOMMAND)
                                .then(Commands.literal(GroupExpClientCommands.ON_ARGUMENT)
                                        .executes(context -> GroupExpClientCommands.effectsOn(feedback(context.getSource()))))
                                .then(Commands.literal(GroupExpClientCommands.OFF_ARGUMENT)
                                        .executes(context -> GroupExpClientCommands.effectsOff(feedback(context.getSource()))))));
    }

    private static GroupExpClientCommands.Feedback feedback(CommandSourceStack source) {
        return new GroupExpClientCommands.Feedback() {
            @Override
            public void success(Component message) {
                source.sendSuccess(() -> message, false);
            }

            @Override
            public void failure(Component message) {
                source.sendFailure(message);
            }
        };
    }
}
