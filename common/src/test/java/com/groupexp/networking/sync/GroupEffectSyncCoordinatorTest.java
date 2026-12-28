package com.groupexp.networking.sync;

import com.groupexp.group.GroupService;
import com.groupexp.group.MemberProfile;
import com.groupexp.networking.GroupMemberStateLookup;
import com.groupexp.networking.GroupSnapshotPayload;
import com.groupexp.networking.GroupSyncPayload;
import com.groupexp.networking.GroupSyncTransport;
import com.groupexp.networking.MemberEffect;
import com.groupexp.networking.MemberEffects;
import com.groupexp.networking.MemberEffectsUpdate;
import com.groupexp.networking.MemberLiveState;
import com.groupexp.networking.MemberOnlineStatusUpdate;
import com.groupexp.networking.MemberSnapshot;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the server's decision about <em>when</em> a member's status effects are worth a packet:
 * group-scoped and peer-only delivery, silence during a plain countdown, immediate updates when the
 * effect set/amplifier/ambient/infinite state or an end time materially changes, a bounded
 * corrective re-anchor, and the per-connection bookkeeping around login/logout.
 */
class GroupEffectSyncCoordinatorTest {

    private static final String OVERWORLD = "minecraft:overworld";
    private static final String SPEED = "minecraft:speed";
    private static final String STRENGTH = "minecraft:strength";
    private static final long NOW = 1_000L;
    private static final long CORRECTION_INTERVAL_MILLIS = 10_000L;
    private static final int TOLERANCE_TICKS = 20;

    private static final class RecordingTransport implements GroupSyncTransport {
        final List<UUID> recipients = new ArrayList<>();
        final List<GroupSyncPayload> payloads = new ArrayList<>();

        @Override
        public void sendToPlayer(UUID playerId, GroupSyncPayload payload) {
            recipients.add(playerId);
            payloads.add(payload);
        }

        void clear() {
            recipients.clear();
            payloads.clear();
        }

        List<GroupSyncPayload> to(UUID recipient) {
            List<GroupSyncPayload> result = new ArrayList<>();
            for (int i = 0; i < recipients.size(); i++) {
                if (recipients.get(i).equals(recipient)) {
                    result.add(payloads.get(i));
                }
            }
            return result;
        }

        List<MemberEffectsUpdate> effectUpdatesTo(UUID recipient) {
            return to(recipient).stream()
                    .filter(MemberEffectsUpdate.class::isInstance)
                    .map(MemberEffectsUpdate.class::cast)
                    .toList();
        }
    }

    private static final class MutableLookup implements GroupMemberStateLookup {
        final Map<UUID, MemberLiveState> states = new HashMap<>();

        @Override
        public MemberLiveState liveState(UUID playerId) {
            return states.getOrDefault(playerId, MemberLiveState.OFFLINE);
        }
    }

    private final GroupService groupService = new GroupService();
    private final RecordingTransport transport = new RecordingTransport();
    private final MutableLookup lookup = new MutableLookup();
    private final GroupSyncCoordinator coordinator = new GroupSyncCoordinator(groupService, transport, lookup,
            GroupSyncCoordinator.DEFAULT_HEALTH_UPDATE_MIN_INTERVAL_MILLIS, CORRECTION_INTERVAL_MILLIS,
            TOLERANCE_TICKS);

    private UUID join(String group, String name) {
        UUID id = UUID.randomUUID();
        groupService.joinGroup(group, MemberProfile.of(id, name, NOW), NOW);
        return id;
    }

    private void online(UUID id, List<MemberEffect> effects) {
        lookup.states.put(id, new MemberLiveState(true, OVERWORLD, 20f, 20f, "skin", "sig", effects));
    }

    private static List<MemberEffect> speed(int amplifier, int remainingTicks, long gameTick) {
        return List.of(MemberEffect.finite(SPEED, amplifier, false, remainingTicks, gameTick));
    }

    @Test
    void aNewEffectIsBroadcastToEveryOtherMemberOfTheSameGroupOnly() {
        groupService.createGroup("Crew", NOW);
        UUID subject = join("Crew", "Ada");
        UUID peer = join("Crew", "Bob");
        groupService.createGroup("Rivals", NOW);
        UUID rival = join("Rivals", "Eve");

        coordinator.onPlayerEffectsChanged(subject, speed(1, 600, 100L), NOW);

        assertTrue(transport.to(subject).isEmpty(), "a member never needs to be told about their own effects");
        assertTrue(transport.to(rival).isEmpty(), "another group must never learn anything about this member");
        List<MemberEffectsUpdate> updates = transport.effectUpdatesTo(peer);
        assertEquals(1, updates.size());
        assertEquals(subject, updates.get(0).memberId());
        MemberEffect effect = updates.get(0).effects().get(0);
        assertEquals(SPEED, effect.effectId());
        assertEquals(1, effect.amplifier());
        assertEquals(700L, effect.endGameTick(), "the client counts down from the absolute end tick");
    }

    @Test
    void aPlayerWithoutAGroupNeverPublishesEffects() {
        UUID loner = UUID.randomUUID();

        coordinator.onPlayerEffectsChanged(loner, speed(0, 600, 0L), NOW);

        assertTrue(transport.payloads.isEmpty());
    }

    @Test
    void aPlainCountdownIsNeverSentAgain() {
        GroupSyncCoordinator noCorrections = new GroupSyncCoordinator(groupService, transport, lookup,
                GroupSyncCoordinator.DEFAULT_HEALTH_UPDATE_MIN_INTERVAL_MILLIS, Long.MAX_VALUE, TOLERANCE_TICKS);
        groupService.createGroup("Crew", NOW);
        UUID subject = join("Crew", "Ada");
        UUID peer = join("Crew", "Bob");

        noCorrections.onPlayerEffectsChanged(subject, speed(0, 600, 100L), NOW);
        // Thirty seconds of ticking: the effect's absolute end tick never moves as its duration
        // falls, so nothing is worth sending no matter how often the server offers the state.
        for (int tick = 1; tick <= 600; tick++) {
            noCorrections.onPlayerEffectsChanged(subject, speed(0, 600 - tick, 100L + tick), NOW + tick * 50L);
        }

        assertEquals(1, transport.effectUpdatesTo(peer).size(),
                "a countdown must cost exactly one packet, not one per tick");
    }

    @Test
    void countdownTrafficStaysBoundedEvenWithPeriodicCorrections() {
        groupService.createGroup("Crew", NOW);
        UUID subject = join("Crew", "Ada");
        UUID peer = join("Crew", "Bob");

        coordinator.onPlayerEffectsChanged(subject, speed(0, 1_200, 100L), NOW);
        for (int tick = 1; tick <= 1_200; tick++) {
            coordinator.onPlayerEffectsChanged(subject, speed(0, 1_200 - tick, 100L + tick), NOW + tick * 50L);
        }

        int sent = transport.effectUpdatesTo(peer).size();
        long elapsedMillis = 1_200 * 50L;
        assertTrue(sent <= 1 + elapsedMillis / CORRECTION_INTERVAL_MILLIS,
                "a minute of countdown must cost at most one packet per correction interval, but cost " + sent);
        assertTrue(sent > 1, "a long-running effect is still re-anchored occasionally");
    }

    @Test
    void refreshingOrStrengtheningAnEffectIsSentImmediately() {
        groupService.createGroup("Crew", NOW);
        UUID subject = join("Crew", "Ada");
        UUID peer = join("Crew", "Bob");

        coordinator.onPlayerEffectsChanged(subject, speed(0, 600, 100L), NOW);
        coordinator.onPlayerEffectsChanged(subject, speed(0, 400, 300L), NOW + 5_000L);
        assertEquals(1, transport.effectUpdatesTo(peer).size(), "still the same end tick, still nothing to say");

        coordinator.onPlayerEffectsChanged(subject, speed(0, 600, 300L), NOW + 5_050L);
        assertEquals(2, transport.effectUpdatesTo(peer).size(), "a refreshed duration moves the end tick");
        assertEquals(900L, transport.effectUpdatesTo(peer).get(1).effects().get(0).endGameTick());

        coordinator.onPlayerEffectsChanged(subject, speed(2, 600, 300L), NOW + 5_100L);
        assertEquals(3, transport.effectUpdatesTo(peer).size(), "a stronger amplifier is a new state");
        assertEquals(2, transport.effectUpdatesTo(peer).get(2).effects().get(0).amplifier());
    }

    @Test
    void addingAndRemovingEffectsBothReachPeers() {
        groupService.createGroup("Crew", NOW);
        UUID subject = join("Crew", "Ada");
        UUID peer = join("Crew", "Bob");

        coordinator.onPlayerEffectsChanged(subject, speed(0, 600, 100L), NOW);
        coordinator.onPlayerEffectsChanged(subject, List.of(
                MemberEffect.finite(SPEED, 0, false, 500, 200L),
                MemberEffect.finite(STRENGTH, 0, false, 300, 200L)), NOW + 5_000L);
        coordinator.onPlayerEffectsChanged(subject, speed(0, 200, 500L), NOW + 6_000L);
        coordinator.onPlayerEffectsChanged(subject, List.of(), NOW + 7_000L);

        List<MemberEffectsUpdate> updates = transport.effectUpdatesTo(peer);
        assertEquals(4, updates.size());
        assertEquals(List.of(SPEED), effectIds(updates.get(0)));
        assertEquals(List.of(SPEED, STRENGTH), effectIds(updates.get(1)), "gaining an effect is a material change");
        assertEquals(List.of(SPEED), effectIds(updates.get(2)), "losing one is too");
        assertTrue(updates.get(3).effects().isEmpty(), "an empty set clears the member's effects");

        coordinator.onPlayerEffectsChanged(subject, List.of(), NOW + 60_000L);
        assertEquals(4, transport.effectUpdatesTo(peer).size(), "staying effect-free is silent");
    }

    @Test
    void ambientAndInfiniteStateChangesAreMaterialButAnInfiniteEffectNeverNeedsCorrecting() {
        groupService.createGroup("Crew", NOW);
        UUID subject = join("Crew", "Ada");
        UUID peer = join("Crew", "Bob");

        coordinator.onPlayerEffectsChanged(subject, List.of(MemberEffect.infinite(SPEED, 0, false)), NOW);
        coordinator.onPlayerEffectsChanged(subject, List.of(MemberEffect.infinite(SPEED, 0, true)), NOW + 100L);
        assertEquals(2, transport.effectUpdatesTo(peer).size(), "becoming ambient is visible to a viewer");

        coordinator.onPlayerEffectsChanged(subject, List.of(MemberEffect.finite(SPEED, 0, true, 600, 10L)),
                NOW + 200L);
        assertEquals(3, transport.effectUpdatesTo(peer).size(), "an infinite effect becoming finite is a new state");

        transport.clear();
        coordinator.onPlayerEffectsChanged(subject, List.of(MemberEffect.infinite(SPEED, 0, true)), NOW + 300L);
        assertEquals(1, transport.effectUpdatesTo(peer).size());
        // Far beyond the correction interval: an effect that never expires cannot drift, so there is
        // nothing to re-anchor and nothing is sent.
        coordinator.onPlayerEffectsChanged(subject, List.of(MemberEffect.infinite(SPEED, 0, true)),
                NOW + 300L + CORRECTION_INTERVAL_MILLIS * 5);
        assertEquals(1, transport.effectUpdatesTo(peer).size());
    }

    @Test
    void driftInsideToleranceIsAbsorbedButCorrectedOccasionally() {
        groupService.createGroup("Crew", NOW);
        UUID subject = join("Crew", "Ada");
        UUID peer = join("Crew", "Bob");

        coordinator.onPlayerEffectsChanged(subject, speed(0, 600, 100L), NOW);
        // A couple of ticks of clock jitter: below tolerance, so no packet yet.
        coordinator.onPlayerEffectsChanged(subject, List.of(MemberEffect.finite(SPEED, 0, false, 598, 105L)),
                NOW + CORRECTION_INTERVAL_MILLIS - 1);
        assertEquals(1, transport.effectUpdatesTo(peer).size());

        coordinator.onPlayerEffectsChanged(subject, List.of(MemberEffect.finite(SPEED, 0, false, 598, 105L)),
                NOW + CORRECTION_INTERVAL_MILLIS);
        List<MemberEffectsUpdate> updates = transport.effectUpdatesTo(peer);
        assertEquals(2, updates.size(), "once per interval the running effect is re-anchored");
        assertEquals(703L, updates.get(1).effects().get(0).endGameTick());

        // The correction restarts the interval rather than opening the floodgates.
        for (int i = 1; i <= 50; i++) {
            coordinator.onPlayerEffectsChanged(subject, List.of(MemberEffect.finite(SPEED, 0, false, 598, 105L)),
                    NOW + CORRECTION_INTERVAL_MILLIS + i * 100L);
        }
        assertEquals(2, transport.effectUpdatesTo(peer).size());

        // Drift beyond tolerance is not a correction at all: it is a material change, sent at once.
        coordinator.onPlayerEffectsChanged(subject, List.of(MemberEffect.finite(SPEED, 0, false, 598, 200L)),
                NOW + CORRECTION_INTERVAL_MILLIS + 200L);
        assertEquals(3, transport.effectUpdatesTo(peer).size());
    }

    @Test
    void loginResendsEffectsForTheNewConnectionAndLogoutForgetsThem() {
        groupService.createGroup("Crew", NOW);
        UUID subject = join("Crew", "Ada");
        UUID peer = join("Crew", "Bob");
        online(subject, speed(0, 600, 100L));
        online(peer, List.of());

        coordinator.onPlayerEffectsChanged(subject, speed(0, 600, 100L), NOW);
        assertEquals(1, transport.effectUpdatesTo(peer).size());

        coordinator.onPlayerLogout(subject);
        assertFalse(((MemberOnlineStatusUpdate) transport.to(peer).get(1)).online(),
                "peers clear a disconnected member's effects from the offline delta alone");

        transport.clear();
        coordinator.onPlayerLogin(subject, OVERWORLD);
        // Identical effects to the previous session: peers no longer know about them, so they must
        // be sent again rather than suppressed as "unchanged".
        coordinator.onPlayerEffectsChanged(subject, speed(0, 600, 100L), NOW + 1_000L);
        assertEquals(1, transport.effectUpdatesTo(peer).size());
    }

    @Test
    void aFullSnapshotCarriesEveryOnlineMembersEffectsAndNoneForOfflineMembers() {
        groupService.createGroup("Crew", NOW);
        UUID viewer = join("Crew", "Ada");
        UUID peer = join("Crew", "Bob");
        UUID absent = join("Crew", "Cleo");
        online(viewer, List.of());
        online(peer, List.of(MemberEffect.finite(SPEED, 3, true, 200, 40L)));

        coordinator.onPlayerLogin(viewer, OVERWORLD);

        GroupSnapshotPayload snapshot = (GroupSnapshotPayload) transport.to(viewer).get(0);
        Map<UUID, MemberSnapshot> members = new HashMap<>();
        for (MemberSnapshot member : snapshot.members()) {
            members.put(member.id(), member);
        }
        assertTrue(members.get(viewer).effects().isEmpty());
        assertEquals(240L, members.get(peer).effects().get(0).endGameTick());
        assertEquals(3, members.get(peer).effects().get(0).amplifier());
        assertTrue(members.get(absent).effects().isEmpty(), "an offline member has no live effects");
    }

    @Test
    void effectUpdatesShareTheRecipientsSequenceSoOrderingStaysStrict() {
        groupService.createGroup("Crew", NOW);
        UUID subject = join("Crew", "Ada");
        UUID peer = join("Crew", "Bob");
        online(subject, List.of());
        online(peer, List.of());

        coordinator.onPlayerLogin(subject, OVERWORLD);
        coordinator.onPlayerEffectsChanged(subject, speed(0, 600, 100L), NOW);
        coordinator.onPlayerEffectsChanged(subject, List.of(), NOW + 1_000L);

        List<Long> sequences = transport.to(peer).stream().map(GroupSyncPayload::stateVersion).toList();
        assertEquals(List.of(1L, 2L, 3L, 4L), sequences);
    }

    @Test
    void effectsAreNormalizedBeforeTheyEverReachAPeer() {
        groupService.createGroup("Crew", NOW);
        UUID subject = join("Crew", "Ada");
        UUID peer = join("Crew", "Bob");

        coordinator.onPlayerEffectsChanged(subject, List.of(
                MemberEffect.finite(STRENGTH, 0, false, 100, 0L),
                MemberEffect.finite(SPEED, 0, false, 100, 0L)), NOW);
        // The same set, observed in a different order, is not a change.
        coordinator.onPlayerEffectsChanged(subject, List.of(
                MemberEffect.finite(SPEED, 0, false, 90, 10L),
                MemberEffect.finite(STRENGTH, 0, false, 90, 10L)), NOW + 500L);

        List<MemberEffectsUpdate> updates = transport.effectUpdatesTo(peer);
        assertEquals(1, updates.size());
        assertEquals(List.of(SPEED, STRENGTH), effectIds(updates.get(0)));
        assertEquals(MemberEffects.normalize(updates.get(0).effects()), updates.get(0).effects());
    }

    private static List<String> effectIds(MemberEffectsUpdate update) {
        return update.effects().stream().map(MemberEffect::effectId).toList();
    }
}
