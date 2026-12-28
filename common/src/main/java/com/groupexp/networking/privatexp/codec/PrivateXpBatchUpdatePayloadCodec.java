package com.groupexp.networking.privatexp.codec;

import com.groupexp.networking.PayloadDecodeException;
import com.groupexp.networking.PayloadReader;
import com.groupexp.networking.PayloadWriter;
import com.groupexp.networking.privatexp.PrivateXpBatchUpdatePayload;
import com.groupexp.networking.privatexp.PrivateXpBatchUpdatePayload.Entry;

import java.util.ArrayList;
import java.util.List;

/**
 * {@link PrivateXpPayloadCodec} for {@link PrivateXpBatchUpdatePayload}: the entry count is written
 * as a var int followed by that many fixed-shape entries, so a batch of one costs a single extra
 * byte over a plain {@code PrivateXpUpdatePayload}.
 * <p>
 * The count is validated against {@link PrivateXpBatchUpdatePayload#MAX_ENTRIES} <em>before</em>
 * anything is allocated, so a truncated or hostile packet can never make a client reserve an
 * unbounded list.
 */
public final class PrivateXpBatchUpdatePayloadCodec implements PrivateXpPayloadCodec<PrivateXpBatchUpdatePayload> {

    public static final PrivateXpBatchUpdatePayloadCodec INSTANCE = new PrivateXpBatchUpdatePayloadCodec();

    private PrivateXpBatchUpdatePayloadCodec() {
    }

    @Override
    public void encode(PrivateXpBatchUpdatePayload payload, PayloadWriter writer) {
        writer.writeVarInt(payload.schemaVersion());
        writer.writeVarLong(payload.stateVersion());
        writer.writeVarInt(payload.entries().size());
        for (Entry entry : payload.entries()) {
            writer.writeUuid(entry.allocationId());
            writer.writeDouble(entry.x());
            writer.writeDouble(entry.y());
            writer.writeDouble(entry.z());
            writer.writeBoolean(entry.reserved());
        }
    }

    @Override
    public PrivateXpBatchUpdatePayload decode(PayloadReader reader) {
        int schemaVersion = reader.readVarInt();
        if (schemaVersion > PrivateXpBatchUpdatePayload.SCHEMA_VERSION) {
            throw new PayloadDecodeException(
                    "Cannot decode PrivateXpBatchUpdatePayload schema version " + schemaVersion
                            + "; this build only understands up to " + PrivateXpBatchUpdatePayload.SCHEMA_VERSION);
        }
        long stateVersion = reader.readVarLong();
        int count = reader.readVarInt();
        if (count < 1 || count > PrivateXpBatchUpdatePayload.MAX_ENTRIES) {
            throw new PayloadDecodeException(
                    "Private XP batch update entry count " + count + " is outside the supported range 1.."
                            + PrivateXpBatchUpdatePayload.MAX_ENTRIES);
        }
        try {
            List<Entry> entries = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                entries.add(new Entry(
                        reader.readUuid(),
                        reader.readDouble(), reader.readDouble(), reader.readDouble(),
                        reader.readBoolean()));
            }
            return new PrivateXpBatchUpdatePayload(stateVersion, entries);
        } catch (IllegalArgumentException e) {
            throw new PayloadDecodeException("Malformed private XP batch update payload: " + e.getMessage(), e);
        }
    }
}
