package com.groupexp.networking.minecraft;

import com.groupexp.Constants;
import com.groupexp.networking.GroupSyncPayload;
import com.groupexp.networking.codec.GroupSyncPayloadCodecs;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.Objects;

/**
 * The versioned clientbound Minecraft custom payload that carries one {@link GroupSyncPayload}.
 * <p>
 * The wire body is produced by the shared, loader-neutral {@link GroupSyncPayloadCodecs}, so Fabric
 * and NeoForge transmit byte-for-byte identical bytes and a single implementation owns the format
 * (including each payload's own {@code schemaVersion}). This wrapper adds only the channel identity
 * that Minecraft's networking needs.
 * <p>
 * The channel id is explicitly versioned ({@value #CHANNEL_PATH}); a future incompatible rewrite of
 * the framing gets a new id rather than silently reinterpreting old bytes, so mismatched
 * client/server builds simply do not negotiate the channel instead of desynchronizing.
 */
public record GroupSyncPacket(byte[] data) implements CustomPacketPayload {

    /** Versioned channel path; bump when the framing (not a payload's own schema) changes. */
    public static final String CHANNEL_PATH = "group_sync_v1";

    public static final CustomPacketPayload.Type<GroupSyncPacket> TYPE = new CustomPacketPayload.Type<>(
            Identifier.fromNamespaceAndPath(Constants.MOD_ID, CHANNEL_PATH));

    /**
     * Deliberately typed against {@code FriendlyByteBuf} rather than {@code RegistryFriendlyByteBuf}:
     * the body is plain bytes with no registry references, and both loaders' registration APIs accept
     * a codec over any supertype of their buffer.
     */
    public static final StreamCodec<FriendlyByteBuf, GroupSyncPacket> STREAM_CODEC =
            CustomPacketPayload.codec(GroupSyncPacket::write, GroupSyncPacket::read);

    public GroupSyncPacket {
        Objects.requireNonNull(data, "data");
    }

    /** Encodes a domain payload for transmission. */
    public static GroupSyncPacket of(GroupSyncPayload payload) {
        return new GroupSyncPacket(GroupSyncPayloadCodecs.encodeToBytes(payload));
    }

    /**
     * Decodes the domain payload back out of this packet.
     *
     * @throws com.groupexp.networking.PayloadDecodeException if the bytes are malformed or newer
     *                                                         than this build understands
     */
    public GroupSyncPayload toPayload() {
        return GroupSyncPayloadCodecs.decodeFromBytes(data);
    }

    @Override
    public CustomPacketPayload.Type<GroupSyncPacket> type() {
        return TYPE;
    }

    private void write(FriendlyByteBuf buffer) {
        buffer.writeByteArray(data);
    }

    private static GroupSyncPacket read(FriendlyByteBuf buffer) {
        return new GroupSyncPacket(buffer.readByteArray());
    }
}
