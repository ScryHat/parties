package com.groupexp;

import com.groupexp.command.GroupCommands;
import com.groupexp.networking.NeoForgeGroupExpNetworking;
import com.groupexp.server.GroupExpRuntime;
import com.groupexp.server.MobExperienceHook;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingExperienceDropEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.function.Consumer;

/**
 * Thin NeoForge entry point: it supplies NeoForge's config directory, registers this mod's payload
 * types, and forwards NeoForge's lifecycle, player, tick, and experience events to the shared
 * {@link GroupExpRuntime}. It deliberately mirrors {@code GroupExperienceFabric} event-for-event, so
 * both loaders produce identical behavior from one common implementation.
 * <p>
 * Configuration is read here, during construction: an invalid config throws out of
 * {@link GroupExperienceMod#init} and aborts startup loudly instead of silently falling back to
 * defaults.
 * <p>
 * Client-only wiring is guarded behind {@link FMLEnvironment#getDist()} so
 * {@link GroupExperienceNeoForgeClient} -- and the client-only classes it references -- is never
 * loaded on a dedicated server.
 */
public final class GroupExperienceNeoForge {

    public GroupExperienceNeoForge(IEventBus eventBus) {
        GroupExperienceMod.init(() -> FMLPaths.CONFIGDIR.get());

        eventBus.addListener(NeoForgeGroupExpNetworking::registerPayloads);

        NeoForge.EVENT_BUS.addListener(GroupExperienceNeoForge::registerCommands);
        NeoForge.EVENT_BUS.addListener(GroupExperienceNeoForge::onServerStarted);
        NeoForge.EVENT_BUS.addListener(GroupExperienceNeoForge::onServerStopping);
        NeoForge.EVENT_BUS.addListener(GroupExperienceNeoForge::onServerTick);
        NeoForge.EVENT_BUS.addListener(GroupExperienceNeoForge::onPlayerLoggedIn);
        NeoForge.EVENT_BUS.addListener(GroupExperienceNeoForge::onPlayerLoggedOut);
        NeoForge.EVENT_BUS.addListener(GroupExperienceNeoForge::onPlayerRespawn);
        NeoForge.EVENT_BUS.addListener(GroupExperienceNeoForge::onPlayerChangedDimension);
        // LOWEST so every other mod has already adjusted the reward: what this listener sees is the
        // final amount that would otherwise spawn. Cancelled events are not delivered here, so a mod
        // that suppressed the drop entirely keeps that behavior.
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, LivingExperienceDropEvent.class,
                GroupExperienceNeoForge::onLivingExperienceDrop);
        NeoForge.EVENT_BUS.addListener(GroupExperienceNeoForge::onLevelSave);

        if (FMLEnvironment.getDist().isClient()) {
            GroupExperienceNeoForgeClient.register(eventBus);
        }
    }

    private static void registerCommands(RegisterCommandsEvent event) {
        GroupCommands.register(event.getDispatcher());
    }

    private static void onServerStarted(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        GroupExpRuntime.start(
                server,
                GroupExperienceMod.config(),
                NeoForgeGroupExpNetworking.groupSyncTransport(server),
                NeoForgeGroupExpNetworking.privateXpTransport(server));
    }

    private static void onServerStopping(ServerStoppingEvent event) {
        withRuntime(event.getServer(), GroupExpRuntime::stop);
    }

    private static void onServerTick(ServerTickEvent.Post event) {
        withRuntime(event.getServer(), GroupExpRuntime::tick);
    }

    /**
     * Mirrors Fabric's {@code ServerLifecycleEvents.BEFORE_SAVE}: hand vanilla any pending state
     * just before it writes, so a save never misses changes made since the last periodic flush.
     */
    private static void onLevelSave(LevelEvent.Save event) {
        if (event.getLevel() instanceof ServerLevel level) {
            withRuntime(level.getServer(), GroupExpRuntime::flush);
        }
    }

    private static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        withPlayerRuntime(event.getEntity(), (runtime, player) -> runtime.onPlayerJoin(player));
    }

    private static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        withPlayerRuntime(event.getEntity(), (runtime, player) -> runtime.onPlayerLeave(player));
    }

    private static void onPlayerRespawn(PlayerEvent.PlayerRespawnEvent event) {
        withPlayerRuntime(event.getEntity(), (runtime, player) -> runtime.onPlayerRespawn(player));
    }

    private static void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        withPlayerRuntime(event.getEntity(), (runtime, player) -> runtime.onPlayerChangedDimension(player));
    }

    /**
     * NeoForge's experience event already carries the <em>final</em> amount (after vanilla's
     * enchantment processing and after every other mod's listener), which is exactly the point this
     * mod must intercept -- so no mixin is needed here, unlike on Fabric.
     * <p>
     * Cancelling suppresses the public orb entirely, and is only done once every private allocation
     * for the split actually exists; otherwise the event is left untouched and vanilla proceeds.
     */
    private static void onLivingExperienceDrop(LivingExperienceDropEvent event) {
        LivingEntity mob = event.getEntity();
        if (!(mob.level() instanceof ServerLevel level)) {
            return;
        }
        Vec3 origin = mob.position();
        if (MobExperienceHook.interceptMobDeathExperience(
                mob, level, origin.x(), origin.y(), origin.z(), event.getDroppedExperience())) {
            event.setCanceled(true);
        }
    }

    /**
     * Runs {@code action} only when this server actually has a runtime, so an event that fires
     * before {@code ServerStartedEvent} or after {@code ServerStoppingEvent} is a harmless no-op.
     */
    private static void withRuntime(MinecraftServer server, Consumer<GroupExpRuntime> action) {
        if (server == null) {
            return;
        }
        GroupExpRuntime runtime = GroupExpRuntime.of(server);
        if (runtime != null) {
            action.accept(runtime);
        }
    }

    private static void withPlayerRuntime(net.minecraft.world.entity.player.Player player, PlayerAction action) {
        if (!(player instanceof ServerPlayer serverPlayer) || !(serverPlayer.level() instanceof ServerLevel level)) {
            return;
        }
        withRuntime(level.getServer(), runtime -> action.accept(runtime, serverPlayer));
    }

    @FunctionalInterface
    private interface PlayerAction {
        void accept(GroupExpRuntime runtime, ServerPlayer player);
    }
}
