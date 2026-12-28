package com.groupexp.networking;

import com.groupexp.Constants;
import com.groupexp.networking.minecraft.GroupSyncPacket;
import com.groupexp.networking.minecraft.PrivateXpPacket;
import com.groupexp.networking.privatexp.PrivateXpPayload;
import com.groupexp.networking.privatexp.PrivateXpTransport;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.Objects;
import java.util.UUID;

/**
 * NeoForge's implementation of the two loader-neutral transport seams, plus the one-time
 * registration of this mod's versioned custom payload types.
 * <p>
 * Both transports resolve the recipient by UUID and use {@link PacketDistributor#sendToPlayer} for
 * that player alone -- never a broadcast or dimension/nearby distributor -- which is what keeps a
 * group snapshot scoped to its own group and a private XP visual scoped to its owner. A recipient
 * who is offline, or whose client did not negotiate our (optional) channel, is silently skipped.
 * <p>
 * Payloads are registered <em>without</em> a client handler here; the handlers are attached
 * separately from the client-only entry point, so a dedicated server never references a client
 * class. The registrar is also marked {@link PayloadRegistrar#optional()} so a client without this
 * mod can still connect -- it simply never negotiates the channel and is skipped above.
 */
public final class NeoForgeGroupExpNetworking {

    /** Network protocol version, independent of the mod version; bump on incompatible changes. */
    private static final String PROTOCOL_VERSION = "1";

    private NeoForgeGroupExpNetworking() {
    }

    /** Mod-bus listener that registers both clientbound payload types. */
    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(PROTOCOL_VERSION).optional();
        registrar.playToClient(GroupSyncPacket.TYPE, GroupSyncPacket.STREAM_CODEC);
        registrar.playToClient(PrivateXpPacket.TYPE, PrivateXpPacket.STREAM_CODEC);
        Constants.LOG.debug("Registered Group Experience payloads (protocol {})", PROTOCOL_VERSION);
    }

    /** @return a {@link GroupSyncTransport} that sends only to the addressed player on {@code server} */
    public static GroupSyncTransport groupSyncTransport(MinecraftServer server) {
        Objects.requireNonNull(server, "server");
        return (playerId, payload) -> {
            ServerPlayer player = recipient(server, playerId, GroupSyncPacket.TYPE);
            if (player != null) {
                PacketDistributor.sendToPlayer(player, GroupSyncPacket.of(payload));
            }
        };
    }

    /** @return a {@link PrivateXpTransport} that sends only to the addressed owner on {@code server} */
    public static PrivateXpTransport privateXpTransport(MinecraftServer server) {
        Objects.requireNonNull(server, "server");
        return new PrivateXpTransport() {
            @Override
            public void sendToPlayer(UUID playerId, PrivateXpPayload payload) {
                ServerPlayer player = recipient(server, playerId, PrivateXpPacket.TYPE);
                if (player != null) {
                    PacketDistributor.sendToPlayer(player, PrivateXpPacket.of(payload));
                }
            }
        };
    }

    private static ServerPlayer recipient(MinecraftServer server, UUID playerId, CustomPacketPayload.Type<?> type) {
        ServerPlayer player = server.getPlayerList().getPlayer(playerId);
        if (player == null || player.connection == null || !player.connection.hasChannel(type)) {
            return null;
        }
        return player;
    }
}
