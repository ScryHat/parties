package com.groupexp.client.command;

import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;

/**
 * Thin Fabric registration for the shared {@link GroupExpClientCommands} core: registers
 * {@code /groupExpClient effects <on|off>} against Fabric's client-only Brigadier dispatcher,
 * whose commands run over {@link FabricClientCommandSource} rather than vanilla
 * {@code CommandSourceStack}. All actual command behavior lives in the common module.
 * <p>
 * Requires no permission and never touches {@code GroupCommands} or any server-side dispatcher:
 * this is registered exclusively through {@link ClientCommandRegistrationCallback}, which only
 * ever fires on the physical client, so a dedicated server never sees this command at all.
 */
public final class FabricGroupExpClientCommands {

    private FabricGroupExpClientCommands() {
    }

    /** Registers the {@code /groupExpClient} client command tree. Called once, from the client only. */
    public static void initialize() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) -> dispatcher.register(
                ClientCommands.literal(GroupExpClientCommands.COMMAND_NAME)
                        .then(ClientCommands.literal(GroupExpClientCommands.EFFECTS_SUBCOMMAND)
                                .then(ClientCommands.literal(GroupExpClientCommands.ON_ARGUMENT)
                                        .executes(context -> GroupExpClientCommands.effectsOn(feedback(context.getSource()))))
                                .then(ClientCommands.literal(GroupExpClientCommands.OFF_ARGUMENT)
                                        .executes(context -> GroupExpClientCommands.effectsOff(feedback(context.getSource())))))));
    }

    private static GroupExpClientCommands.Feedback feedback(FabricClientCommandSource source) {
        return new GroupExpClientCommands.Feedback() {
            @Override
            public void success(Component message) {
                source.sendFeedback(message);
            }

            @Override
            public void failure(Component message) {
                source.sendError(message);
            }
        };
    }
}
