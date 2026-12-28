package com.groupexp.xp;

import com.groupexp.config.GroupExpConfig;
import com.groupexp.group.GroupService;
import com.groupexp.group.MemberProfile;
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
 * End-to-end coverage of the split decision itself: vanilla fallbacks, exact conservation, fair
 * rotation across repeated kills, and idempotency for a replayed death (which must reproduce the
 * first decision rather than blanket-suppressing a drop vanilla would have made).
 */
class XpSplitServiceTest {

    private static final String OVERWORLD = "minecraft:overworld";
    private static final String NETHER = "minecraft:the_nether";
    private static final GroupExpConfig CONFIG = GroupExpConfig.defaults();

    private final GroupService groupService = new GroupService();
    private final XpSplitService splitService = new XpSplitService(groupService);

    private UUID join(String group, String name, long joinedAt) {
        UUID id = UUID.randomUUID();
        groupService.joinGroup(group, MemberProfile.of(id, name, joinedAt), joinedAt);
        return id;
    }

    private static PlayerSnapshot at(UUID id, double x, double z) {
        return new PlayerSnapshot(id, true, true, OVERWORLD, x, 64, z, 20f);
    }

    private static XpDropEvent kill(UUID killer, int amount, String token) {
        return new XpDropEvent(killer, XpSourceKind.MOB_KILL, OVERWORLD, 0, 64, 0, amount, token);
    }

    @Test
    void preservesVanillaForNonMobSourcesAndNonPositiveAmounts() {
        UUID killer = UUID.randomUUID();

        XpSplitDecision nonMob = splitService.resolve(
                new XpDropEvent(killer, XpSourceKind.OTHER, OVERWORLD, 0, 0, 0, 10, "a"), List.of(), CONFIG);
        XpSplitDecision zeroXp = splitService.resolve(kill(killer, 0, "b"), List.of(), CONFIG);

        assertEquals(XpSplitOutcome.NON_MOB_SOURCE, nonMob.outcome());
        assertEquals(XpSplitOutcome.NON_POSITIVE_XP, zeroXp.outcome());
        assertFalse(nonMob.suppressOriginalSpawn());
        assertFalse(zeroXp.suppressOriginalSpawn());
    }

    @Test
    void preservesVanillaWhenTheKillerHasNoGroup() {
        XpSplitDecision decision = splitService.resolve(kill(UUID.randomUUID(), 7, "solo"), List.of(), CONFIG);

        assertEquals(XpSplitOutcome.NO_GROUP, decision.outcome());
        assertFalse(decision.suppressOriginalSpawn());
        assertTrue(decision.allocations().isEmpty());
    }

    @Test
    void preservesVanillaWhenNobodyInTheGroupIsEligible() {
        groupService.createGroup("Crew", 0L);
        UUID killer = join("Crew", "Ada", 1L);
        UUID distant = join("Crew", "Bob", 2L);

        // The killer themself is out of range (they ran away / died), and so is everyone else.
        XpSplitDecision decision = splitService.resolve(
                kill(killer, 12, "far"),
                List.of(at(killer, 500, 0), new PlayerSnapshot(distant, true, true, NETHER, 0, 64, 0, 20f)),
                CONFIG);

        assertEquals(XpSplitOutcome.NO_ELIGIBLE_RECIPIENTS, decision.outcome());
        assertFalse(decision.suppressOriginalSpawn());
    }

    @Test
    void splitsExactlyAmongEligibleSameDimensionMembersInsideTheRadius() {
        groupService.createGroup("Crew", 0L);
        UUID killer = join("Crew", "Ada", 1L);
        UUID nearby = join("Crew", "Bob", 2L);
        UUID tooFar = join("Crew", "Cleo", 3L);
        UUID inNether = join("Crew", "Dan", 4L);
        UUID offline = join("Crew", "Eve", 5L);
        UUID stranger = UUID.randomUUID();

        XpSplitDecision decision = splitService.resolve(
                kill(killer, 10, "kill-1"),
                List.of(at(killer, 0, 0),
                        at(nearby, 127, 0),
                        at(tooFar, 129, 0),
                        new PlayerSnapshot(inNether, true, true, NETHER, 0, 64, 0, 20f),
                        new PlayerSnapshot(offline, false, true, OVERWORLD, 0, 64, 0, 20f),
                        at(stranger, 1, 1)),
                CONFIG);

        assertEquals(XpSplitOutcome.SPLIT, decision.outcome());
        assertTrue(decision.suppressOriginalSpawn());
        assertEquals(List.of(killer, nearby),
                decision.allocations().stream().map(XpAllocation::recipientId).toList());
        assertEquals(10, decision.allocations().stream().mapToInt(XpAllocation::amount).sum());
        assertEquals(List.of(5, 5), decision.allocations().stream().map(XpAllocation::amount).toList());
    }

    @Test
    void indivisibleRemaindersRotateFairlyAcrossRepeatedKills() {
        groupService.createGroup("Crew", 0L);
        UUID killer = join("Crew", "Ada", 1L);
        UUID second = join("Crew", "Bob", 2L);
        UUID third = join("Crew", "Cleo", 3L);
        List<PlayerSnapshot> snapshots = List.of(at(killer, 0, 0), at(second, 1, 0), at(third, 2, 0));

        Map<UUID, Integer> awarded = new HashMap<>();
        List<Integer> extraHolders = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            XpSplitDecision decision = splitService.resolve(kill(killer, 7, "kill-" + i), snapshots, CONFIG);
            assertEquals(XpSplitOutcome.SPLIT, decision.outcome());
            assertEquals(7, decision.allocations().stream().mapToInt(XpAllocation::amount).sum());
            for (XpAllocation allocation : decision.allocations()) {
                awarded.merge(allocation.recipientId(), allocation.amount(), Integer::sum);
            }
            extraHolders.add((int) decision.allocations().stream().filter(a -> a.amount() == 3).count());
        }

        // 7 XP over 3 members is 2/2/3 each time; over three kills everyone ends up with 7.
        assertEquals(List.of(1, 1, 1), extraHolders);
        assertEquals(7, awarded.get(killer));
        assertEquals(7, awarded.get(second));
        assertEquals(7, awarded.get(third));
    }

    @Test
    void aReplayedSplitStaysSuppressedSoNobodyIsAwardedTwice() {
        groupService.createGroup("Crew", 0L);
        UUID killer = join("Crew", "Ada", 1L);
        List<PlayerSnapshot> snapshots = List.of(at(killer, 0, 0));

        XpSplitDecision first = splitService.resolve(kill(killer, 9, "same-death"), snapshots, CONFIG);
        XpSplitDecision replay = splitService.resolve(kill(killer, 9, "same-death"), snapshots, CONFIG);

        assertEquals(XpSplitOutcome.SPLIT, first.outcome());
        assertEquals(XpSplitOutcome.DUPLICATE_EVENT, replay.outcome());
        assertTrue(replay.suppressOriginalSpawn(), "a replayed split must not spawn a public orb as well");
        assertTrue(replay.allocations().isEmpty());
    }

    @Test
    void aReplayedVanillaFallbackStaysVanillaSoNoXpIsSilentlyDestroyed() {
        UUID killer = UUID.randomUUID();

        XpSplitDecision first = splitService.resolve(kill(killer, 9, "ungrouped-death"), List.of(), CONFIG);
        XpSplitDecision replay = splitService.resolve(kill(killer, 9, "ungrouped-death"), List.of(), CONFIG);

        assertEquals(XpSplitOutcome.NO_GROUP, first.outcome());
        assertEquals(XpSplitOutcome.DUPLICATE_EVENT, replay.outcome());
        assertFalse(replay.suppressOriginalSpawn(),
                "the first resolution let vanilla drop the orb, so a replay must not suppress it");
    }

    @Test
    void distinctDeathsAreNeverConfusedForEachOther() {
        groupService.createGroup("Crew", 0L);
        UUID killer = join("Crew", "Ada", 1L);
        List<PlayerSnapshot> snapshots = List.of(at(killer, 0, 0));

        assertEquals(XpSplitOutcome.SPLIT, splitService.resolve(kill(killer, 5, "death-a"), snapshots, CONFIG).outcome());
        assertEquals(XpSplitOutcome.SPLIT, splitService.resolve(kill(killer, 5, "death-b"), snapshots, CONFIG).outcome());
    }

    @Test
    void theTrackedTokenCacheIsBoundedButStillCatchesRecentReplays() {
        groupService.createGroup("Crew", 0L);
        UUID killer = join("Crew", "Ada", 1L);
        List<PlayerSnapshot> snapshots = List.of(at(killer, 0, 0));

        for (int i = 0; i < XpSplitService.MAX_TRACKED_EVENT_TOKENS; i++) {
            splitService.resolve(kill(killer, 3, "bulk-" + i), snapshots, CONFIG);
        }
        XpSplitDecision recentReplay = splitService.resolve(
                kill(killer, 3, "bulk-" + (XpSplitService.MAX_TRACKED_EVENT_TOKENS - 1)), snapshots, CONFIG);

        assertEquals(XpSplitOutcome.DUPLICATE_EVENT, recentReplay.outcome());
    }

    @Test
    void aZeroRadiusSharesWithEveryOnlineSameDimensionMember() {
        GroupExpConfig unlimited = GroupExpConfig.of(GroupExpConfig.CURRENT_VERSION, 0.0,
                GroupExpConfig.DEFAULT_XP_MAGNET_SPEED_MULTIPLIER, GroupExpConfig.DEFAULT_RESERVATION_LIFETIME_SECONDS);
        groupService.createGroup("Crew", 0L);
        UUID killer = join("Crew", "Ada", 1L);
        UUID veryFar = join("Crew", "Bob", 2L);
        UUID inNether = join("Crew", "Cleo", 3L);

        XpSplitDecision decision = splitService.resolve(
                kill(killer, 8, "unlimited"),
                List.of(at(killer, 0, 0), at(veryFar, 1_000_000, 0),
                        new PlayerSnapshot(inNether, true, true, NETHER, 0, 64, 0, 20f)),
                unlimited);

        assertEquals(List.of(killer, veryFar),
                decision.allocations().stream().map(XpAllocation::recipientId).toList());
        assertEquals(8, decision.allocations().stream().mapToInt(XpAllocation::amount).sum());
    }
}
