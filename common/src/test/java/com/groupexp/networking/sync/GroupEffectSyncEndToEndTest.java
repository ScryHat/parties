package com.groupexp.networking.sync;

import com.groupexp.group.GroupService;
import com.groupexp.group.MemberProfile;
import com.groupexp.networking.GroupMemberStateLookup;
import com.groupexp.networking.GroupSyncPayload;
import com.groupexp.networking.GroupSyncTransport;
import com.groupexp.networking.MemberEffect;
import com.groupexp.networking.MemberLiveState;
import com.groupexp.networking.codec.GroupSyncPayloadCodecs;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end proof that a member's effects survive the whole path a real client sees -- server
 * coordinator, wire codec, client store -- and that the viewer's countdown then runs entirely
 * locally: the packets stop, game time keeps advancing, and the remaining durations still fall and
 * eventually expire.
 */
class GroupEffectSyncEndToEndTest {

    private static final String OVERWORLD = "minecraft:overworld";
    private static final String SPEED = "minecraft:speed";
    private static final String NIGHT_VISION = "minecraft:night_vision";
    private static final long NOW = 1_000L;

    private final GroupService groupService = new GroupService();
    private final Map<UUID, MemberLiveState> liveStates = new HashMap<>();
    private final Map<UUID, List<GroupSyncPayload>> delivered = new HashMap<>();
    private final GroupMemberStateLookup lookup = playerId -> liveStates.getOrDefault(playerId, MemberLiveState.OFFLINE);

    /** Encodes and decodes every payload, exactly as the loader transports would. */
    private final GroupSyncTransport transport = (playerId, payload) -> delivered
            .computeIfAbsent(playerId, id -> new ArrayList<>())
            .add(GroupSyncPayloadCodecs.decodeFromBytes(GroupSyncPayloadCodecs.encodeToBytes(payload)));

    private final GroupSyncCoordinator coordinator = new GroupSyncCoordinator(groupService, transport, lookup);
    private final ClientGroupStateStore viewerStore = new ClientGroupStateStore();

    private UUID join(String name) {
        UUID id = UUID.randomUUID();
        groupService.joinGroup("Crew", MemberProfile.of(id, name, NOW), NOW);
        return id;
    }

    private void deliverTo(UUID viewer) {
        for (GroupSyncPayload payload : delivered.getOrDefault(viewer, List.of())) {
            viewerStore.apply(payload);
        }
        delivered.remove(viewer);
    }

    @Test
    void aViewerCountsDownAPeersEffectsLocallyLongAfterTheLastPacket() {
        groupService.createGroup("Crew", NOW);
        UUID viewer = join("Ada");
        UUID subject = join("Bob");
        List<MemberEffect> subjectEffects = List.of(
                MemberEffect.finite(SPEED, 1, false, 600, 100L),
                MemberEffect.infinite(NIGHT_VISION, 0, true));
        liveStates.put(viewer, new MemberLiveState(true, OVERWORLD, 20f, 20f, "", "", List.of()));
        liveStates.put(subject, new MemberLiveState(true, OVERWORLD, 20f, 20f, "", "", subjectEffects));

        coordinator.onPlayerLogin(viewer, OVERWORLD);
        deliverTo(viewer);

        assertEquals(List.of(NIGHT_VISION, SPEED),
                viewerStore.effects(subject).stream().map(MemberEffect::effectId).toList());
        assertEquals(600, viewerStore.activeEffects(subject, 100L).get(1).remainingTicksAt(100L));

        // The server now says nothing at all for half a minute of game time; the viewer's countdown
        // is derived from the synchronized end tick, so it keeps running and the speed effect
        // eventually expires on its own.
        for (long gameTick = 100L; gameTick <= 700L; gameTick += 10L) {
            coordinator.onPlayerEffectsChanged(subject, List.of(
                    MemberEffect.finite(SPEED, 1, false, (int) (700L - gameTick), gameTick),
                    MemberEffect.infinite(NIGHT_VISION, 0, true)), NOW + gameTick * 50L);
        }
        long corrections = delivered.getOrDefault(viewer, List.of()).size();
        deliverTo(viewer);

        assertTrue(corrections <= 4, "half a minute of countdown cost " + corrections + " packet(s)");
        assertEquals(300, viewerStore.effects(subject).get(1).remainingTicksAt(400L));
        assertEquals(List.of(NIGHT_VISION),
                viewerStore.activeEffects(subject, 700L).stream().map(MemberEffect::effectId).toList());
        assertEquals(MemberEffect.INFINITE_REMAINING_TICKS,
                viewerStore.activeEffects(subject, 100_000L).get(0).remainingTicksAt(100_000L));
    }

    @Test
    void aPeerLoggingOutClearsTheirEffectsForEveryViewer() {
        groupService.createGroup("Crew", NOW);
        UUID viewer = join("Ada");
        UUID subject = join("Bob");
        liveStates.put(viewer, new MemberLiveState(true, OVERWORLD, 20f, 20f, "", "", List.of()));
        liveStates.put(subject, new MemberLiveState(true, OVERWORLD, 20f, 20f, "", "",
                List.of(MemberEffect.finite(SPEED, 0, false, 600, 100L))));

        coordinator.onPlayerLogin(viewer, OVERWORLD);
        deliverTo(viewer);
        assertEquals(1, viewerStore.effects(subject).size());

        coordinator.onPlayerLogout(subject);
        deliverTo(viewer);

        assertTrue(viewerStore.effects(subject).isEmpty());
        assertTrue(viewerStore.activeEffects(subject, 100L).isEmpty());
    }
}
