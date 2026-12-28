package com.groupexp.persistence.privatexp;

import com.groupexp.Constants;
import com.groupexp.config.GroupExpConfig;
import com.groupexp.persistence.PersistentValue.Compound;
import com.groupexp.xp.PlayerSnapshot;
import com.groupexp.xp.privatexp.PrivateXpAllocation;
import com.groupexp.xp.privatexp.PrivateXpCollectResult;
import com.groupexp.xp.privatexp.PrivateXpService;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Loader-neutral, dirty-tracking wrapper around a {@link PrivateXpService} that a Fabric/NeoForge
 * world-saved-data adapter can use to know exactly when a re-save is actually needed, and to load
 * (or reload) previously persisted outstanding/reserved allocations without any Minecraft/loader
 * dependency. Mirrors {@code com.groupexp.persistence.group.GroupRepository}.
 * <p>
 * All mutations should be performed through this repository (via {@link #create}, {@link #tick},
 * {@link #attemptCollect}, {@link #invalidate}, and {@link #removeAllForOwner}) rather than
 * directly against {@link #service()}, so that {@link #isDirty()} accurately reflects whether any
 * state has changed since the last {@link #markSaved()}. Read-only queries can safely go through
 * {@link #service()} directly.
 * <p>
 * A future loader adapter's saved-data hook would typically look like:
 * <pre>{@code
 * if (repository.isDirty()) {
 *     writeToNbt(repository.exportSnapshot()); // bridge PersistentValue -> CompoundTag
 *     repository.markSaved();
 * }
 * }</pre>
 * and its load hook like:
 * <pre>{@code
 * repository.loadFrom(readFromNbt()); // bridge CompoundTag -> PersistentValue
 * }</pre>
 * <p>
 * Not thread-safe, consistent with {@link PrivateXpService}; callers must confine all access to a
 * single thread (e.g. the server thread).
 */
public final class PrivateXpRepository {

    private PrivateXpService service;
    private boolean dirty;

    /** Creates a repository wrapping a brand-new, empty {@link PrivateXpService}. */
    public PrivateXpRepository() {
        this(new PrivateXpService());
    }

    /** Creates a repository wrapping the given, caller-owned {@link PrivateXpService}. */
    public PrivateXpRepository(PrivateXpService service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    /**
     * @return the underlying {@link PrivateXpService}; safe to use freely for read-only queries,
     * but mutating it directly bypasses this repository's dirty tracking
     */
    public PrivateXpService service() {
        return service;
    }

    /**
     * @return {@code true} if any allocation state has changed since the last {@link #markSaved()}
     * (or since construction/load, if {@link #markSaved()} has never been called)
     */
    public boolean isDirty() {
        return dirty;
    }

    /**
     * Clears the dirty flag. Adapters should call this immediately after successfully persisting
     * {@link #exportSnapshot()} to disk.
     */
    public void markSaved() {
        dirty = false;
    }

    /**
     * Marks this repository dirty explicitly. Needed because {@code PrivateXpSyncCoordinator} owns
     * the create/tick/collect/invalidate flow (so every state change is paired with the matching
     * owner-only payload) while operating on the same {@link #service()} instance this repository
     * wraps; the runtime that drives the coordinator reports back through this method so
     * dirty-tracking stays exactly as accurate as if the mutation had gone through the pass-through
     * methods below.
     */
    public void markDirty() {
        dirty = true;
    }

    /**
     * Replaces this repository's state by decoding previously persisted data, typically loaded from
     * disk by a loader adapter. The dirty flag is reset to {@code false} unless the codec had to
     * skip or correct any malformed/inconsistent entries while restoring (see
     * {@link PrivateXpPersistenceCodec.DecodeResult#hadCorrections()}), in which case it starts
     * {@code true} so the cleaned-up state gets written back promptly.
     *
     * @throws PrivateXpPersistenceException if the saved data's version is newer than this build
     *                                        supports
     */
    public void loadFrom(Compound persistedData) {
        Objects.requireNonNull(persistedData, "persistedData");
        PrivateXpPersistenceCodec.DecodeResult result = PrivateXpPersistenceCodec.decode(persistedData);
        service = result.service();
        dirty = result.hadCorrections();

        if (dirty) {
            Constants.LOG.warn("Restored private XP data with one or more corrections; scheduling an immediate re-save");
        }
    }

    /**
     * @return a loader-neutral snapshot of every allocation currently tracked by this repository,
     * suitable for a loader adapter to bridge to real NBT and persist to disk
     */
    public Compound exportSnapshot() {
        return PrivateXpPersistenceCodec.encode(service);
    }

    // ---- pass-through mutations; each marks this repository dirty when it actually changes state ----

    /** Creates a new allocation. See {@link PrivateXpService#create}. */
    public PrivateXpAllocation create(
            UUID ownerId, int amount, String dimensionId, double x, double y, double z, long nowEpochMillis
    ) {
        PrivateXpAllocation allocation = service.create(ownerId, amount, dimensionId, x, y, z, nowEpochMillis);
        dirty = true;
        return allocation;
    }

    /** Advances every allocation by one tick. See {@link PrivateXpService#tick}. */
    public PrivateXpService.TickReport tick(Map<UUID, PlayerSnapshot> ownerSnapshots, GroupExpConfig config, long nowEpochMillis) {
        PrivateXpService.TickReport report = service.tick(ownerSnapshots, config, nowEpochMillis);
        if (!report.isEmpty()) {
            dirty = true;
        }
        return report;
    }

    /** Attempts to collect an allocation. See {@link PrivateXpService#attemptCollect}. */
    public PrivateXpCollectResult attemptCollect(
            UUID allocationId, UUID requesterId, PlayerSnapshot requesterSnapshot, long nowEpochMillis
    ) {
        PrivateXpCollectResult result = service.attemptCollect(allocationId, requesterId, requesterSnapshot, nowEpochMillis);
        if (result.isSuccess()) {
            dirty = true;
        }
        return result;
    }

    /** Discards an allocation regardless of its state. See {@link PrivateXpService#invalidate}. */
    public Optional<PrivateXpAllocation> invalidate(UUID allocationId) {
        Optional<PrivateXpAllocation> removed = service.invalidate(allocationId);
        if (removed.isPresent()) {
            dirty = true;
        }
        return removed;
    }

    /** Discards every allocation owned by {@code ownerId}. See {@link PrivateXpService#removeAllForOwner}. */
    public List<PrivateXpAllocation> removeAllForOwner(UUID ownerId) {
        List<PrivateXpAllocation> removed = service.removeAllForOwner(ownerId);
        if (!removed.isEmpty()) {
            dirty = true;
        }
        return removed;
    }

    // ---- read-only convenience pass-throughs; never affect dirty state ----

    public Optional<PrivateXpAllocation> find(UUID allocationId) {
        return service.find(allocationId);
    }

    public List<PrivateXpAllocation> allocationsForOwner(UUID ownerId) {
        return service.allocationsForOwner(ownerId);
    }

    /** @return every owner with at least one outstanding allocation. See {@link PrivateXpService#ownerIds}. */
    public Set<UUID> ownerIds() {
        return service.ownerIds();
    }

    /** @return how many allocations {@code ownerId} currently owns. See {@link PrivateXpService#countForOwner}. */
    public int countForOwner(UUID ownerId) {
        return service.countForOwner(ownerId);
    }

    public List<PrivateXpAllocation> allAllocations() {
        return service.allAllocations();
    }

    public int count() {
        return service.count();
    }
}
