package com.groupexp.networking.minecraft;

import com.groupexp.networking.GroupSnapshotPayload;
import com.groupexp.networking.GroupSyncPayload;
import com.groupexp.networking.MemberSnapshot;
import com.groupexp.networking.privatexp.PrivateXpBatchUpdatePayload;
import com.groupexp.networking.privatexp.PrivateXpPayload;
import com.groupexp.networking.privatexp.PrivateXpRemovePayload;
import com.groupexp.networking.privatexp.PrivateXpRemoveReason;
import com.groupexp.networking.privatexp.PrivateXpSpawnPayload;
import com.groupexp.networking.privatexp.PrivateXpUpdatePayload;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the two Minecraft custom payload wrappers: they must carry the shared, loader-neutral
 * codecs' bytes unchanged through a real {@code FriendlyByteBuf}, and expose explicitly versioned
 * channel ids so a framing change can never be mistaken for the current one.
 */
class GroupExpPacketsTest {

    private static final String OVERWORLD = "minecraft:overworld";

    @Test
    void groupSyncPacketRoundTripsASnapshotThroughARealBuffer() {
        UUID memberId = UUID.randomUUID();
        GroupSnapshotPayload original = GroupSnapshotPayload.of(7L, "adventurers", List.of(
                new MemberSnapshot(memberId, "Steve", true, OVERWORLD, 18f, 20f, "tex", "sig")));

        GroupSyncPayload decoded = throughBuffer(GroupSyncPacket.of(original)).toPayload();

        assertEquals(original, decoded);
    }

    @Test
    void privateXpPacketRoundTripsEachPayloadKindThroughARealBuffer() {
        UUID allocationId = UUID.randomUUID();

        PrivateXpPayload spawn = new PrivateXpSpawnPayload(1L, allocationId, 9, OVERWORLD, 1.5, 64.0, -2.5);
        PrivateXpPayload update = new PrivateXpUpdatePayload(2L, allocationId, 2.0, 64.5, -3.0, true);
        PrivateXpPayload batch = new PrivateXpBatchUpdatePayload(3L, List.of(
                new PrivateXpBatchUpdatePayload.Entry(allocationId, 2.5, 64.75, -3.5, false),
                new PrivateXpBatchUpdatePayload.Entry(UUID.randomUUID(), -8.0, 12.0, 0.25, true)));
        PrivateXpPayload remove = new PrivateXpRemovePayload(4L, allocationId, PrivateXpRemoveReason.COLLECTED);

        assertEquals(spawn, throughBuffer(PrivateXpPacket.of(spawn)).toPayload());
        assertEquals(update, throughBuffer(PrivateXpPacket.of(update)).toPayload());
        assertEquals(batch, throughBuffer(PrivateXpPacket.of(batch)).toPayload());
        assertEquals(remove, throughBuffer(PrivateXpPacket.of(remove)).toPayload());
    }

    @Test
    void channelIdsAreModNamespacedAndExplicitlyVersioned() {
        assertEquals("groupexp:group_sync_v1", GroupSyncPacket.TYPE.id().toString());
        assertEquals("groupexp:private_xp_v1", PrivateXpPacket.TYPE.id().toString());
        assertEquals(GroupSyncPacket.TYPE, GroupSyncPacket.of(GroupSnapshotPayload.noGroup(1L)).type());
        assertEquals(PrivateXpPacket.TYPE,
                PrivateXpPacket.of(new PrivateXpRemovePayload(1L, UUID.randomUUID(),
                        PrivateXpRemoveReason.EXPIRED)).type());
    }

    private static GroupSyncPacket throughBuffer(GroupSyncPacket packet) {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        GroupSyncPacket.STREAM_CODEC.encode(buffer, packet);
        GroupSyncPacket read = GroupSyncPacket.STREAM_CODEC.decode(buffer);
        assertTrue(buffer.readableBytes() == 0, "the codec must consume exactly what it wrote");
        return read;
    }

    private static PrivateXpPacket throughBuffer(PrivateXpPacket packet) {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        PrivateXpPacket.STREAM_CODEC.encode(buffer, packet);
        PrivateXpPacket read = PrivateXpPacket.STREAM_CODEC.decode(buffer);
        assertTrue(buffer.readableBytes() == 0, "the codec must consume exactly what it wrote");
        return read;
    }
}
