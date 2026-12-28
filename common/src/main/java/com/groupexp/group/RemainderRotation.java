package com.groupexp.group;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Deterministic, stateless helper functions for fairly distributing indivisible experience
 * remainders across a group's members.
 * <p>
 * When XP is split evenly among group members, integer division commonly leaves a small
 * remainder (e.g. 10 XP among 3 members leaves 1 left over). Rather than always giving the
 * remainder to the same member or picking randomly, callers keep a small rotation cursor (see
 * {@link Group#remainderRotationCursor()}) that advances by the remainder size each time it is
 * consulted, so extra XP cycles fairly through the member list over repeated splits. Every method
 * here is a pure function of its inputs: identical inputs always produce identical outputs, with
 * no randomness or hidden state, which keeps behavior reproducible and safe to persist/restore.
 */
public final class RemainderRotation {

    private RemainderRotation() {
    }

    /**
     * Selects which members should receive one extra unit of the remainder, starting at
     * {@code rotationCursor} and walking forward (wrapping around) through {@code orderedMemberIds}.
     *
     * @param orderedMemberIds the group's members in their deterministic join order; must not be
     *                          empty
     * @param rotationCursor   the current rotation cursor, typically {@link Group#remainderRotationCursor()};
     *                         must be in {@code [0, orderedMemberIds.size())}
     * @param remainderCount   how many extra units must be handed out; may be zero or exceed the
     *                          member count (in which case some members receive more than one
     *                          unit, still deterministically)
     * @return an unmodifiable list of exactly {@code remainderCount} member UUIDs, in the order
     * they should receive one extra unit each
     */
    public static List<UUID> selectRecipients(List<UUID> orderedMemberIds, int rotationCursor, int remainderCount) {
        Objects.requireNonNull(orderedMemberIds, "orderedMemberIds");
        int memberCount = orderedMemberIds.size();
        if (memberCount == 0) {
            throw new IllegalArgumentException("orderedMemberIds must not be empty");
        }
        if (rotationCursor < 0 || rotationCursor >= memberCount) {
            throw new IllegalArgumentException("rotationCursor out of range: " + rotationCursor);
        }
        if (remainderCount < 0) {
            throw new IllegalArgumentException("remainderCount must not be negative");
        }
        List<UUID> recipients = new ArrayList<>(remainderCount);
        for (int i = 0; i < remainderCount; i++) {
            int index = (rotationCursor + i) % memberCount;
            recipients.add(orderedMemberIds.get(index));
        }
        return Collections.unmodifiableList(recipients);
    }

    /**
     * Computes the next rotation cursor after handing out {@code remainderCount} units, so the
     * following split starts where this one left off instead of always favoring the same member.
     *
     * @param rotationCursor the current rotation cursor
     * @param memberCount    the group's current member count; if zero, {@code 0} is returned
     * @param remainderCount how many units were just handed out via {@link #selectRecipients}
     * @return the rotation cursor to store for the next split, always in
     * {@code [0, memberCount)} (or {@code 0} if {@code memberCount} is zero)
     */
    public static int advance(int rotationCursor, int memberCount, int remainderCount) {
        if (memberCount <= 0) {
            return 0;
        }
        int advanced = (rotationCursor + remainderCount) % memberCount;
        return advanced < 0 ? advanced + memberCount : advanced;
    }
}
