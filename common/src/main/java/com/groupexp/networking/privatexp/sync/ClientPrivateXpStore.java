package com.groupexp.networking.privatexp.sync;

import com.groupexp.networking.privatexp.PrivateXpBatchUpdatePayload;
import com.groupexp.networking.privatexp.PrivateXpPayload;
import com.groupexp.networking.privatexp.PrivateXpRemovePayload;
import com.groupexp.networking.privatexp.PrivateXpSpawnPayload;
import com.groupexp.networking.privatexp.PrivateXpUpdatePayload;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Client-side store for the local player's own private XP allocations, kept in sync by applying
 * {@link PrivateXpPayload}s received from {@link PrivateXpSyncCoordinator}. Mirrors
 * {@code com.groupexp.networking.sync.ClientGroupStateStore}.
 * <p>
 * Since every payload this store ever receives already concerns only allocations the local player
 * owns (enforced server-side by {@link PrivateXpSyncCoordinator}), this store never needs to filter
 * by ownership itself -- it simply tracks whatever it is told about. It also never touches, and is
 * never touched by, any vanilla/public XP orb rendering: ordinary XP entities must never be reused
 * to visualize private allocations, and this store is the only source of truth a private-XP render
 * hook (see {@code com.groupexp.client.privatexp}) should ever consult.
 * <p>
 * {@link #apply(PrivateXpPayload)} is the only mutator. It enforces strict, per-connection
 * ordering: a payload is applied only if its {@link PrivateXpPayload#stateVersion()} is strictly
 * greater than the last one this store applied, so stale retransmissions or packets that arrive out
 * of order are silently and safely ignored. Call {@link #reset()} when starting a fresh connection
 * so the next payload -- which always uses sequence {@code 1} -- is guaranteed to be accepted.
 * <p>
 * Not thread-safe; intended to be confined to a single thread (e.g. the client's main/render
 * thread).
 */
public final class ClientPrivateXpStore {

    private long appliedStateVersion;
    private final Map<UUID, VisualState> visualsById = new LinkedHashMap<>();

    /**
     * Clears all local state back to "nothing applied yet". After calling this, the next applied
     * payload must use sequence {@code 1} to be accepted.
     */
    public void reset() {
        appliedStateVersion = 0L;
        visualsById.clear();
    }

    /**
     * Applies {@code payload} if it is newer than the last one applied by this store.
     *
     * @return {@code true} if the payload was newer and has now been applied; {@code false} if it
     * was stale/out-of-order and was ignored
     */
    public boolean apply(PrivateXpPayload payload) {
        Objects.requireNonNull(payload, "payload");
        if (payload.stateVersion() <= appliedStateVersion) {
            return false;
        }
        if (payload instanceof PrivateXpSpawnPayload spawn) {
            visualsById.put(spawn.allocationId(), VisualState.spawned(
                    spawn.allocationId(), spawn.amount(), spawn.dimensionId(), spawn.x(), spawn.y(), spawn.z()));
        } else if (payload instanceof PrivateXpUpdatePayload update) {
            applyUpdate(update.allocationId(), update.x(), update.y(), update.z(), update.reserved());
        } else if (payload instanceof PrivateXpBatchUpdatePayload batch) {
            for (PrivateXpBatchUpdatePayload.Entry entry : batch.entries()) {
                applyUpdate(entry.allocationId(), entry.x(), entry.y(), entry.z(), entry.reserved());
            }
        } else if (payload instanceof PrivateXpRemovePayload remove) {
            visualsById.remove(remove.allocationId());
        } else {
            throw new IllegalArgumentException("Unsupported private XP payload type: " + payload.getClass());
        }
        appliedStateVersion = payload.stateVersion();
        return true;
    }

    private void applyUpdate(UUID allocationId, double x, double y, double z, boolean reserved) {
        visualsById.computeIfPresent(allocationId, (id, existing) -> existing.movedTo(x, y, z, reserved));
    }

    /**
     * @return the last-applied sequence number, or {@code 0} if nothing has been applied since
     * construction/the last {@link #reset()}
     */
    public long appliedStateVersion() {
        return appliedStateVersion;
    }

    /**
     * @return the currently known visual state of one allocation, if any
     */
    public Optional<VisualState> find(UUID allocationId) {
        return Optional.ofNullable(visualsById.get(allocationId));
    }

    /**
     * @return an unmodifiable, insertion-ordered snapshot of every currently known allocation
     */
    public List<VisualState> all() {
        return Collections.unmodifiableList(new ArrayList<>(visualsById.values()));
    }

    /**
     * An immutable, read-only view of one private XP allocation as currently known to this client,
     * safe to hand out to callers (e.g. a render hook) without exposing this store's mutable
     * internals.
     * <p>
     * Both the position from the previous update and the latest one are kept so a renderer can draw
     * the allocation moving smoothly between them (see {@link #interpolatedX(double)}) instead of
     * snapping once per received payload -- which is what keeps the visual fluid even though the
     * server coalesces movement into one payload every couple of ticks.
     *
     * @param allocationId the allocation's stable id
     * @param amount       the XP amount it carries
     * @param dimensionId  the dimension it lives in; a render hook should not draw it while the
     *                     local player is in a different dimension
     * @param previousX    world X coordinate this allocation was last drawn approaching from
     * @param previousY    world Y coordinate this allocation was last drawn approaching from
     * @param previousZ    world Z coordinate this allocation was last drawn approaching from
     * @param x            latest authoritative world X coordinate
     * @param y            latest authoritative world Y coordinate
     * @param z            latest authoritative world Z coordinate
     * @param reserved     {@code true} if currently reserved/paused, per the last applied update
     */
    public record VisualState(
            UUID allocationId, int amount, String dimensionId,
            double previousX, double previousY, double previousZ,
            double x, double y, double z,
            boolean reserved
    ) {

        public VisualState {
            Objects.requireNonNull(allocationId, "allocationId");
            Objects.requireNonNull(dimensionId, "dimensionId");
        }

        /** @return a brand-new visual at rest at its spawn position, with nothing to interpolate from */
        public static VisualState spawned(
                UUID allocationId, int amount, String dimensionId, double x, double y, double z
        ) {
            return new VisualState(allocationId, amount, dimensionId, x, y, z, x, y, z, false);
        }

        /**
         * @return a copy at a new authoritative position, keeping this state's current position as
         * the one to interpolate from
         */
        public VisualState movedTo(double x, double y, double z, boolean reserved) {
            return new VisualState(allocationId, amount, dimensionId, this.x, this.y, this.z, x, y, z, reserved);
        }

        /**
         * @param alpha how far through the interval between the previous and latest position to
         *              sample, clamped to {@code [0, 1]}
         * @return the interpolated world X coordinate to draw at
         */
        public double interpolatedX(double alpha) {
            return lerp(previousX, x, alpha);
        }

        /** @see #interpolatedX(double) */
        public double interpolatedY(double alpha) {
            return lerp(previousY, y, alpha);
        }

        /** @see #interpolatedX(double) */
        public double interpolatedZ(double alpha) {
            return lerp(previousZ, z, alpha);
        }

        private static double lerp(double from, double to, double alpha) {
            if (!Double.isFinite(alpha) || alpha <= 0.0) {
                return from;
            }
            if (alpha >= 1.0) {
                return to;
            }
            return from + (to - from) * alpha;
        }
    }
}
