package com.groupexp;

import com.groupexp.command.FabricGroupCommands;
import com.groupexp.networking.FabricGroupExpNetworking;
import com.groupexp.server.GroupExpRuntime;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;

/**
 * Thin Fabric entry point: it supplies Fabric's config directory, registers this mod's payload
 * types, and forwards Fabric's lifecycle, player, and tick events to the shared
 * {@link GroupExpRuntime}. Every behavioral decision lives in the common module, so the NeoForge
 * entry point can mirror this file event-for-event.
 * <p>
 * Configuration is read here, during initialization: an invalid config throws out of
 * {@link GroupExperienceMod#init} and aborts startup loudly instead of silently falling back to
 * defaults.
 * <p>
 * Nothing here touches client-only classes, so a dedicated server never loads any.
 */
public final class GroupExperienceFabric implements ModInitializer {

    @Override
    public void onInitialize() {
        GroupExperienceMod.init(() -> FabricLoader.getInstance().getConfigDir());
        FabricGroupExpNetworking.registerPayloads();
        FabricGroupCommands.initialize();

        ServerLifecycleEvents.SERVER_STARTED.register(GroupExperienceFabric::startRuntime);
        ServerLifecycleEvents.SERVER_STOPPING.register(GroupExperienceFabric::stopRuntime);
        ServerLifecycleEvents.BEFORE_SAVE.register((server, flush, force) -> withRuntime(server, GroupExpRuntime::flush));

        ServerPlayerEvents.JOIN.register(player -> withRuntime(player.level().getServer(),
                runtime -> runtime.onPlayerJoin(player)));
        ServerPlayerEvents.LEAVE.register(player -> withRuntime(player.level().getServer(),
                runtime -> runtime.onPlayerLeave(player)));
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) ->
                withRuntime(newPlayer.level().getServer(), runtime -> runtime.onPlayerRespawn(newPlayer)));
        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) ->
                withRuntime(player.level().getServer(), runtime -> runtime.onPlayerChangedDimension(player)));

        ServerTickEvents.END_SERVER_TICK.register(server -> withRuntime(server, GroupExpRuntime::tick));
    }

    private static void startRuntime(MinecraftServer server) {
        GroupExpRuntime.start(
                server,
                GroupExperienceMod.config(),
                FabricGroupExpNetworking.groupSyncTransport(server),
                FabricGroupExpNetworking.privateXpTransport(server));
    }

    private static void stopRuntime(MinecraftServer server) {
        withRuntime(server, GroupExpRuntime::stop);
    }

    /**
     * Runs {@code action} only when this server actually has a runtime, so an event that fires
     * before {@code SERVER_STARTED} or after {@code SERVER_STOPPING} is a harmless no-op.
     */
    private static void withRuntime(MinecraftServer server, java.util.function.Consumer<GroupExpRuntime> action) {
        if (server == null) {
            return;
        }
        GroupExpRuntime runtime = GroupExpRuntime.of(server);
        if (runtime != null) {
            action.accept(runtime);
        }
    }
}
