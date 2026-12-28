package com.groupexp.networking;

import com.groupexp.networking.minecraft.GroupSyncPacket;
import com.groupexp.networking.minecraft.PrivateXpPacket;
import com.groupexp.networking.privatexp.PrivateXpPayload;
import com.groupexp.networking.privatexp.PrivateXpTransport;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.Objects;
import java.util.UUID;

/**
 * Fabric's implementation of the two loader-neutral transport seams, plus the one-time registration
 * of this mod's versioned custom payload types.
 * <p>
 * Both transports resolve the recipient by UUID and send to that player alone -- never a broadcast,
 * never a nearby-players distributor -- which is what keeps a group snapshot scoped to its own group
 * and a private XP visual scoped to its owner. A recipient who is offline, or whose client did not
 * negotiate our channel (no mod installed), is silently skipped rather than erroring.
 */
public final class FabricGroupExpNetworking {

    private FabricGroupExpNetworking() {
    }

    /**
     * Registers the clientbound payload types. Must run during mod initialization on <em>both</em>
     * sides, before any receiver is registered, and is therefore called from the common (non-client)
     * initializer.
     */
    public static void registerPayloads() {
        PayloadTypeRegistry.clientboundPlay().register(GroupSyncPacket.TYPE, GroupSyncPacket.STREAM_CODEC);
        PayloadTypeRegistry.clientboundPlay().register(PrivateXpPacket.TYPE, PrivateXpPacket.STREAM_CODEC);
    }

    /** @return a {@link GroupSyncTransport} that sends only to the addressed player on {@code server} */
    public static GroupSyncTransport groupSyncTransport(MinecraftServer server) {
        Objects.requireNonNull(server, "server");
        return (playerId, payload) -> {
            ServerPlayer player = recipient(server, playerId, GroupSyncPacket.TYPE);
            if (player != null) {
                ServerPlayNetworking.send(player, GroupSyncPacket.of(payload));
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
                    ServerPlayNetworking.send(player, PrivateXpPacket.of(payload));
                }
            }
        };
    }

    private static ServerPlayer recipient(
            MinecraftServer server, UUID playerId,
            net.minecraft.network.protocol.common.custom.CustomPacketPayload.Type<?> type) {
        ServerPlayer player = server.getPlayerList().getPlayer(playerId);
        if (player == null || !ServerPlayNetworking.canSend(player, type)) {
            return null;
        }
        return player;
    }
}
