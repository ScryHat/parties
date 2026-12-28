package com.groupexp.networking.minecraft;

import com.groupexp.Constants;
import com.groupexp.networking.privatexp.PrivateXpPayload;
import com.groupexp.networking.privatexp.codec.PrivateXpPayloadCodecs;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.Objects;

/**
 * The versioned clientbound Minecraft custom payload that carries one {@link PrivateXpPayload}.
 * <p>
 * Mirrors {@link GroupSyncPacket} exactly: the wire body comes from the shared, loader-neutral
 * {@link PrivateXpPayloadCodecs}, and this wrapper only adds the versioned channel identity.
 * <p>
 * Every packet of this kind is addressed to a single recipient -- the owner of the allocation it
 * describes -- by {@code PrivateXpSyncCoordinator}; nothing here is ever broadcast, which is what
 * keeps private XP invisible to everyone but its owner.
 */
public record PrivateXpPacket(byte[] data) implements CustomPacketPayload {

    /** Versioned channel path; bump when the framing (not a payload's own schema) changes. */
    public static final String CHANNEL_PATH = "private_xp_v1";

    public static final CustomPacketPayload.Type<PrivateXpPacket> TYPE = new CustomPacketPayload.Type<>(
            Identifier.fromNamespaceAndPath(Constants.MOD_ID, CHANNEL_PATH));

    public static final StreamCodec<FriendlyByteBuf, PrivateXpPacket> STREAM_CODEC =
            CustomPacketPayload.codec(PrivateXpPacket::write, PrivateXpPacket::read);

    public PrivateXpPacket {
        Objects.requireNonNull(data, "data");
    }

    /** Encodes a domain payload for transmission. */
    public static PrivateXpPacket of(PrivateXpPayload payload) {
        return new PrivateXpPacket(PrivateXpPayloadCodecs.encodeToBytes(payload));
    }

    /**
     * Decodes the domain payload back out of this packet.
     *
     * @throws com.groupexp.networking.PayloadDecodeException if the bytes are malformed or newer
     *                                                         than this build understands
     */
    public PrivateXpPayload toPayload() {
        return PrivateXpPayloadCodecs.decodeFromBytes(data);
    }

    @Override
    public CustomPacketPayload.Type<PrivateXpPacket> type() {
        return TYPE;
    }

    private void write(FriendlyByteBuf buffer) {
        buffer.writeByteArray(data);
    }

    private static PrivateXpPacket read(FriendlyByteBuf buffer) {
        return new PrivateXpPacket(buffer.readByteArray());
    }
}
