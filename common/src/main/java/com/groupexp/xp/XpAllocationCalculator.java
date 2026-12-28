package com.groupexp.xp;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Deterministic, stateless helper functions that turn a group's membership plus a batch of player
 * snapshots into an eligible recipient list and, ultimately, a conserved set of {@link XpAllocation}s.
 * <p>
 * Every method here is a pure function of its inputs -- no randomness, no I/O, no reference to any
 * Minecraft entity or world -- which keeps the core split math trivial to unit test and safe to
 * reuse unchanged from every loader. The only stateful piece of XP splitting (deciding which
 * eligible member receives an indivisible remainder unit this time around) is delegated by
 * {@link XpSplitService} to {@code GroupService#nextRemainderRecipients}, which owns the group's
 * persisted rotation cursor; this class never touches that cursor itself.
 */
public final class XpAllocationCalculator {

    private XpAllocationCalculator() {
    }

    /**
     * Narrows a group's ordered member list down to those currently eligible to receive a share
     * of a kill's experience: online, alive (see {@link PlayerSnapshot#isEligibleAlive()}), in the
     * same dimension as the kill, and within {@code radiusBlocks} of the kill's origin.
     * <p>
     * A {@code radiusBlocks} of {@code 0} disables the distance restriction entirely (every
     * same-dimension, online, alive member is eligible regardless of how far away they are),
     * matching {@code GroupExpConfig}'s documented convention that a zero sharing radius "disables
     * sharing-by-distance" rather than making distance-based sharing impossible.
     *
     * @param orderedGroupMemberIds the killer's group's members, in the group's own deterministic
     *                              (join) order; the returned list preserves this relative order
     * @param snapshotsById         the most recent known snapshot for every online player, keyed
     *                              by UUID; members with no entry here are treated as offline
     * @param dimensionId           the dimension the kill occurred in
     * @param originX               world X coordinate of the kill
     * @param originY               world Y coordinate of the kill
     * @param originZ               world Z coordinate of the kill
     * @param radiusBlocks          the configured sharing radius, in blocks; must not be negative
     * @return an unmodifiable, order-preserving list of eligible member UUIDs; may be empty
     */
    public static List<UUID> selectEligibleRecipients(
            List<UUID> orderedGroupMemberIds,
            Map<UUID, PlayerSnapshot> snapshotsById,
            String dimensionId,
            double originX,
            double originY,
            double originZ,
            double radiusBlocks
    ) {
        Objects.requireNonNull(orderedGroupMemberIds, "orderedGroupMemberIds");
        Objects.requireNonNull(snapshotsById, "snapshotsById");
        Objects.requireNonNull(dimensionId, "dimensionId");
        if (radiusBlocks < 0.0) {
            throw new IllegalArgumentException("radiusBlocks must not be negative, but was " + radiusBlocks);
        }

        List<UUID> eligible = new ArrayList<>(orderedGroupMemberIds.size());
        for (UUID memberId : orderedGroupMemberIds) {
            PlayerSnapshot snapshot = snapshotsById.get(memberId);
            if (snapshot == null) {
                continue;
            }
            if (!snapshot.online() || !snapshot.isEligibleAlive()) {
                continue;
            }
            if (!dimensionId.equals(snapshot.dimensionId())) {
                continue;
            }
            if (!withinRadius(originX, originY, originZ, snapshot.x(), snapshot.y(), snapshot.z(), radiusBlocks)) {
                continue;
            }
            eligible.add(memberId);
        }
        return Collections.unmodifiableList(eligible);
    }

    /**
     * @return {@code true} if the given point is within {@code radiusBlocks} of the origin
     * (inclusive of the boundary), or unconditionally {@code true} if {@code radiusBlocks} is
     * zero (distance restriction disabled). Uses nested {@link Math#hypot(double, double)} calls,
     * which the JDK guarantees compute {@code sqrt(x^2 + y^2)} "without intermediate overflow or
     * underflow", so this remains correct even for the extreme coordinate magnitudes a Minecraft
     * world can contain, unlike a naive {@code sqrt(dx*dx + dy*dy + dz*dz)}.
     */
    static boolean withinRadius(
            double originX, double originY, double originZ, double x, double y, double z, double radiusBlocks
    ) {
        if (radiusBlocks <= 0.0) {
            return true;
        }
        double dx = x - originX;
        double dy = y - originY;
        double dz = z - originZ;
        double distance = Math.hypot(Math.hypot(dx, dy), dz);
        return distance <= radiusBlocks;
    }

    /**
     * Divides {@code totalXp} exactly and evenly among {@code orderedEligibleIds}, then layers on
     * one extra unit for each id in {@code remainderRecipients} (as already chosen, e.g. by
     * {@code GroupService#nextRemainderRecipients}). Recipients whose computed share would be zero
     * are simply omitted rather than included with a zero amount.
     * <p>
     * The sum of every returned {@link XpAllocation#amount()} equals {@code totalXp} exactly
     * whenever {@code remainderRecipients} holds precisely {@code totalXp % orderedEligibleIds.size()}
     * entries, which is what every caller in this package supplies. Passing more (or fewer) extra
     * units deliberately still applies them verbatim -- this is a primitive, not a policy -- so
     * {@code XpSplitService} re-checks the resulting total before ever suppressing the vanilla
     * award.
     *
     * @param totalXp              the exact XP total to distribute; must be positive
     * @param orderedEligibleIds   the eligible recipients, in stable order; must not be empty
     * @param remainderRecipients  which eligible ids receive one extra unit; every id here must
     *                              also appear in {@code orderedEligibleIds}, and duplicates
     *                              compound (an id listed twice receives two extra units)
     * @return an unmodifiable list of allocations, in the same relative order as
     * {@code orderedEligibleIds}
     */
    public static List<XpAllocation> allocate(
            int totalXp, List<UUID> orderedEligibleIds, List<UUID> remainderRecipients
    ) {
        Objects.requireNonNull(orderedEligibleIds, "orderedEligibleIds");
        Objects.requireNonNull(remainderRecipients, "remainderRecipients");
        if (totalXp <= 0) {
            throw new IllegalArgumentException("totalXp must be positive, but was " + totalXp);
        }
        if (orderedEligibleIds.isEmpty()) {
            throw new IllegalArgumentException("orderedEligibleIds must not be empty");
        }

        int recipientCount = orderedEligibleIds.size();
        int baseShare = totalXp / recipientCount;

        Map<UUID, Integer> extraUnitsById = new HashMap<>();
        for (UUID recipient : remainderRecipients) {
            extraUnitsById.merge(recipient, 1, Integer::sum);
        }

        List<XpAllocation> allocations = new ArrayList<>(recipientCount);
        for (UUID recipient : orderedEligibleIds) {
            int amount = baseShare + extraUnitsById.getOrDefault(recipient, 0);
            if (amount > 0) {
                allocations.add(new XpAllocation(recipient, amount));
            }
        }
        return Collections.unmodifiableList(allocations);
    }
}
