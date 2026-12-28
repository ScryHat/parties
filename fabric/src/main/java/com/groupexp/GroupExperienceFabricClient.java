package com.groupexp;

import com.groupexp.client.GroupExpClient;
import com.groupexp.client.command.FabricGroupExpClientCommands;
import com.groupexp.client.hud.GroupHudRenderer;
import com.groupexp.networking.minecraft.GroupSyncPacket;
import com.groupexp.networking.minecraft.PrivateXpPacket;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.Identifier;

/**
 * Thin Fabric client entry point: registers the shared group HUD, the two clientbound payload
 * receivers, the world-render hook that draws private XP, the {@code /groupExpClient effects
 * <on|off>} client command, and the connect/disconnect resets. All real logic lives in
 * {@link GroupExpClient}, {@link GroupHudRenderer}, and {@link FabricGroupExpClientCommands},
 * shared with NeoForge.
 * <p>
 * Fabric dispatches play payload handlers on the render thread, so the receivers below can apply
 * state and touch client objects directly without any extra scheduling.
 * <p>
 * Also supplies Fabric's config directory for the client-only {@code showGroupEffects} preference:
 * since {@link ClientModInitializer} is only ever loaded on the physical client, this never runs --
 * and {@code FabricLoader.getConfigDir()} is never called for this purpose -- on a dedicated server.
 */
public final class GroupExperienceFabricClient implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        GroupExpClient.init(() -> FabricLoader.getInstance().getConfigDir());
        FabricGroupExpClientCommands.initialize();

        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(Constants.MOD_ID, "group_hud"),
                GroupHudRenderer::render);

        ClientPlayNetworking.registerGlobalReceiver(GroupSyncPacket.TYPE,
                (payload, context) -> GroupExpClient.handleGroupSync(payload));
        ClientPlayNetworking.registerGlobalReceiver(PrivateXpPacket.TYPE,
                (payload, context) -> GroupExpClient.handlePrivateXp(payload));

        // A fresh connection restarts the server's per-recipient sequence numbering, and a closed one
        // must not leave another world's roster on screen.
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> GroupExpClient.resetClientState());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> GroupExpClient.resetClientState());

        LevelRenderEvents.END_MAIN.register(context -> GroupExpClient.renderWorld());
    }
}
