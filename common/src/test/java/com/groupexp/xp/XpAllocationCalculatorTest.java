package com.groupexp.xp;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers eligibility filtering (online, alive, same dimension, inside the configured radius,
 * including the zero-radius "no distance restriction" convention) and exact, order-preserving
 * integer allocation that always conserves the original XP total.
 */
class XpAllocationCalculatorTest {

    private static final String OVERWORLD = "minecraft:overworld";
    private static final String NETHER = "minecraft:the_nether";

    private static PlayerSnapshot at(UUID id, double x, double y, double z) {
        return new PlayerSnapshot(id, true, true, OVERWORLD, x, y, z, 20f);
    }

    private static Map<UUID, PlayerSnapshot> byId(PlayerSnapshot... snapshots) {
        Map<UUID, PlayerSnapshot> map = new LinkedHashMap<>();
        for (PlayerSnapshot snapshot : snapshots) {
            map.put(snapshot.playerId(), snapshot);
        }
        return map;
    }

    @Test
    void selectsOnlyOnlineAliveSameDimensionMembersInsideTheRadius() {
        UUID inRange = UUID.randomUUID();
        UUID far = UUID.randomUUID();
        UUID offline = UUID.randomUUID();
        UUID dead = UUID.randomUUID();
        UUID otherDimension = UUID.randomUUID();
        UUID missingSnapshot = UUID.randomUUID();
        UUID notInGroup = UUID.randomUUID();

        Map<UUID, PlayerSnapshot> snapshots = byId(
                at(inRange, 100, 64, 0),
                at(far, 1_000, 64, 0),
                new PlayerSnapshot(offline, false, true, OVERWORLD, 0, 64, 0, 20f),
                new PlayerSnapshot(dead, true, false, OVERWORLD, 0, 64, 0, 20f),
                new PlayerSnapshot(otherDimension, true, true, NETHER, 0, 64, 0, 20f),
                at(notInGroup, 0, 64, 0));

        List<UUID> eligible = XpAllocationCalculator.selectEligibleRecipients(
                List.of(inRange, far, offline, dead, otherDimension, missingSnapshot),
                snapshots, OVERWORLD, 0, 64, 0, 128.0);

        assertEquals(List.of(inRange), eligible);
    }

    @Test
    void aZeroHealthPlayerIsNeverEligibleEvenIfStillFlaggedAlive() {
        UUID racing = UUID.randomUUID();
        Map<UUID, PlayerSnapshot> snapshots =
                byId(new PlayerSnapshot(racing, true, true, OVERWORLD, 0, 64, 0, 0f));

        assertTrue(XpAllocationCalculator.selectEligibleRecipients(
                List.of(racing), snapshots, OVERWORLD, 0, 64, 0, 128.0).isEmpty());
    }

    @Test
    void radiusIsInclusiveAndMeasuredInThreeDimensions() {
        UUID onBoundary = UUID.randomUUID();
        UUID justOutside = UUID.randomUUID();
        UUID diagonal = UUID.randomUUID();

        assertTrue(XpAllocationCalculator.withinRadius(0, 0, 0, 128, 0, 0, 128.0));
        assertFalse(XpAllocationCalculator.withinRadius(0, 0, 0, 128.001, 0, 0, 128.0));
        // Height counts: 100 blocks up and 100 blocks out is ~141 blocks away.
        assertFalse(XpAllocationCalculator.withinRadius(0, 0, 0, 100, 100, 0, 128.0));

        Map<UUID, PlayerSnapshot> snapshots = byId(
                at(onBoundary, 128, 0, 0), at(justOutside, 128.001, 0, 0), at(diagonal, 100, 100, 0));
        assertEquals(List.of(onBoundary), XpAllocationCalculator.selectEligibleRecipients(
                List.of(onBoundary, justOutside, diagonal), snapshots, OVERWORLD, 0, 0, 0, 128.0));
    }

    @Test
    void aZeroRadiusDisablesTheDistanceRestrictionEntirely() {
        UUID nearby = UUID.randomUUID();
        UUID veryFar = UUID.randomUUID();
        UUID elsewhere = UUID.randomUUID();
        Map<UUID, PlayerSnapshot> snapshots = byId(
                at(nearby, 1, 64, 1),
                at(veryFar, 30_000_000, 64, -30_000_000),
                new PlayerSnapshot(elsewhere, true, true, NETHER, 0, 64, 0, 20f));

        assertTrue(XpAllocationCalculator.withinRadius(0, 0, 0, 1e9, 1e9, 1e9, 0.0));
        // Distance stops mattering, but every other eligibility rule still applies.
        assertEquals(List.of(nearby, veryFar), XpAllocationCalculator.selectEligibleRecipients(
                List.of(nearby, veryFar, elsewhere), snapshots, OVERWORLD, 0, 64, 0, 0.0));
    }

    @Test
    void aNegativeRadiusIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> XpAllocationCalculator.selectEligibleRecipients(
                List.of(), Map.of(), OVERWORLD, 0, 0, 0, -1.0));
    }

    @Test
    void allocationConservesTheExactTotalAndPreservesRecipientOrder() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID c = UUID.randomUUID();
        List<UUID> ordered = List.of(a, b, c);

        List<XpAllocation> allocations = XpAllocationCalculator.allocate(10, ordered, List.of(b));

        assertEquals(List.of(a, b, c), allocations.stream().map(XpAllocation::recipientId).toList());
        assertEquals(List.of(3, 4, 3), allocations.stream().map(XpAllocation::amount).toList());
        assertEquals(10, allocations.stream().mapToInt(XpAllocation::amount).sum());
    }

    @Test
    void allocationConservesTheTotalForEveryAmountAndGroupSize() {
        List<UUID> members = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID());

        for (int size = 1; size <= members.size(); size++) {
            List<UUID> recipients = members.subList(0, size);
            for (int total = 1; total <= 40; total++) {
                int remainder = total % size;
                List<UUID> extras = recipients.subList(0, remainder);
                List<XpAllocation> allocations = XpAllocationCalculator.allocate(total, recipients, extras);

                assertEquals(total, allocations.stream().mapToInt(XpAllocation::amount).sum(),
                        "total " + total + " across " + size + " recipients must be conserved exactly");
                assertTrue(allocations.stream().allMatch(allocation -> allocation.amount() > 0),
                        "zero shares are omitted rather than allocated");
            }
        }
    }

    @Test
    void recipientsWhoseShareRoundsToZeroAreOmittedRatherThanGivenNothing() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID c = UUID.randomUUID();

        // 2 XP across 3 members: two get 1, the third is simply not allocated at all.
        List<XpAllocation> allocations = XpAllocationCalculator.allocate(2, List.of(a, b, c), List.of(a, b));

        assertEquals(2, allocations.size());
        assertEquals(2, allocations.stream().mapToInt(XpAllocation::amount).sum());
        assertFalse(allocations.stream().anyMatch(allocation -> allocation.recipientId().equals(c)));
    }

    @Test
    void duplicateRemainderRecipientsCompound() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();

        // A primitive, not a policy: every listed extra unit is applied verbatim. Conservation is
        // the caller's contract (exactly totalXp % recipientCount entries), which XpSplitService
        // satisfies and then re-verifies before suppressing the vanilla award.
        List<XpAllocation> allocations = XpAllocationCalculator.allocate(6, List.of(a, b), List.of(a, a));

        assertEquals(List.of(5, 3), allocations.stream().map(XpAllocation::amount).toList());
    }

    @Test
    void allocationRejectsImpossibleInputs() {
        assertThrows(IllegalArgumentException.class,
                () -> XpAllocationCalculator.allocate(0, List.of(UUID.randomUUID()), List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> XpAllocationCalculator.allocate(5, List.of(), List.of()));
    }
}
