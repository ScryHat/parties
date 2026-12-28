package com.groupexp.server;

import net.minecraft.server.MinecraftServer;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.WeakHashMap;

/**
 * Lazily creates and retrieves the single {@link GroupExpServerContext} for a given
 * {@code MinecraftServer} instance, so command code (and, later, other loader wiring) can reach
 * this server's {@link com.groupexp.persistence.group.GroupRepository} and
 * {@link com.groupexp.networking.sync.GroupSyncCoordinator} without any loader-specific plumbing.
 * <p>
 * Entries are held with weak keys so a context is naturally reclaimable once its owning server is
 * no longer reachable (e.g. between integrated-server sessions), without this class needing an
 * explicit shutdown hook. A future loader-integration lifecycle listener may still choose to call
 * {@link #remove(MinecraftServer)} eagerly on server stop to release memory promptly and, if the
 * repository has since been given a persistence-backed load/save adapter, ensure a clean handoff to
 * the next server instance.
 * <p>
 * {@code MinecraftServer} is vanilla, loader-neutral, and bundled by both Fabric and NeoForge, so
 * referencing it here does not violate the common module's loader-independence.
 */
public final class GroupExpServers {

    private static final Map<MinecraftServer, GroupExpServerContext> CONTEXTS = new WeakHashMap<>();

    private GroupExpServers() {
    }

    /**
     * Not used by {@code GroupCommands} or any other production caller: a placeholder context
     * created here is never wired to a repository, sync coordinator, or persistence, so silently
     * creating one for a server whose runtime has not started would let a command mutate a
     * throwaway context instead of failing clearly. Production code must use
     * {@link #find(MinecraftServer)} and reject the request if it is empty. This method remains
     * for isolated tests that need a context to exist without a full {@link GroupExpRuntime}.
     *
     * @return the existing context for {@code server}, or a newly created empty one if this is
     * the first request for that server instance
     */
    public static synchronized GroupExpServerContext contextFor(MinecraftServer server) {
        return CONTEXTS.computeIfAbsent(server, ignored -> new GroupExpServerContext());
    }

    /**
     * @return the context already bound for {@code server}, without ever creating one; empty before
     * {@link com.groupexp.server.GroupExpRuntime#start} has run (or after the server stopped)
     */
    public static synchronized Optional<GroupExpServerContext> find(MinecraftServer server) {
        return Optional.ofNullable(CONTEXTS.get(server));
    }

    /**
     * Binds a fully composed context for {@code server}, replacing any placeholder created earlier
     * by {@link #contextFor(MinecraftServer)}. Called once per server start by
     * {@link com.groupexp.server.GroupExpRuntime#start}, before players can connect or commands can
     * run, so every later caller sees the same loaded, networked context.
     */
    public static synchronized void bind(MinecraftServer server, GroupExpServerContext context) {
        CONTEXTS.put(Objects.requireNonNull(server, "server"), Objects.requireNonNull(context, "context"));
    }

    /**
     * Eagerly forgets the context associated with {@code server}, if any. Safe to call even if no
     * context was ever created for it.
     */
    public static synchronized void remove(MinecraftServer server) {
        CONTEXTS.remove(server);
    }
}
