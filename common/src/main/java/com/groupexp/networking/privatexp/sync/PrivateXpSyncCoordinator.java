package com.groupexp.networking.privatexp.sync;

import com.groupexp.config.GroupExpConfig;
import com.groupexp.networking.privatexp.PrivateXpBatchUpdatePayload;
import com.groupexp.networking.privatexp.PrivateXpPayload;
import com.groupexp.networking.privatexp.PrivateXpRemovePayload;
import com.groupexp.networking.privatexp.PrivateXpRemoveReason;
import com.groupexp.networking.privatexp.PrivateXpSpawnPayload;
import com.groupexp.networking.privatexp.PrivateXpTransport;
import com.groupexp.networking.privatexp.PrivateXpUpdatePayload;
import com.groupexp.xp.PlayerSnapshot;
import com.groupexp.xp.privatexp.PrivateXpAllocation;
import com.groupexp.xp.privatexp.PrivateXpCollectResult;
import com.groupexp.xp.privatexp.PrivateXpService;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Server-side coordinator that translates {@link PrivateXpService} state changes into targeted
 * {@link PrivateXpPayload}s, exactly mirroring how {@code com.groupexp.networking.sync.GroupSyncCoordinator}
 * translates {@code GroupService} changes into {@code GroupSyncPayload}s.
 * <p>
 * Every payload this class sends is addressed to exactly one recipient: the allocation's owner (see
 * {@link PrivateXpAllocation#ownerId()}), via {@link PrivateXpTransport#sendToPlayer}. No other
 * player is ever sent a payload concerning an allocation they do not own -- this is what guarantees
 * "only the assigned owner may receive private spawn/update/remove visual payloads" at the
 * networking layer, on top of {@link PrivateXpService} already enforcing exclusive collection.
 * <p>
 * <b>Batching and cadence:</b> movement is the only high-frequency change, so it is coalesced
 * rather than streamed. Each tick's moves are merged into one pending entry per allocation, and the
 * pending set is flushed once every {@link #SEND_INTERVAL_TICKS} ticks as a single payload per
 * owner -- a {@link PrivateXpUpdatePayload} when they moved exactly one allocation, a
 * {@link PrivateXpBatchUpdatePayload} when they moved several. So one owner costs one packet per
 * interval no matter how many allocations they own, while the positions sent are always the latest
 * authoritative ones (never a stale backlog) so client-side interpolation stays smooth and
 * particles keep tracking the real position. Lifecycle changes -- spawn, removal by collection,
 * expiry, or invalidation -- are never delayed: they are sent immediately, and any pending movement
 * for a removed allocation is dropped so nothing stale follows a removal.
 * <p>
 * <b>Sequencing:</b> each owner has their own monotonically increasing sequence counter, reset
 * whenever they log in (a fresh connection starts a fresh sequence), consistent with
 * {@code GroupSyncCoordinator}. Every payload sent to that owner -- spawn, update, batch, or remove
 * -- consumes the next sequence number, so {@link ClientPrivateXpStore} can detect and discard stale
 * or out-of-order deliveries purely by comparing {@link PrivateXpPayload#stateVersion()}.
 * <p>
 * Not thread-safe; all methods must be called from a single thread (e.g. the server thread).
 */
public final class PrivateXpSyncCoordinator {

    /**
     * How many server ticks pass between flushes of coalesced movement updates. Two ticks (100ms at
     * a healthy tick rate) halves the packet rate of naive per-tick streaming while still landing
     * well inside the window a client can interpolate across without visible stepping.
     */
    public static final int SEND_INTERVAL_TICKS = 2;

    private final PrivateXpService service;
    private final PrivateXpTransport transport;

    private final Map<UUID, Long> nextSequenceByPlayer = new HashMap<>();

    /**
     * Owner -> the latest pending position/reservation state per allocation, awaiting the next
     * flush. Keyed by allocation id so repeated moves within one interval collapse to the newest
     * state instead of queueing.
     */
    private final Map<UUID, Map<UUID, PrivateXpAllocation>> pendingUpdatesByOwner = new LinkedHashMap<>();

    private int ticksSinceFlush;

    public PrivateXpSyncCoordinator(PrivateXpService service, PrivateXpTransport transport) {
        this.service = Objects.requireNonNull(service, "service");
        this.transport = Objects.requireNonNull(transport, "transport");
    }

    /**
     * Call when a player logs in: resets their sequence counter for the new connection and drops any
     * movement still pending from their previous session. Callers should typically follow this with
     * a spawn payload (or a full resync loop over {@code service.allocationsForOwner(playerId)}) for
     * every allocation the player still owns, so their client's view is rebuilt from scratch on a
     * fresh connection.
     */
    public void onPlayerLogin(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        nextSequenceByPlayer.remove(playerId);
        pendingUpdatesByOwner.remove(playerId);
    }

    /**
     * Call when a player disconnects: forgets their sequence counter and pending movement so neither
     * can leak across sessions.
     */
    public void onPlayerLogout(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        nextSequenceByPlayer.remove(playerId);
        pendingUpdatesByOwner.remove(playerId);
    }

    /**
     * Re-sends a spawn payload for every allocation {@code ownerId} still owns, so a client that
     * just (re)gained a view of the world -- a fresh login, a respawn, or a dimension change --
     * rebuilds its private XP visuals from the authoritative server state. Sends nothing if the
     * owner has no outstanding allocations.
     * <p>
     * Each spawn carries the current position, so any movement still pending for this owner is
     * already accounted for and is discarded rather than re-sent afterwards.
     *
     * @return how many spawn payloads were sent
     */
    public int resendSpawns(UUID ownerId) {
        Objects.requireNonNull(ownerId, "ownerId");
        List<PrivateXpAllocation> allocations = service.allocationsForOwner(ownerId);
        pendingUpdatesByOwner.remove(ownerId);
        for (PrivateXpAllocation allocation : allocations) {
            sendSpawn(allocation);
        }
        return allocations.size();
    }

    /**
     * Creates a brand-new allocation via {@link PrivateXpService#create} and sends its owner a
     * spawn payload.
     */
    public PrivateXpAllocation createAndSpawn(
            UUID ownerId, int amount, String dimensionId, double x, double y, double z, long nowEpochMillis
    ) {
        PrivateXpAllocation allocation = service.create(ownerId, amount, dimensionId, x, y, z, nowEpochMillis);
        sendSpawn(allocation);
        return allocation;
    }

    /**
     * Advances every outstanding allocation by one tick via {@link PrivateXpService#tick}, queueing
     * an update for every allocation that moved, was newly reserved, or resumed (flushed at most
     * once every {@link #SEND_INTERVAL_TICKS} ticks, batched per owner), and immediately sending a
     * remove payload for every allocation that expired ({@link PrivateXpRemoveReason#EXPIRED}) or
     * was auto-collected because it hit its bounded lifetime ({@link PrivateXpRemoveReason#COLLECTED},
     * since the caller awards it to its owner exactly like a normal pickup).
     *
     * @return the underlying {@link PrivateXpService.TickReport}, so a caller driving this
     * coordinator can mirror the same change into its persistence layer's dirty tracking and award
     * {@link PrivateXpService.TickReport#autoCollected()} allocations to their owners
     */
    public PrivateXpService.TickReport tick(Map<UUID, PlayerSnapshot> ownerSnapshots, GroupExpConfig config, long nowEpochMillis) {
        PrivateXpService.TickReport report = service.tick(ownerSnapshots, config, nowEpochMillis);
        for (PrivateXpAllocation allocation : report.updated()) {
            queueUpdate(allocation);
        }
        for (PrivateXpAllocation allocation : report.expired()) {
            sendRemove(allocation, PrivateXpRemoveReason.EXPIRED);
        }
        for (PrivateXpAllocation allocation : report.autoCollected()) {
            sendRemove(allocation, PrivateXpRemoveReason.COLLECTED);
        }
        if (++ticksSinceFlush >= SEND_INTERVAL_TICKS) {
            ticksSinceFlush = 0;
            flushPendingUpdates();
        }
        return report;
    }

    /**
     * Sends every owner's coalesced movement immediately instead of waiting for the next interval,
     * as one payload per owner. Called automatically by {@link #tick}; exposed so a caller can also
     * force a flush at a natural boundary (e.g. before a save or shutdown).
     *
     * @return how many payloads were sent, i.e. how many owners had pending movement
     */
    public int flushPendingUpdates() {
        if (pendingUpdatesByOwner.isEmpty()) {
            return 0;
        }
        int sent = 0;
        for (Map.Entry<UUID, Map<UUID, PrivateXpAllocation>> owned : pendingUpdatesByOwner.entrySet()) {
            Collection<PrivateXpAllocation> allocations = owned.getValue().values();
            if (allocations.isEmpty()) {
                continue;
            }
            sendUpdates(owned.getKey(), allocations);
            sent++;
        }
        pendingUpdatesByOwner.clear();
        return sent;
    }

    /**
     * Attempts to collect an allocation via {@link PrivateXpService#attemptCollect}; on success,
     * sends the owner a remove payload (reason {@link PrivateXpRemoveReason#COLLECTED}). The caller
     * is still responsible for actually awarding {@link PrivateXpAllocation#amount()} XP to the
     * player through whatever loader-specific mechanism grants it.
     */
    public PrivateXpCollectResult attemptCollect(
            UUID allocationId, UUID requesterId, PlayerSnapshot requesterSnapshot, long nowEpochMillis
    ) {
        PrivateXpCollectResult result = service.attemptCollect(allocationId, requesterId, requesterSnapshot, nowEpochMillis);
        if (result.isSuccess()) {
            sendRemove(result.allocation(), PrivateXpRemoveReason.COLLECTED);
        }
        return result;
    }

    /**
     * Discards an allocation via {@link PrivateXpService#invalidate} and, if one was actually
     * removed, sends its owner a remove payload (reason {@link PrivateXpRemoveReason#INVALIDATED}).
     */
    public void invalidate(UUID allocationId) {
        service.invalidate(allocationId).ifPresent(allocation -> sendRemove(allocation, PrivateXpRemoveReason.INVALIDATED));
    }

    /**
     * Discards every allocation owned by {@code ownerId} via {@link PrivateXpService#removeAllForOwner}
     * and sends a remove payload (reason {@link PrivateXpRemoveReason#INVALIDATED}) for each one
     * removed. Intended for a future integration to call when a broader context (e.g. an explicitly
     * deleted group) makes an owner's outstanding private XP no longer valid.
     */
    public void invalidateAllForOwner(UUID ownerId) {
        for (PrivateXpAllocation allocation : service.removeAllForOwner(ownerId)) {
            sendRemove(allocation, PrivateXpRemoveReason.INVALIDATED);
        }
    }

    private void queueUpdate(PrivateXpAllocation allocation) {
        pendingUpdatesByOwner
                .computeIfAbsent(allocation.ownerId(), owner -> new LinkedHashMap<>())
                .put(allocation.allocationId(), allocation);
    }

    private void dropPendingUpdate(PrivateXpAllocation allocation) {
        Map<UUID, PrivateXpAllocation> pending = pendingUpdatesByOwner.get(allocation.ownerId());
        if (pending == null) {
            return;
        }
        pending.remove(allocation.allocationId());
        if (pending.isEmpty()) {
            pendingUpdatesByOwner.remove(allocation.ownerId());
        }
    }

    private void sendSpawn(PrivateXpAllocation allocation) {
        long sequence = nextSequence(allocation.ownerId());
        transport.sendToPlayer(allocation.ownerId(), new PrivateXpSpawnPayload(
                sequence, allocation.allocationId(), allocation.amount(), allocation.dimensionId(),
                allocation.currentX(), allocation.currentY(), allocation.currentZ()));
    }

    private void sendUpdates(UUID ownerId, Collection<PrivateXpAllocation> allocations) {
        long sequence = nextSequence(ownerId);
        if (allocations.size() == 1) {
            PrivateXpAllocation allocation = allocations.iterator().next();
            transport.sendToPlayer(ownerId, new PrivateXpUpdatePayload(
                    sequence, allocation.allocationId(),
                    allocation.currentX(), allocation.currentY(), allocation.currentZ(),
                    allocation.reserved()));
            return;
        }
        List<PrivateXpBatchUpdatePayload.Entry> entries = new ArrayList<>(allocations.size());
        for (PrivateXpAllocation allocation : allocations) {
            entries.add(new PrivateXpBatchUpdatePayload.Entry(
                    allocation.allocationId(),
                    allocation.currentX(), allocation.currentY(), allocation.currentZ(),
                    allocation.reserved()));
        }
        transport.sendToPlayer(ownerId, new PrivateXpBatchUpdatePayload(sequence, entries));
    }

    private void sendRemove(PrivateXpAllocation allocation, PrivateXpRemoveReason reason) {
        dropPendingUpdate(allocation);
        long sequence = nextSequence(allocation.ownerId());
        transport.sendToPlayer(allocation.ownerId(),
                new PrivateXpRemovePayload(sequence, allocation.allocationId(), reason));
    }

    private long nextSequence(UUID playerId) {
        return nextSequenceByPlayer.merge(playerId, 1L, Long::sum);
    }
}
