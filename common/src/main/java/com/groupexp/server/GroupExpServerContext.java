package com.groupexp.server;

import com.groupexp.networking.sync.GroupSyncCoordinator;
import com.groupexp.persistence.group.GroupRepository;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Per-{@code MinecraftServer} runtime seam that gives loader code (commands, future lifecycle and
 * networking wiring) a single, injectable point of access to this server's {@link GroupRepository}
 * and, once available, its {@link GroupSyncCoordinator}.
 * <p>
 * This exists so that callers such as {@code com.groupexp.command.GroupCommands} always mutate
 * group state through the shared {@link GroupRepository} (keeping dirty-tracking correct for a
 * later persistence adapter) and always notify affected clients through the shared
 * {@link GroupSyncCoordinator} (once a loader has wired one up with a real transport), rather than
 * bypassing either service with ad-hoc, loader-specific plumbing.
 * <p>
 * A {@link GroupSyncCoordinator} is optional and may be bound after construction -- e.g. once a
 * loader's networking wiring is ready -- via {@link #bindSyncCoordinator(GroupSyncCoordinator)}.
 * Until one is bound, {@link #notifyMembershipChanged(Iterable)} is a harmless no-op, so commands
 * remain fully functional (mutating and persisting group state) even before networking is wired.
 * <p>
 * Not thread-safe, consistent with {@link GroupRepository}; all access should be confined to the
 * owning server's main thread.
 */
public final class GroupExpServerContext {

    private final GroupRepository repository;
    private GroupSyncCoordinator syncCoordinator;
    private GroupExpRuntime runtime;

    /** Creates a context wrapping a brand-new, empty {@link GroupRepository}. */
    public GroupExpServerContext() {
        this(new GroupRepository());
    }

    /** Creates a context wrapping the given, caller-owned {@link GroupRepository}. */
    public GroupExpServerContext(GroupRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository");
    }

    /**
     * @return this server's single {@link GroupRepository}; all group mutations should go through
     * it so dirty-tracking stays correct for a future persistence adapter
     */
    public GroupRepository repository() {
        return repository;
    }

    /**
     * Binds the {@link GroupSyncCoordinator} responsible for synchronizing this server's group
     * state to clients, and registers it to also receive this repository's group-deletion
     * notifications (see {@link GroupRepository#addGroupDeletedListener(java.util.function.Consumer)}),
     * so an explicit {@code groupDelete} is resynced to former members automatically without every
     * caller needing to remember to do so.
     */
    public void bindSyncCoordinator(GroupSyncCoordinator coordinator) {
        this.syncCoordinator = Objects.requireNonNull(coordinator, "coordinator");
        repository.addGroupDeletedListener(group -> coordinator.onGroupMembershipChanged(group.memberIds()));
    }

    /**
     * @return the currently bound {@link GroupSyncCoordinator}, if networking has been wired up
     */
    public Optional<GroupSyncCoordinator> syncCoordinator() {
        return Optional.ofNullable(syncCoordinator);
    }

    /**
     * Binds the {@link GroupExpRuntime} that composed this context, so loader hooks (lifecycle,
     * ticks, mob deaths, networking) can reach every server-authoritative service through the same
     * single seam commands already use. Only {@link GroupExpRuntime#start} should call this.
     */
    void bindRuntime(GroupExpRuntime newRuntime) {
        this.runtime = Objects.requireNonNull(newRuntime, "newRuntime");
    }

    /**
     * @return the {@link GroupExpRuntime} for this server, if one has been started; empty for a
     * bare context (e.g. one created on demand before, or without, runtime composition)
     */
    public Optional<GroupExpRuntime> runtime() {
        return Optional.ofNullable(runtime);
    }

    /**
     * Notifies every affected player that their group membership may have changed, via the bound
     * {@link GroupSyncCoordinator} (see {@link GroupSyncCoordinator#onGroupMembershipChanged(Iterable)}).
     * A no-op if no coordinator has been bound yet.
     *
     * @param affectedPlayerIds every player whose membership could have changed, e.g. a group's
     *                          members before and/or after a join or leave
     */
    public void notifyMembershipChanged(Iterable<UUID> affectedPlayerIds) {
        if (syncCoordinator != null) {
            syncCoordinator.onGroupMembershipChanged(affectedPlayerIds);
        }
    }
}
