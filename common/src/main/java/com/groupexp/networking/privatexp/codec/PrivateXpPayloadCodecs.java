package com.groupexp.networking.privatexp.codec;

import com.groupexp.networking.ByteArrayPayloadReader;
import com.groupexp.networking.ByteArrayPayloadWriter;
import com.groupexp.networking.PayloadDecodeException;
import com.groupexp.networking.PayloadReader;
import com.groupexp.networking.PayloadWriter;
import com.groupexp.networking.privatexp.PrivateXpBatchUpdatePayload;
import com.groupexp.networking.privatexp.PrivateXpPayload;
import com.groupexp.networking.privatexp.PrivateXpPayloadType;
import com.groupexp.networking.privatexp.PrivateXpRemovePayload;
import com.groupexp.networking.privatexp.PrivateXpSpawnPayload;
import com.groupexp.networking.privatexp.PrivateXpUpdatePayload;

import java.util.Objects;

/**
 * The single entry point for turning any {@link PrivateXpPayload} into bytes and back, dispatching
 * on the leading {@link PrivateXpPayloadType} discriminator to the matching
 * {@link PrivateXpPayloadCodec}. Mirrors
 * {@code com.groupexp.networking.codec.GroupSyncPayloadCodecs}; kept separate because that class is
 * hard-wired to the {@code GroupSyncPayload} hierarchy.
 */
public final class PrivateXpPayloadCodecs {

    private PrivateXpPayloadCodecs() {
    }

    /**
     * Encodes {@code payload} (including its leading type discriminator) to a fresh byte array
     * using the dependency-free default writer.
     */
    public static byte[] encodeToBytes(PrivateXpPayload payload) {
        ByteArrayPayloadWriter writer = new ByteArrayPayloadWriter();
        encode(payload, writer);
        return writer.toByteArray();
    }

    /**
     * Decodes a payload (including its leading type discriminator) previously produced by
     * {@link #encodeToBytes(PrivateXpPayload)}.
     *
     * @throws PayloadDecodeException if {@code bytes} is truncated, malformed, has unexpected
     * trailing data, or references an unknown payload type/schema version
     */
    public static PrivateXpPayload decodeFromBytes(byte[] bytes) {
        ByteArrayPayloadReader reader = new ByteArrayPayloadReader(bytes);
        PrivateXpPayload payload = decode(reader);
        if (!reader.isExhausted()) {
            throw new PayloadDecodeException("Unexpected trailing bytes after decoding " + payload.type());
        }
        return payload;
    }

    /**
     * Writes {@code payload}'s type discriminator followed by its fields to {@code writer}.
     */
    public static void encode(PrivateXpPayload payload, PayloadWriter writer) {
        Objects.requireNonNull(payload, "payload");
        Objects.requireNonNull(writer, "writer");
        writer.writeVarInt(payload.type().id());
        switch (payload) {
            case PrivateXpSpawnPayload p -> PrivateXpSpawnPayloadCodec.INSTANCE.encode(p, writer);
            case PrivateXpUpdatePayload p -> PrivateXpUpdatePayloadCodec.INSTANCE.encode(p, writer);
            case PrivateXpBatchUpdatePayload p -> PrivateXpBatchUpdatePayloadCodec.INSTANCE.encode(p, writer);
            case PrivateXpRemovePayload p -> PrivateXpRemovePayloadCodec.INSTANCE.encode(p, writer);
        }
    }

    /**
     * Reads a type discriminator from {@code reader}, then decodes the matching payload type.
     *
     * @throws PayloadDecodeException if the discriminator is unknown or the payload body is
     * malformed
     */
    public static PrivateXpPayload decode(PayloadReader reader) {
        Objects.requireNonNull(reader, "reader");
        PrivateXpPayloadType type = PrivateXpPayloadType.fromId(reader.readVarInt());
        return switch (type) {
            case SPAWN -> PrivateXpSpawnPayloadCodec.INSTANCE.decode(reader);
            case UPDATE -> PrivateXpUpdatePayloadCodec.INSTANCE.decode(reader);
            case BATCH_UPDATE -> PrivateXpBatchUpdatePayloadCodec.INSTANCE.decode(reader);
            case REMOVE -> PrivateXpRemovePayloadCodec.INSTANCE.decode(reader);
        };
    }
}
