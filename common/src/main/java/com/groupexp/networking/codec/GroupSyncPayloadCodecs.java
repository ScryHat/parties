package com.groupexp.networking.codec;

import com.groupexp.networking.ByteArrayPayloadReader;
import com.groupexp.networking.ByteArrayPayloadWriter;
import com.groupexp.networking.GroupSnapshotPayload;
import com.groupexp.networking.GroupSyncPayload;
import com.groupexp.networking.GroupSyncPayloadType;
import com.groupexp.networking.MemberDimensionUpdate;
import com.groupexp.networking.MemberEffectsUpdate;
import com.groupexp.networking.MemberHealthUpdate;
import com.groupexp.networking.MemberOnlineStatusUpdate;
import com.groupexp.networking.MemberProfileUpdate;
import com.groupexp.networking.PayloadDecodeException;
import com.groupexp.networking.PayloadReader;
import com.groupexp.networking.PayloadWriter;

import java.util.Objects;

/**
 * The single entry point for turning any {@link GroupSyncPayload} into bytes and back, dispatching
 * on the leading {@link GroupSyncPayloadType} discriminator to the matching {@link PayloadCodec}.
 * <p>
 * This is deliberately the only class callers (loader networking adapters, tests) need to know
 * about: it hides the per-type codec wiring and the default, dependency-free
 * {@link ByteArrayPayloadWriter}/{@link ByteArrayPayloadReader} implementation. A Fabric/NeoForge
 * adapter that wants zero-copy encoding directly against its own buffer type can instead call
 * {@link #encode(GroupSyncPayload, PayloadWriter)}/{@link #decode(PayloadReader)} with its own
 * {@link PayloadWriter}/{@link PayloadReader} implementation.
 */
public final class GroupSyncPayloadCodecs {

    private GroupSyncPayloadCodecs() {
    }

    /**
     * Encodes {@code payload} (including its leading type discriminator) to a fresh byte array
     * using the dependency-free default writer.
     */
    public static byte[] encodeToBytes(GroupSyncPayload payload) {
        ByteArrayPayloadWriter writer = new ByteArrayPayloadWriter();
        encode(payload, writer);
        return writer.toByteArray();
    }

    /**
     * Decodes a payload (including its leading type discriminator) previously produced by
     * {@link #encodeToBytes(GroupSyncPayload)}.
     *
     * @throws PayloadDecodeException if {@code bytes} is truncated, malformed, has unexpected
     * trailing data, or references an unknown payload type/schema version
     */
    public static GroupSyncPayload decodeFromBytes(byte[] bytes) {
        ByteArrayPayloadReader reader = new ByteArrayPayloadReader(bytes);
        GroupSyncPayload payload = decode(reader);
        if (!reader.isExhausted()) {
            throw new PayloadDecodeException("Unexpected trailing bytes after decoding " + payload.type());
        }
        return payload;
    }

    /**
     * Writes {@code payload}'s type discriminator followed by its fields to {@code writer}.
     */
    @SuppressWarnings("unchecked")
    public static void encode(GroupSyncPayload payload, PayloadWriter writer) {
        Objects.requireNonNull(payload, "payload");
        Objects.requireNonNull(writer, "writer");
        writer.writeVarInt(payload.type().id());
        switch (payload) {
            case GroupSnapshotPayload p -> GroupSnapshotCodec.INSTANCE.encode(p, writer);
            case MemberOnlineStatusUpdate p -> MemberOnlineStatusUpdateCodec.INSTANCE.encode(p, writer);
            case MemberDimensionUpdate p -> MemberDimensionUpdateCodec.INSTANCE.encode(p, writer);
            case MemberProfileUpdate p -> MemberProfileUpdateCodec.INSTANCE.encode(p, writer);
            case MemberHealthUpdate p -> MemberHealthUpdateCodec.INSTANCE.encode(p, writer);
            case MemberEffectsUpdate p -> MemberEffectsUpdateCodec.INSTANCE.encode(p, writer);
        }
    }

    /**
     * Reads a type discriminator from {@code reader}, then decodes the matching payload type.
     *
     * @throws PayloadDecodeException if the discriminator is unknown or the payload body is
     * malformed
     */
    public static GroupSyncPayload decode(PayloadReader reader) {
        Objects.requireNonNull(reader, "reader");
        GroupSyncPayloadType type = GroupSyncPayloadType.fromId(reader.readVarInt());
        return switch (type) {
            case SNAPSHOT -> GroupSnapshotCodec.INSTANCE.decode(reader);
            case MEMBER_ONLINE_STATUS -> MemberOnlineStatusUpdateCodec.INSTANCE.decode(reader);
            case MEMBER_DIMENSION -> MemberDimensionUpdateCodec.INSTANCE.decode(reader);
            case MEMBER_PROFILE -> MemberProfileUpdateCodec.INSTANCE.decode(reader);
            case MEMBER_HEALTH -> MemberHealthUpdateCodec.INSTANCE.decode(reader);
            case MEMBER_EFFECTS -> MemberEffectsUpdateCodec.INSTANCE.decode(reader);
        };
    }
}
