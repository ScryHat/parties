package com.groupexp.command;

import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;

/**
 * Thin Fabric registration for the shared {@link GroupCommands} tree. All actual command logic
 * lives in the common module; this class only bridges to Fabric's command registration event.
 */
public final class FabricGroupCommands {

    private FabricGroupCommands() {
    }

    public static void initialize() {
        CommandRegistrationCallback.EVENT.register(
                (dispatcher, buildContext, selection) -> GroupCommands.register(dispatcher)
        );
    }
}
