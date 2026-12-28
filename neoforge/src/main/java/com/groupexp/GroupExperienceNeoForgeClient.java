package com.groupexp;

import com.groupexp.client.GroupExpClient;
import com.groupexp.client.command.NeoForgeGroupExpClientCommands;
import com.groupexp.client.hud.GroupHudRenderer;
import com.groupexp.networking.minecraft.GroupSyncPacket;
import com.groupexp.networking.minecraft.PrivateXpPacket;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.fml.loading.FMLPaths;

/**
 * Thin NeoForge client-only entry point: registers the shared group HUD, the two clientbound payload
 * handlers, the world-render hook that draws private XP, the {@code /groupExpClient effects
 * <on|off>} client command, and the connect/disconnect resets. All real logic lives in
 * {@link GroupExpClient}, {@link GroupHudRenderer}, and {@link NeoForgeGroupExpClientCommands},
 * shared with Fabric.
 * <p>
 * Only ever loaded/referenced from {@link GroupExperienceNeoForge} when running on the physical
 * client (see {@code net.neoforged.fml.loading.FMLEnvironment#getDist()}), so this class -- and the
 * client-only Minecraft classes it reaches -- is never touched on a dedicated server. That is also
 * why the payload <em>handlers</em> (and the client command) are registered here rather than
 * alongside the payload <em>types</em> in the common NeoForge networking class or the server
 * command tree in {@link GroupExperienceNeoForge}.
 * <p>
 * NeoForge's {@code PayloadRegistrar} runs handlers on the main thread by default, so the handlers
 * below can apply state and touch client objects directly.
 * <p>
 * Also supplies NeoForge's config directory for the client-only {@code showGroupEffects}
 * preference: since this class is only ever registered from {@code GroupExperienceNeoForge} when
 * {@code FMLEnvironment.getDist().isClient()}, {@code FMLPaths.CONFIGDIR} is never resolved for this
 * purpose on a dedicated server.
 */
public final class GroupExperienceNeoForgeClient {

    private GroupExperienceNeoForgeClient() {
    }

    /** Registers every client-only listener. Called once, from the client only. */
    public static void register(IEventBus modEventBus) {
        GroupExpClient.init(() -> FMLPaths.CONFIGDIR.get());

        modEventBus.addListener(GroupExperienceNeoForgeClient::onRegisterGuiLayers);
        modEventBus.addListener(GroupExperienceNeoForgeClient::onRegisterClientPayloadHandlers);

        NeoForge.EVENT_BUS.addListener(NeoForgeGroupExpClientCommands::onRegisterClientCommands);
        NeoForge.EVENT_BUS.addListener(GroupExperienceNeoForgeClient::onRenderLevelStage);
        NeoForge.EVENT_BUS.addListener(GroupExperienceNeoForgeClient::onLoggingIn);
        NeoForge.EVENT_BUS.addListener(GroupExperienceNeoForgeClient::onLoggingOut);
    }

    private static void onRegisterGuiLayers(RegisterGuiLayersEvent event) {
        event.registerAboveAll(Identifier.fromNamespaceAndPath(Constants.MOD_ID, "group_hud"), GroupHudRenderer::render);
    }

    private static void onRegisterClientPayloadHandlers(RegisterClientPayloadHandlersEvent event) {
        event.register(GroupSyncPacket.TYPE, (payload, context) -> GroupExpClient.handleGroupSync(payload));
        event.register(PrivateXpPacket.TYPE, (payload, context) -> GroupExpClient.handlePrivateXp(payload));
    }

    private static void onRenderLevelStage(RenderLevelStageEvent.AfterTranslucentParticles event) {
        GroupExpClient.renderWorld();
    }

    /**
     * A fresh connection restarts the server's per-recipient sequence numbering, so stale state
     * would make the store reject the incoming snapshot as out of order.
     */
    private static void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        GroupExpClient.resetClientState();
    }

    /** A closed connection must not leave another world's roster or private XP on screen. */
    private static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        GroupExpClient.resetClientState();
    }
}
