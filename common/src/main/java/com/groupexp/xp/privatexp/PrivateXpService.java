package com.groupexp.xp.privatexp;

import com.groupexp.config.GroupExpConfig;
import com.groupexp.xp.PlayerSnapshot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Loader-neutral, server-authoritative owner of every currently outstanding
 * {@link PrivateXpAllocation}: the sole place allocations are created, homed toward their owner,
 * reserved/resumed/expired, and collected.
 * <p>
 * Every allocation is bound in time from both ends. An owner who is unreachable (offline, dead, or
 * in another dimension) parks it for the configured five-minute reservation, measured from when
 * they were last reachable so server downtime counts too, after which it expires unclaimed. An
 * owner who <em>is</em> reachable normally walks into it within seconds; if homing somehow never
 * finishes, {@link #MAX_ACTIVE_HOMING_MILLIS} / {@link #MAX_TOTAL_LIFETIME_MILLIS} auto-collect it
 * for that same owner instead. Nothing can stay outstanding indefinitely, and no path ever awards
 * an allocation to anybody but its assigned owner.
 * <p>
 * This class deliberately knows nothing about networking or persistence -- it is fed player state
 * via {@link PlayerSnapshot} (the same loader-neutral snapshot type
 * {@code com.groupexp.xp.XpSplitService} already uses) and produces plain, explicit results
 * ({@link TickReport}, {@link PrivateXpCollectResult}) that a networking coordinator (to translate
 * into targeted spawn/update/remove payloads) and a persistence repository (to survive a server
 * restart) can each build on independently. This mirrors how {@code com.groupexp.group.GroupService}
 * is wrapped by {@code GroupRepository} for persistence and driven by {@code GroupSyncCoordinator}
 * for networking, without either of those concerns leaking into the domain service itself.
 * <p>
 * Allocations are indexed by owner as well as by id, so every per-owner operation -- ticking,
 * collecting, resyncing a client -- costs only what that owner actually owns instead of a scan over
 * everything outstanding.
 * <p>
 * Not thread-safe; like every other mutable service in this codebase, all methods must be called
 * from a single thread (e.g. the server thread).
 */
public final class PrivateXpService {

    /**
     * Default distance, in blocks, within which the assigned owner may collect an allocation. Kept
     * small and fixed (rather than configurable) since, unlike the sharing radius, homing already
     * guarantees the allocation is always approaching the owner -- this is purely the final "close
     * enough to pick up" threshold, analogous to vanilla XP orb pickup range.
     */
    public static final double DEFAULT_PICKUP_RADIUS_BLOCKS = 1.0;

    /**
     * How long, in millis, a single uninterrupted homing period may last before an allocation whose
     * owner is still reachable is safely auto-collected instead of continuing to fly.
     * <p>
     * Homing normally ends within a couple of seconds (see {@link PrivateXpMotion}), so this is a
     * pure backstop for the pathological cases -- an owner permanently moving faster than the
     * configured magnet speed, a tiny configured multiplier, or a position homing can never quite
     * reach -- that would otherwise let an allocation live, tick, and send packets forever.
     * Auto-collection awards the full amount to the allocation's own owner, so no experience is
     * ever lost or handed to anybody else by this bound.
     */
    public static final long MAX_ACTIVE_HOMING_MILLIS = 60_000L;

    /**
     * Absolute cap, in millis, on how long an allocation may exist before it is auto-collected the
     * next time its owner is reachable. Bounds an allocation that repeatedly alternates between
     * homing and reservation (each reservation legitimately restarting its own five-minute window)
     * from surviving indefinitely.
     * <p>
     * Deliberately only ever applied while the owner <em>is</em> reachable, so it can never cut a
     * reservation short: an unreachable owner's allocation is still governed solely by
     * {@code GroupExpConfig#reservationLifetimeSeconds()}.
     */
    public static final long MAX_TOTAL_LIFETIME_MILLIS = 30L * 60L * 1000L;

    /**
     * How large a gap between consecutive ticks of the same allocation still counts as continuous
     * homing. A larger gap means the allocation was not being ticked at all -- the server was down,
     * or restarted -- so its homing budget restarts instead of being consumed by wall-clock time
     * during which nothing was actually flying. Unlike the reservation deadline (which deliberately
     * <em>does</em> count downtime, since an owner is just as unavailable while the server is off),
     * the homing bound only ever measures real flight.
     */
    public static final long HOMING_CONTINUITY_GRACE_MILLIS = 5_000L;

    private final Map<UUID, PrivateXpAllocation> allocationsById = new LinkedHashMap<>();

    /**
     * Owner -> ids of that owner's outstanding allocations, maintained alongside
     * {@link #allocationsById} so that per-owner work (ticking, collecting, resyncing a client)
     * costs only what that one owner actually owns instead of a scan over every player's
     * allocations. Owners with nothing outstanding are removed entirely, so the index never grows
     * with the number of players who once owned something.
     */
    private final Map<UUID, Set<UUID>> allocationIdsByOwner = new LinkedHashMap<>();

    /**
     * Creates and tracks a brand-new allocation assigned exclusively to {@code ownerId}, at rest at
     * its own origin point.
     *
     * @return the newly created allocation, with a freshly generated {@link PrivateXpAllocation#allocationId()}
     */
    public PrivateXpAllocation create(
            UUID ownerId, int amount, String dimensionId, double x, double y, double z, long nowEpochMillis
    ) {
        PrivateXpAllocation allocation =
                PrivateXpAllocation.create(UUID.randomUUID(), ownerId, amount, dimensionId, x, y, z, nowEpochMillis);
        put(allocation);
        return allocation;
    }

    /**
     * Re-inserts a previously persisted allocation exactly as decoded, without generating a new id
     * or otherwise modifying it. Used only by {@code PrivateXpPersistenceCodec} while restoring
     * state from disk.
     *
     * @return the restored allocation, or {@link Optional#empty()} if an allocation with the same
     * id is already tracked (the caller should log and skip this entry rather than clobber the
     * existing one)
     */
    public Optional<PrivateXpAllocation> restore(PrivateXpAllocation allocation) {
        Objects.requireNonNull(allocation, "allocation");
        if (allocationsById.containsKey(allocation.allocationId())) {
            return Optional.empty();
        }
        put(allocation);
        return Optional.of(allocation);
    }

    /**
     * @return the current state of the given allocation, if it is still outstanding
     */
    public Optional<PrivateXpAllocation> find(UUID allocationId) {
        return Optional.ofNullable(allocationsById.get(allocationId));
    }

    /**
     * @return an unmodifiable, insertion-ordered snapshot of every allocation currently assigned to
     * {@code ownerId}; resolved through the owner index, so the cost is proportional to what that
     * owner owns rather than to the total number of outstanding allocations
     */
    public List<PrivateXpAllocation> allocationsForOwner(UUID ownerId) {
        Objects.requireNonNull(ownerId, "ownerId");
        Set<UUID> owned = allocationIdsByOwner.get(ownerId);
        if (owned == null || owned.isEmpty()) {
            return List.of();
        }
        List<PrivateXpAllocation> result = new ArrayList<>(owned.size());
        for (UUID allocationId : owned) {
            PrivateXpAllocation allocation = allocationsById.get(allocationId);
            if (allocation != null) {
                result.add(allocation);
            }
        }
        return Collections.unmodifiableList(result);
    }

    /**
     * @return an unmodifiable, insertion-ordered snapshot of every owner with at least one
     * outstanding allocation; the only players a caller ever needs to do private XP work for
     */
    public Set<UUID> ownerIds() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(allocationIdsByOwner.keySet()));
    }

    /**
     * @return the number of allocations currently assigned to {@code ownerId}
     */
    public int countForOwner(UUID ownerId) {
        Objects.requireNonNull(ownerId, "ownerId");
        Set<UUID> owned = allocationIdsByOwner.get(ownerId);
        return owned == null ? 0 : owned.size();
    }

    /**
     * @return an unmodifiable, insertion-ordered snapshot of every currently outstanding allocation
     */
    public List<PrivateXpAllocation> allAllocations() {
        return Collections.unmodifiableList(new ArrayList<>(allocationsById.values()));
    }

    /**
     * @return the number of currently outstanding allocations
     */
    public int count() {
        return allocationsById.size();
    }

    /**
     * Advances every outstanding allocation by one tick: homes it toward its owner if the owner is
     * currently reachable (online, alive, same dimension), or reserves/pauses it in place otherwise,
     * discarding it once its reservation lifetime has passed. An allocation whose owner stays
     * reachable but which has been flying longer than {@link #MAX_ACTIVE_HOMING_MILLIS} (or has
     * existed longer than {@link #MAX_TOTAL_LIFETIME_MILLIS}) is auto-collected for that owner, so
     * nothing can remain outstanding indefinitely.
     * <p>
     * Work is driven by the owner index, so each owner's snapshot is resolved exactly once and only
     * players who actually own something are considered -- the cost is proportional to outstanding
     * allocations, never to {@code ownerSnapshots.size()}.
     *
     * @param ownerSnapshots the most recent known snapshot for every online player the caller knows
     *                       about, keyed by UUID; an owner with no entry here is treated as offline,
     *                       exactly like {@code com.groupexp.xp.XpSplitService#resolve}
     * @param config         the current server configuration, consulted for
     *                       {@link GroupExpConfig#xpMagnetSpeedMultiplier()} and
     *                       {@link GroupExpConfig#reservationLifetimeSeconds()}
     * @return a report of every allocation that changed (moved, newly reserved, or resumed), every
     * allocation that expired unclaimed, and every allocation that was auto-collected and must now
     * be awarded to its owner
     */
    public TickReport tick(Map<UUID, PlayerSnapshot> ownerSnapshots, GroupExpConfig config, long nowEpochMillis) {
        Objects.requireNonNull(ownerSnapshots, "ownerSnapshots");
        Objects.requireNonNull(config, "config");

        List<PrivateXpAllocation> updated = new ArrayList<>();
        List<PrivateXpAllocation> expired = new ArrayList<>();
        List<PrivateXpAllocation> autoCollected = new ArrayList<>();

        // Snapshot owners and their ids first: this loop mutates both maps, which would otherwise
        // trip a ConcurrentModificationException iterating the live key sets.
        for (UUID ownerId : List.copyOf(allocationIdsByOwner.keySet())) {
            Set<UUID> owned = allocationIdsByOwner.get(ownerId);
            if (owned == null || owned.isEmpty()) {
                continue;
            }
            PlayerSnapshot owner = ownerSnapshots.get(ownerId);
            for (UUID allocationId : List.copyOf(owned)) {
                PrivateXpAllocation allocation = allocationsById.get(allocationId);
                if (allocation == null) {
                    continue;
                }
                tickAllocation(allocation, owner, config, nowEpochMillis, updated, expired, autoCollected);
            }
        }

        return new TickReport(updated, expired, autoCollected);
    }

    private void tickAllocation(
            PrivateXpAllocation allocation, PlayerSnapshot owner, GroupExpConfig config, long nowEpochMillis,
            List<PrivateXpAllocation> updated, List<PrivateXpAllocation> expired,
            List<PrivateXpAllocation> autoCollected
    ) {
        boolean reachable = owner != null
                && owner.online()
                && owner.isEligibleAlive()
                && owner.dimensionId().equals(allocation.dimensionId());

        if (!reachable) {
            // Reserving is anchored to when the owner was last reachable, so a reservation started
            // right after a restart already accounts for however long the server itself was down.
            PrivateXpAllocation reserved = allocation.reserved()
                    ? allocation
                    : allocation.reservedNow(nowEpochMillis, config.reservationLifetimeSeconds());
            if (reserved.isExpired(nowEpochMillis)) {
                remove(reserved.allocationId());
                expired.add(reserved);
            } else if (!allocation.reserved()) {
                put(reserved);
                updated.add(reserved);
            }
            // Otherwise: still reserved and not yet expired -- stays parked in place untouched.
            return;
        }

        PrivateXpAllocation reachableAllocation =
                allocation.reserved() ? allocation.resumed(nowEpochMillis) : allocation;
        if (!allocation.reserved()
                && nowEpochMillis - allocation.lastReachableAtEpochMillis() > HOMING_CONTINUITY_GRACE_MILLIS) {
            // Not ticked for a long while (typically a restart): resume with a full homing budget.
            reachableAllocation = reachableAllocation.homingRestartedAt(nowEpochMillis);
        }
        if (reachableAllocation.homingDurationMillis(nowEpochMillis) >= MAX_ACTIVE_HOMING_MILLIS
                || reachableAllocation.ageMillis(nowEpochMillis) >= MAX_TOTAL_LIFETIME_MILLIS) {
            remove(reachableAllocation.allocationId());
            autoCollected.add(reachableAllocation);
            return;
        }

        PrivateXpMotion.Position next = PrivateXpMotion.stepToward(
                reachableAllocation.currentX(), reachableAllocation.currentY(), reachableAllocation.currentZ(),
                owner.x(), owner.y(), owner.z(),
                config.xpMagnetSpeedMultiplier());
        PrivateXpAllocation movedAllocation =
                reachableAllocation.homedTo(next.x(), next.y(), next.z(), nowEpochMillis);
        put(movedAllocation);
        updated.add(movedAllocation);
    }

    /**
     * Attempts to collect an allocation on behalf of {@code requesterId}, using
     * {@link #DEFAULT_PICKUP_RADIUS_BLOCKS}.
     */
    public PrivateXpCollectResult attemptCollect(UUID allocationId, UUID requesterId, PlayerSnapshot requesterSnapshot, long nowEpochMillis) {
        return attemptCollect(allocationId, requesterId, requesterSnapshot, DEFAULT_PICKUP_RADIUS_BLOCKS, nowEpochMillis);
    }

    /**
     * Attempts to collect an allocation on behalf of {@code requesterId}, performing every
     * server-side check that must pass regardless of what a client claims: the allocation must
     * exist, {@code requesterId} must be its assigned owner, that owner must currently be reachable
     * (online, alive, same dimension), and their snapshot position must be within
     * {@code pickupRadiusBlocks} of the allocation's current position. On success, the allocation is
     * removed from this service; on any failure, nothing changes.
     *
     * @return an explicit result: success carrying the now-removed allocation to award, or a
     * specific rejection reason
     */
    public PrivateXpCollectResult attemptCollect(
            UUID allocationId, UUID requesterId, PlayerSnapshot requesterSnapshot, double pickupRadiusBlocks, long nowEpochMillis
    ) {
        Objects.requireNonNull(allocationId, "allocationId");
        Objects.requireNonNull(requesterId, "requesterId");
        if (pickupRadiusBlocks < 0.0) {
            throw new IllegalArgumentException("pickupRadiusBlocks must not be negative, but was " + pickupRadiusBlocks);
        }

        PrivateXpAllocation allocation = allocationsById.get(allocationId);
        if (allocation == null) {
            return PrivateXpCollectResult.failure(PrivateXpCollectOutcome.NOT_FOUND);
        }
        if (!allocation.ownerId().equals(requesterId)) {
            return PrivateXpCollectResult.failure(PrivateXpCollectOutcome.NOT_OWNER);
        }
        if (requesterSnapshot == null
                || !requesterSnapshot.online()
                || !requesterSnapshot.isEligibleAlive()
                || !requesterSnapshot.dimensionId().equals(allocation.dimensionId())) {
            return PrivateXpCollectResult.failure(PrivateXpCollectOutcome.OWNER_UNREACHABLE);
        }

        double dx = requesterSnapshot.x() - allocation.currentX();
        double dy = requesterSnapshot.y() - allocation.currentY();
        double dz = requesterSnapshot.z() - allocation.currentZ();
        double distance = Math.hypot(Math.hypot(dx, dy), dz);
        if (distance > pickupRadiusBlocks) {
            return PrivateXpCollectResult.failure(PrivateXpCollectOutcome.TOO_FAR);
        }

        allocationsById.remove(allocationId);
        unindex(allocation);
        return PrivateXpCollectResult.success(allocation);
    }

    /**
     * Immediately discards an allocation regardless of its state, e.g. because it was found to
     * reference invalid/inconsistent data. A no-op returning {@link Optional#empty()} if it is not
     * (or is no longer) outstanding.
     */
    public Optional<PrivateXpAllocation> invalidate(UUID allocationId) {
        Objects.requireNonNull(allocationId, "allocationId");
        return Optional.ofNullable(remove(allocationId));
    }

    /**
     * Discards every allocation currently assigned to {@code ownerId}. This is the seam a future
     * integration (e.g. a {@code GroupLifecycleListener} wired up when a group is explicitly
     * deleted, or an administrative cleanup command) can use to clean up outstanding private XP for
     * players whose context no longer justifies keeping it -- {@link PrivateXpService} itself never
     * calls this automatically, since it has no notion of groups.
     *
     * @return every allocation that was removed, in a stable order
     */
    public List<PrivateXpAllocation> removeAllForOwner(UUID ownerId) {
        Objects.requireNonNull(ownerId, "ownerId");
        Set<UUID> owned = allocationIdsByOwner.get(ownerId);
        if (owned == null || owned.isEmpty()) {
            return List.of();
        }
        List<PrivateXpAllocation> removed = new ArrayList<>(owned.size());
        for (UUID allocationId : List.copyOf(owned)) {
            PrivateXpAllocation allocation = remove(allocationId);
            if (allocation != null) {
                removed.add(allocation);
            }
        }
        return Collections.unmodifiableList(removed);
    }

    private void put(PrivateXpAllocation allocation) {
        allocationsById.put(allocation.allocationId(), allocation);
        allocationIdsByOwner
                .computeIfAbsent(allocation.ownerId(), owner -> new LinkedHashSet<>())
                .add(allocation.allocationId());
    }

    /** @return the removed allocation, or {@code null} if it was not (or no longer) outstanding */
    private PrivateXpAllocation remove(UUID allocationId) {
        PrivateXpAllocation removed = allocationsById.remove(allocationId);
        if (removed != null) {
            unindex(removed);
        }
        return removed;
    }

    private void unindex(PrivateXpAllocation allocation) {
        Set<UUID> owned = allocationIdsByOwner.get(allocation.ownerId());
        if (owned == null) {
            return;
        }
        owned.remove(allocation.allocationId());
        if (owned.isEmpty()) {
            allocationIdsByOwner.remove(allocation.ownerId());
        }
    }

    /**
     * The outcome of a single {@link #tick}: every allocation whose state changed (homed, newly
     * reserved, or resumed), every allocation that expired unclaimed, and every allocation that hit
     * its bounded lifetime while its owner was reachable and must now be awarded to that owner.
     *
     * @param updated       an unmodifiable, stable-order list of allocations whose position and/or
     *                      reservation state changed this tick; still outstanding
     * @param expired       an unmodifiable, stable-order list of allocations that were discarded
     *                      this tick because their reservation lifetime passed; no longer
     *                      outstanding and never awarded
     * @param autoCollected an unmodifiable, stable-order list of allocations removed this tick
     *                      because they reached {@link #MAX_ACTIVE_HOMING_MILLIS} /
     *                      {@link #MAX_TOTAL_LIFETIME_MILLIS} while their owner was reachable. The
     *                      caller <em>must</em> award {@link PrivateXpAllocation#amount()} to
     *                      {@link PrivateXpAllocation#ownerId()} for each one, exactly as if the
     *                      owner had walked into it, so no experience is lost
     */
    public record TickReport(
            List<PrivateXpAllocation> updated,
            List<PrivateXpAllocation> expired,
            List<PrivateXpAllocation> autoCollected
    ) {

        public TickReport {
            updated = Collections.unmodifiableList(new ArrayList<>(Objects.requireNonNull(updated, "updated")));
            expired = Collections.unmodifiableList(new ArrayList<>(Objects.requireNonNull(expired, "expired")));
            autoCollected = Collections.unmodifiableList(
                    new ArrayList<>(Objects.requireNonNull(autoCollected, "autoCollected")));
        }

        /** @return {@code true} if nothing at all changed this tick */
        public boolean isEmpty() {
            return updated.isEmpty() && expired.isEmpty() && autoCollected.isEmpty();
        }
    }
}
