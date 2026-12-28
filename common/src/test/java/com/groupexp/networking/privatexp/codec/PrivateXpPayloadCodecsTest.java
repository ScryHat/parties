package com.groupexp.networking.privatexp.codec;

import com.groupexp.networking.PayloadDecodeException;
import com.groupexp.networking.privatexp.PrivateXpBatchUpdatePayload;
import com.groupexp.networking.privatexp.PrivateXpPayload;
import com.groupexp.networking.privatexp.PrivateXpPayloadType;
import com.groupexp.networking.privatexp.PrivateXpRemovePayload;
import com.groupexp.networking.privatexp.PrivateXpRemoveReason;
import com.groupexp.networking.privatexp.PrivateXpSpawnPayload;
import com.groupexp.networking.privatexp.PrivateXpUpdatePayload;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PrivateXpPayloadCodecsTest {

    @Test
    void spawnPayloadRoundTripsExactly() {
        PrivateXpSpawnPayload original = new PrivateXpSpawnPayload(
                7L, UUID.randomUUID(), 42, "minecraft:overworld", 123.456, -64.0, 0.001);
        byte[] bytes = PrivateXpPayloadCodecs.encodeToBytes(original);
        PrivateXpPayload decoded = PrivateXpPayloadCodecs.decodeFromBytes(bytes);
        assertEquals(original, decoded);
    }

    @Test
    void updatePayloadRoundTripsExactlyIncludingReservedFlag() {
        PrivateXpUpdatePayload original = new PrivateXpUpdatePayload(3L, UUID.randomUUID(), 1.5, 2.5, -3.5, true);
        byte[] bytes = PrivateXpPayloadCodecs.encodeToBytes(original);
        PrivateXpPayload decoded = PrivateXpPayloadCodecs.decodeFromBytes(bytes);
        assertEquals(original, decoded);
    }

    @Test
    void batchUpdatePayloadRoundTripsEveryEntryInOrder() {
        PrivateXpBatchUpdatePayload original = new PrivateXpBatchUpdatePayload(12L, List.of(
                new PrivateXpBatchUpdatePayload.Entry(UUID.randomUUID(), 1.5, 2.5, -3.5, false),
                new PrivateXpBatchUpdatePayload.Entry(UUID.randomUUID(), -1024.25, 319.0, 4096.125, true),
                new PrivateXpBatchUpdatePayload.Entry(UUID.randomUUID(), 0.0, 0.0, 0.0, false)));

        byte[] bytes = PrivateXpPayloadCodecs.encodeToBytes(original);
        PrivateXpPayload decoded = PrivateXpPayloadCodecs.decodeFromBytes(bytes);

        assertEquals(original, decoded);
        assertEquals(PrivateXpPayloadType.BATCH_UPDATE, decoded.type());
    }

    @Test
    void batchUpdatePayloadCostsBarelyMoreThanASingleUpdate() {
        UUID allocationId = UUID.randomUUID();
        byte[] single = PrivateXpPayloadCodecs.encodeToBytes(
                new PrivateXpUpdatePayload(4L, allocationId, 1.0, 2.0, 3.0, false));
        byte[] batchOfOne = PrivateXpPayloadCodecs.encodeToBytes(new PrivateXpBatchUpdatePayload(4L, List.of(
                new PrivateXpBatchUpdatePayload.Entry(allocationId, 1.0, 2.0, 3.0, false))));
        byte[] batchOfThree = PrivateXpPayloadCodecs.encodeToBytes(new PrivateXpBatchUpdatePayload(4L, List.of(
                new PrivateXpBatchUpdatePayload.Entry(allocationId, 1.0, 2.0, 3.0, false),
                new PrivateXpBatchUpdatePayload.Entry(UUID.randomUUID(), 4.0, 5.0, 6.0, false),
                new PrivateXpBatchUpdatePayload.Entry(UUID.randomUUID(), 7.0, 8.0, 9.0, true))));

        assertEquals(single.length + 1, batchOfOne.length, "a batch of one only adds the entry count");
        assertTrue(batchOfThree.length < single.length * 3,
                "three batched entries must cost less than three separate update payloads");
    }

    @Test
    void batchUpdatePayloadRejectsEmptyAndDuplicateEntries() {
        UUID repeated = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> new PrivateXpBatchUpdatePayload(1L, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new PrivateXpBatchUpdatePayload(1L, List.of(
                new PrivateXpBatchUpdatePayload.Entry(repeated, 0, 0, 0, false),
                new PrivateXpBatchUpdatePayload.Entry(repeated, 1, 1, 1, false))));
    }

    @Test
    void rejectsABatchEntryCountOutsideTheSupportedRange() {
        for (int hostileCount : new int[] {0, PrivateXpBatchUpdatePayload.MAX_ENTRIES + 1}) {
            com.groupexp.networking.ByteArrayPayloadWriter writer = new com.groupexp.networking.ByteArrayPayloadWriter();
            writer.writeVarInt(PrivateXpPayloadType.BATCH_UPDATE.id());
            writer.writeVarInt(PrivateXpBatchUpdatePayload.SCHEMA_VERSION);
            writer.writeVarLong(1L);
            writer.writeVarInt(hostileCount);
            byte[] bytes = writer.toByteArray();
            assertThrows(PayloadDecodeException.class, () -> PrivateXpPayloadCodecs.decodeFromBytes(bytes),
                    "entry count " + hostileCount + " must be rejected before anything is allocated");
        }
    }

    @Test
    void rejectsABatchUpdateWrittenByANewerSchema() {
        com.groupexp.networking.ByteArrayPayloadWriter writer = new com.groupexp.networking.ByteArrayPayloadWriter();
        writer.writeVarInt(PrivateXpPayloadType.BATCH_UPDATE.id());
        writer.writeVarInt(PrivateXpBatchUpdatePayload.SCHEMA_VERSION + 1);
        writer.writeVarLong(1L);
        writer.writeVarInt(1);
        byte[] bytes = writer.toByteArray();
        assertThrows(PayloadDecodeException.class, () -> PrivateXpPayloadCodecs.decodeFromBytes(bytes));
    }

    @Test
    void removePayloadRoundTripsExactlyForEveryReason() {
        for (PrivateXpRemoveReason reason : PrivateXpRemoveReason.values()) {
            PrivateXpRemovePayload original = new PrivateXpRemovePayload(1L, UUID.randomUUID(), reason);
            byte[] bytes = PrivateXpPayloadCodecs.encodeToBytes(original);
            PrivateXpPayload decoded = PrivateXpPayloadCodecs.decodeFromBytes(bytes);
            assertEquals(original, decoded);
        }
    }

    @Test
    void rejectsUnknownPayloadTypeId() {
        com.groupexp.networking.ByteArrayPayloadWriter writer = new com.groupexp.networking.ByteArrayPayloadWriter();
        writer.writeVarInt(99); // no such payload type
        byte[] bytes = writer.toByteArray();
        assertThrows(PayloadDecodeException.class, () -> PrivateXpPayloadCodecs.decodeFromBytes(bytes));
    }

    @Test
    void rejectsTrailingBytes() {
        PrivateXpRemovePayload original = new PrivateXpRemovePayload(1L, UUID.randomUUID(), PrivateXpRemoveReason.COLLECTED);
        byte[] bytes = PrivateXpPayloadCodecs.encodeToBytes(original);
        byte[] withTrailingGarbage = java.util.Arrays.copyOf(bytes, bytes.length + 1);
        assertThrows(PayloadDecodeException.class, () -> PrivateXpPayloadCodecs.decodeFromBytes(withTrailingGarbage));
    }
}
