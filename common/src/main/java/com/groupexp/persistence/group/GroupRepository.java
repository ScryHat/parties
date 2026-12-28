package com.groupexp.persistence.group;

import com.groupexp.Constants;
import com.groupexp.group.Group;
import com.groupexp.group.GroupLifecycleListener;
import com.groupexp.group.GroupOperationResult;
import com.groupexp.group.GroupService;
import com.groupexp.group.MemberProfile;
import com.groupexp.persistence.PersistentValue.Compound;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Loader-neutral, dirty-tracking wrapper around a {@link GroupService} that a Fabric/NeoForge
 * world-saved-data adapter can use to know exactly when a re-save is actually needed, and to load
 * (or reload) previously persisted state without any Minecraft/loader dependency.
 * <p>
 * All group mutations should be performed through this repository (via
 * {@link #createGroup(String, long)}, {@link #createGroup(String, MemberProfile, long)},
 * {@link #deleteGroup}, {@link #joinGroup}, {@link #leaveGroup}, {@link #removeMember},
 * {@link #updateMemberProfile}, and {@link #nextRemainderRecipients}) rather than directly against
 * the underlying {@link #service()}, so that {@link #isDirty()} accurately reflects whether any
 * state has changed since the last {@link #markSaved()}. Read-only queries can safely go through
 * {@link #service()} directly, since they never change state.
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
 * This class is not thread-safe, consistent with {@link GroupService}; callers must confine all
 * access to a single thread (e.g. the server thread) or provide their own external
 * synchronization.
 */
public final class GroupRepository {

    private final List<Consumer<Group>> groupDeletedListeners = new ArrayList<>();
    private final GroupLifecycleListener forwardingListener = this::handleGroupDeleted;

    private GroupService service;
    private boolean dirty;

    /** Creates a repository wrapping a brand-new, empty {@link GroupService}. */
    public GroupRepository() {
        this(new GroupService());
    }

    /** Creates a repository wrapping the given, caller-owned {@link GroupService}. */
    public GroupRepository(GroupService service) {
        this.service = Objects.requireNonNull(service, "service");
        this.service.addLifecycleListener(forwardingListener);
    }

    /**
     * @return the underlying {@link GroupService}; safe to use freely for read-only queries, but
     * mutating it directly bypasses this repository's dirty tracking
     */
    public GroupService service() {
        return service;
    }

    /**
     * @return {@code true} if any group state has changed since the last {@link #markSaved()} (or
     * since construction/load, if {@link #markSaved()} has never been called)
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
     * Marks this repository dirty explicitly. Needed for the one group mutation that legitimately
     * happens outside this repository: {@code XpSplitService} advances a group's remainder rotation
     * cursor directly on the shared {@link #service()} while resolving a split, and that cursor is
     * part of the persisted group state.
     */
    public void markDirty() {
        dirty = true;
    }

    /**
     * Registers a listener notified whenever a group is fully deleted (see
     * {@link GroupLifecycleListener}), so other subsystems can clean up runtime state (e.g.
     * caches, active reservations) tied to that group's lifetime. Listeners registered here are
     * preserved across {@link #loadFrom(Compound)}, unlike listeners registered directly on a
     * {@link GroupService} instance that gets replaced by a reload.
     */
    public void addGroupDeletedListener(Consumer<Group> listener) {
        groupDeletedListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /** Unregisters a previously registered listener. No-op if not currently registered. */
    public void removeGroupDeletedListener(Consumer<Group> listener) {
        groupDeletedListeners.remove(listener);
    }

    private void handleGroupDeleted(Group group) {
        dirty = true;
        for (Consumer<Group> listener : groupDeletedListeners) {
            listener.accept(group);
        }
    }

    /**
     * Replaces this repository's state by decoding previously persisted data, typically loaded
     * from disk by a loader adapter. The dirty flag is reset to {@code false} unless the codec had
     * to skip or correct any malformed/inconsistent entries while restoring (see
     * {@link GroupPersistenceCodec.DecodeResult#hadCorrections()}), in which case it starts
     * {@code true} so the cleaned-up state gets written back promptly.
     *
     * @throws GroupPersistenceException if the saved data's version is newer than this build
     *                                    supports
     */
    public void loadFrom(Compound persistedData) {
        Objects.requireNonNull(persistedData, "persistedData");
        GroupPersistenceCodec.DecodeResult result = GroupPersistenceCodec.decode(persistedData);

        service.removeLifecycleListener(forwardingListener);
        service = result.service();
        service.addLifecycleListener(forwardingListener);
        dirty = result.hadCorrections();

        if (dirty) {
            Constants.LOG.warn("Restored group data with one or more corrections; scheduling an immediate re-save");
        }
    }

    /**
     * @return a loader-neutral snapshot of every group currently tracked by this repository,
     * suitable for a loader adapter to bridge to real NBT and persist to disk
     */
    public Compound exportSnapshot() {
        return GroupPersistenceCodec.encode(service);
    }

    // ---- pass-through group mutations; each marks this repository dirty on success ----

    /** Creates a new, empty group. See {@link GroupService#createGroup(String, long)}. */
    public GroupOperationResult<Group> createGroup(String rawName, long nowEpochMillis) {
        GroupOperationResult<Group> result = service.createGroup(rawName, nowEpochMillis);
        if (result.isSuccess()) {
            dirty = true;
        }
        return result;
    }

    public GroupOperationResult<Group> createGroup(String rawName, MemberProfile creator, long nowEpochMillis) {
        GroupOperationResult<Group> result = service.createGroup(rawName, creator, nowEpochMillis);
        if (result.isSuccess()) {
            dirty = true;
        }
        return result;
    }

    public GroupOperationResult<Void> deleteGroup(String rawName) {
        // Deletion dirtiness is captured by the lifecycle listener, which always fires on success.
        return service.deleteGroup(rawName);
    }

    public GroupOperationResult<Group> joinGroup(String rawName, MemberProfile player, long nowEpochMillis) {
        GroupOperationResult<Group> result = service.joinGroup(rawName, player, nowEpochMillis);
        if (result.isSuccess()) {
            dirty = true;
        }
        return result;
    }

    public GroupOperationResult<Void> leaveGroup(UUID playerId) {
        GroupOperationResult<Void> result = service.leaveGroup(playerId);
        if (result.isSuccess()) {
            dirty = true;
        }
        return result;
    }

    public GroupOperationResult<Void> removeMember(String rawName, UUID playerId) {
        GroupOperationResult<Void> result = service.removeMember(rawName, playerId);
        if (result.isSuccess()) {
            dirty = true;
        }
        return result;
    }

    public GroupOperationResult<Group> updateMemberProfile(UUID playerId, String displayName,
            String skinTextureValue, String skinTextureSignature, long nowEpochMillis) {
        GroupOperationResult<Group> result =
                service.updateMemberProfile(playerId, displayName, skinTextureValue, skinTextureSignature,
                        nowEpochMillis);
        if (result.isSuccess()) {
            dirty = true;
        }
        return result;
    }

    public GroupOperationResult<List<UUID>> nextRemainderRecipients(String rawName, int remainderCount) {
        GroupOperationResult<List<UUID>> result = service.nextRemainderRecipients(rawName, remainderCount);
        if (result.isSuccess() && remainderCount > 0 && !result.value().isEmpty()) {
            dirty = true;
        }
        return result;
    }

    // ---- read-only convenience pass-throughs; never affect dirty state ----

    public Optional<Group> findGroup(String rawName) {
        return service.findGroup(rawName);
    }

    public Optional<Group> findGroupOfPlayer(UUID playerId) {
        return service.findGroupOfPlayer(playerId);
    }

    public List<Group> listGroups() {
        return service.listGroups();
    }

    public int groupCount() {
        return service.groupCount();
    }
}
