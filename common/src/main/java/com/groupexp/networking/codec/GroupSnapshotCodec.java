package com.groupexp.networking.codec;

import com.groupexp.networking.GroupSnapshotPayload;
import com.groupexp.networking.MemberSnapshot;
import com.groupexp.networking.PayloadDecodeException;
import com.groupexp.networking.PayloadReader;
import com.groupexp.networking.PayloadWriter;

import java.util.ArrayList;
import java.util.List;

/**
 * {@link PayloadCodec} for {@link GroupSnapshotPayload}.
 * <p>
 * The payload's own {@code schemaVersion} is written first and drives how its members are laid out,
 * so a snapshot decoded from an older build (whose members carry no effects) re-encodes byte-for-byte
 * as it arrived, and a newer schema version is rejected outright rather than misread.
 */
public final class GroupSnapshotCodec implements PayloadCodec<GroupSnapshotPayload> {

    public static final GroupSnapshotCodec INSTANCE = new GroupSnapshotCodec();

    private GroupSnapshotCodec() {
    }

    @Override
    public void encode(GroupSnapshotPayload payload, PayloadWriter writer) {
        writer.writeVarInt(payload.schemaVersion());
        writer.writeVarLong(payload.stateVersion());
        writer.writeBoolean(payload.hasGroup());
        writer.writeUtf(payload.groupName());
        writer.writeVarInt(payload.members().size());
        for (MemberSnapshot member : payload.members()) {
            MemberSnapshotIo.encode(member, writer, payload.schemaVersion());
        }
    }

    @Override
    public GroupSnapshotPayload decode(PayloadReader reader) {
        int schemaVersion = reader.readVarInt();
        if (schemaVersion > GroupSnapshotPayload.SCHEMA_VERSION) {
            throw new PayloadDecodeException(
                    "Cannot decode GroupSnapshotPayload schema version " + schemaVersion
                            + "; this build only understands up to " + GroupSnapshotPayload.SCHEMA_VERSION);
        }
        long stateVersion = reader.readVarLong();
        boolean hasGroup = reader.readBoolean();
        String groupName = reader.readUtf();
        int memberCount = reader.readVarInt();
        if (memberCount < 0 || memberCount > 0xFFFF) {
            throw new PayloadDecodeException("Malformed member count " + memberCount);
        }
        List<MemberSnapshot> members = new ArrayList<>(memberCount);
        for (int i = 0; i < memberCount; i++) {
            members.add(MemberSnapshotIo.decode(reader, schemaVersion));
        }
        try {
            return new GroupSnapshotPayload(schemaVersion, stateVersion, hasGroup, groupName, members);
        } catch (IllegalArgumentException e) {
            throw new PayloadDecodeException("Malformed group snapshot payload: " + e.getMessage(), e);
        }
    }
}
