package com.groupexp.networking.privatexp;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Tells the recipient (always the owner of every allocation it mentions) about several of their own
 * allocations' new positions and reservation states at once.
 * <p>
 * This is the batched form of {@link PrivateXpUpdatePayload}: instead of one packet per allocation
 * per tick, {@code PrivateXpSyncCoordinator} coalesces everything one owner moved during a send
 * interval into a single targeted payload. That keeps the per-player packet rate constant no matter
 * how many allocations they own, while each entry still carries the exact server-authoritative
 * position so nothing about the state a client ends up with changes.
 * <p>
 * Ordering and ownership are unchanged: the whole batch shares one {@link #stateVersion()}, and a
 * batch is only ever sent to the single player who owns every allocation in it.
 *
 * @param stateVersion the recipient-scoped sequence number; see {@link PrivateXpPayload#stateVersion()}
 * @param entries      the allocations being updated; never empty, never containing two entries for
 *                     the same allocation (the coordinator coalesces repeat moves before sending)
 */
public record PrivateXpBatchUpdatePayload(long stateVersion, List<Entry> entries) implements PrivateXpPayload {

    /** Current wire layout version for this payload type. */
    public static final int SCHEMA_VERSION = 1;

    /**
     * Hard cap on how many entries a single batch may carry, enforced on both encode and decode so
     * a malformed or hostile packet can never make a client pre-allocate an unbounded list. Far
     * above any realistic number of allocations one player can own at once.
     */
    public static final int MAX_ENTRIES = 4096;

    public PrivateXpBatchUpdatePayload {
        Objects.requireNonNull(entries, "entries");
        if (stateVersion < 1) {
            throw new IllegalArgumentException("stateVersion must be positive, but was " + stateVersion);
        }
        if (entries.isEmpty()) {
            throw new IllegalArgumentException("entries must not be empty");
        }
        if (entries.size() > MAX_ENTRIES) {
            throw new IllegalArgumentException(
                    "entries must not exceed " + MAX_ENTRIES + " items, but had " + entries.size());
        }
        Set<UUID> seen = new LinkedHashSet<>();
        for (Entry entry : entries) {
            Objects.requireNonNull(entry, "entry");
            if (!seen.add(entry.allocationId())) {
                throw new IllegalArgumentException(
                        "entries must not contain duplicate allocation ids, but " + entry.allocationId()
                                + " appeared more than once");
            }
        }
        entries = Collections.unmodifiableList(new ArrayList<>(entries));
    }

    @Override
    public int schemaVersion() {
        return SCHEMA_VERSION;
    }

    @Override
    public PrivateXpPayloadType type() {
        return PrivateXpPayloadType.BATCH_UPDATE;
    }

    /**
     * One allocation's new state within a batch; carries exactly the same fields a single
     * {@link PrivateXpUpdatePayload} would.
     *
     * @param allocationId the allocation being updated; a client ignores entries for allocations it
     *                     has not previously applied a spawn for
     * @param x            current world X coordinate
     * @param y            current world Y coordinate
     * @param z            current world Z coordinate
     * @param reserved     {@code true} if the allocation is currently reserved/paused
     */
    public record Entry(UUID allocationId, double x, double y, double z, boolean reserved) {

        public Entry {
            Objects.requireNonNull(allocationId, "allocationId");
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                throw new IllegalArgumentException("position must be finite, but was (" + x + ", " + y + ", " + z + ")");
            }
        }
    }
}
