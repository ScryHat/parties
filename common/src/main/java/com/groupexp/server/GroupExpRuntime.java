package com.groupexp.server;

import com.groupexp.Constants;
import com.groupexp.config.GroupExpConfig;
import com.groupexp.group.Group;
import com.groupexp.networking.GroupSyncTransport;
import com.groupexp.networking.privatexp.PrivateXpTransport;
import com.groupexp.networking.privatexp.sync.PrivateXpSyncCoordinator;
import com.groupexp.networking.sync.GroupSyncCoordinator;
import com.groupexp.persistence.group.GroupRepository;
import com.groupexp.persistence.minecraft.GroupExpWorldStorage;
import com.groupexp.persistence.privatexp.PrivateXpRepository;
import com.groupexp.xp.PlayerSnapshot;
import com.groupexp.xp.XpAllocation;
import com.groupexp.xp.XpDropEvent;
import com.groupexp.xp.XpSourceKind;
import com.groupexp.xp.XpSplitDecision;
import com.groupexp.xp.XpSplitOutcome;
import com.groupexp.xp.XpSplitService;
import com.groupexp.xp.privatexp.PrivateXpAllocation;
import com.groupexp.xp.privatexp.PrivateXpCollectResult;
import com.groupexp.xp.privatexp.PrivateXpService;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * The per-{@code MinecraftServer} composition root: it owns every server-authoritative service this
 * mod needs, wires them to each other, and gives both loaders one identical set of entry points to
 * call from their own lifecycle/tick/death/networking hooks.
 * <p>
 * Everything loader-specific stays outside this class -- it is handed a {@link GroupSyncTransport}
 * and a {@link PrivateXpTransport} at construction and never talks to Fabric or NeoForge APIs -- so
 * Fabric and NeoForge behave identically by construction rather than by parallel implementations.
 * <p>
 * Ownership and ordering, all established in {@link #start}:
 * <ol>
 *     <li>{@link GroupRepository} and {@link PrivateXpRepository} are created and loaded <em>once</em>
 *     from this world's authoritative saved data. Loading replaces the underlying services, so it
 *     must happen before anything captures a reference to them.</li>
 *     <li>{@link GroupSyncCoordinator}, {@link XpSplitService}, and {@link PrivateXpSyncCoordinator}
 *     are then built over the loaded services.</li>
 *     <li>The coordinator is bound into the {@link GroupExpServerContext} that
 *     {@code GroupCommands} reaches through {@link GroupExpServers}, so command-driven membership
 *     changes resync automatically; deleting a group additionally invalidates its members'
 *     outstanding private XP.</li>
 * </ol>
 * Not thread-safe: every method must be called on the server thread, consistent with the services
 * it wraps.
 */
public final class GroupExpRuntime {

    /** How often outstanding state is flushed into vanilla's saved data, in server ticks. */
    private static final int SAVE_INTERVAL_TICKS = 100;

    /**
     * How often online players' status effects are re-read, in server ticks. Effects only change on
     * discrete events (applied, removed, refreshed), so a quarter-second scan is far more resolution
     * than a viewer can notice while costing a fraction of the per-tick work; whether a scan turns
     * into an actual packet is then decided by {@link GroupSyncCoordinator}, which stays silent for
     * a plain countdown. Login, respawn, and dimension changes push immediately and do not wait for
     * the next scan.
     */
    private static final int EFFECT_SCAN_INTERVAL_TICKS = 5;

    private final MinecraftServer server;
    private final GroupExpServerContext context;
    private final GroupExpConfig config;
    private final GroupRepository groupRepository;
    private final GroupSyncCoordinator syncCoordinator;
    private final XpSplitService xpSplitService;
    private final PrivateXpRepository privateXpRepository;
    private final PrivateXpSyncCoordinator privateXpCoordinator;

    private final Map<UUID, float[]> lastBroadcastHealth = new HashMap<>();

    private int ticksSinceSave;
    private int ticksSinceEffectScan;
    private boolean stopped;

    private GroupExpRuntime(MinecraftServer server, GroupExpConfig config, GroupSyncTransport groupTransport,
            PrivateXpTransport privateXpTransport) {
        this.server = Objects.requireNonNull(server, "server");
        this.config = Objects.requireNonNull(config, "config");
        Objects.requireNonNull(groupTransport, "groupTransport");
        Objects.requireNonNull(privateXpTransport, "privateXpTransport");

        this.groupRepository = new GroupRepository();
        GroupExpWorldStorage.loadGroups(server, groupRepository);

        this.privateXpRepository = new PrivateXpRepository();
        GroupExpWorldStorage.loadPrivateXp(server, privateXpRepository);

        this.context = new GroupExpServerContext(groupRepository);
        this.syncCoordinator = new GroupSyncCoordinator(
                groupRepository.service(), groupTransport, new ServerMemberStateLookup(server, groupRepository));
        this.xpSplitService = new XpSplitService(groupRepository.service());
        this.privateXpCoordinator = new PrivateXpSyncCoordinator(privateXpRepository.service(), privateXpTransport);

        context.bindSyncCoordinator(syncCoordinator);
        context.bindRuntime(this);
        groupRepository.addGroupDeletedListener(this::onGroupDeleted);
    }

    /**
     * Builds this server's runtime, binds it so {@code GroupCommands} (and both loaders' hooks) can
     * find it via {@link GroupExpServers#find(MinecraftServer)}, and returns it.
     *
     * @throws com.groupexp.persistence.group.GroupPersistenceException      if stored group data is
     *                                                                       from a newer build
     * @throws com.groupexp.persistence.privatexp.PrivateXpPersistenceException if stored private XP
     *                                                                          data is from a newer
     *                                                                          build
     */
    public static GroupExpRuntime start(MinecraftServer server, GroupExpConfig config,
            GroupSyncTransport groupTransport, PrivateXpTransport privateXpTransport) {
        GroupExpRuntime runtime = new GroupExpRuntime(server, config, groupTransport, privateXpTransport);
        GroupExpServers.bind(server, runtime.context);
        Constants.LOG.info(
                "Group Experience runtime ready: {} group(s), {} outstanding private XP allocation(s), "
                        + "sharing radius {} blocks, magnet {}x, reservation {}s",
                runtime.groupRepository.groupCount(), runtime.privateXpRepository.count(),
                config.sharingRadiusBlocks(), config.xpMagnetSpeedMultiplier(), config.reservationLifetimeSeconds());
        return runtime;
    }

    /** @return the currently bound runtime for {@code server}, or {@code null} if there is none */
    public static GroupExpRuntime of(MinecraftServer server) {
        return GroupExpServers.find(server).flatMap(GroupExpServerContext::runtime).orElse(null);
    }

    public GroupExpServerContext context() {
        return context;
    }

    public GroupExpConfig config() {
        return config;
    }

    public GroupRepository groupRepository() {
        return groupRepository;
    }

    public PrivateXpRepository privateXpRepository() {
        return privateXpRepository;
    }

    // ---- player lifecycle ----

    /**
     * A player finished connecting: refresh their cached display name and skin, send them a full
     * group snapshot, tell their group they are online, where they are, and which status effects
     * they arrived with, and rebuild their private XP visuals.
     */
    public void onPlayerJoin(ServerPlayer player) {
        UUID playerId = player.getUUID();
        refreshCachedProfile(player);
        syncCoordinator.onPlayerLogin(playerId, ServerPlayerSnapshots.dimensionId(player));
        syncCoordinator.onPlayerProfileChanged(playerId);
        publishEffects(player);
        privateXpCoordinator.onPlayerLogin(playerId);
        privateXpCoordinator.resendSpawns(playerId);
        lastBroadcastHealth.remove(playerId);
    }

    /** A player disconnected: tell their group and drop every per-connection cache. */
    public void onPlayerLeave(ServerPlayer player) {
        UUID playerId = player.getUUID();
        syncCoordinator.onPlayerLogout(playerId);
        privateXpCoordinator.onPlayerLogout(playerId);
        lastBroadcastHealth.remove(playerId);
    }

    /**
     * A player respawned: fully resync their own view, tell their group about the effects they came
     * back with (death clears them), and rebuild their private XP visuals.
     */
    public void onPlayerRespawn(ServerPlayer player) {
        UUID playerId = player.getUUID();
        syncCoordinator.onPlayerRespawn(playerId);
        publishEffects(player);
        privateXpCoordinator.resendSpawns(playerId);
        lastBroadcastHealth.remove(playerId);
    }

    /**
     * A player changed dimension: resync their own view, re-anchor their effects for their group,
     * and rebuild their private XP visuals.
     */
    public void onPlayerChangedDimension(ServerPlayer player) {
        UUID playerId = player.getUUID();
        syncCoordinator.onPlayerDimensionChanged(playerId, ServerPlayerSnapshots.dimensionId(player));
        publishEffects(player);
        privateXpCoordinator.resendSpawns(playerId);
    }

    // ---- per-tick server work ----

    /**
     * One server tick's worth of work: publish health changes, periodically re-scan status effects,
     * flush coalesced group updates, home and expire private XP, collect anything now in reach, and
     * periodically persist.
     */
    public void tick() {
        if (stopped) {
            return;
        }
        long now = System.currentTimeMillis();

        publishHealthChanges(now);
        if (++ticksSinceEffectScan >= EFFECT_SCAN_INTERVAL_TICKS) {
            ticksSinceEffectScan = 0;
            publishEffectChanges(now);
        }
        syncCoordinator.tick(now);
        tickPrivateXp(now);

        if (++ticksSinceSave >= SAVE_INTERVAL_TICKS) {
            ticksSinceSave = 0;
            flush();
        }
    }

    private void publishHealthChanges(long nowEpochMillis) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            float health = Math.max(0f, player.getHealth());
            float maxHealth = Math.max(0f, player.getMaxHealth());
            float[] previous = lastBroadcastHealth.get(player.getUUID());
            if (previous != null && previous[0] == health && previous[1] == maxHealth) {
                continue;
            }
            lastBroadcastHealth.put(player.getUUID(), new float[] {health, maxHealth});
            syncCoordinator.onPlayerHealthChanged(player.getUUID(), health, maxHealth, nowEpochMillis);
        }
    }

    /**
     * Offers every online player's current effects to the coordinator, which broadcasts only the
     * ones that materially changed. This is deliberately a plain re-read rather than an event hook:
     * effects are changed by vanilla, commands, and any number of mods, and re-reading the
     * authoritative state cannot miss a source or double-count one. It never turns into per-tick
     * traffic, because clients count effects down themselves from the synchronized end tick.
     */
    private void publishEffectChanges(long nowEpochMillis) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            syncCoordinator.onPlayerEffectsChanged(
                    player.getUUID(), ServerPlayerEffects.activeEffects(player), nowEpochMillis);
        }
    }

    /** Publishes one player's effects right away, for events that must not wait for the next scan. */
    private void publishEffects(ServerPlayer player) {
        syncCoordinator.onPlayerEffectsChanged(
                player.getUUID(), ServerPlayerEffects.activeEffects(player), System.currentTimeMillis());
    }

    private void tickPrivateXp(long nowEpochMillis) {
        if (privateXpRepository.count() == 0) {
            return;
        }
        Map<UUID, PlayerSnapshot> snapshots = ServerPlayerSnapshots.onlineSnapshots(server);
        PrivateXpService.TickReport report = privateXpCoordinator.tick(snapshots, config, nowEpochMillis);
        if (!report.isEmpty()) {
            privateXpRepository.markDirty();
        }
        awardAutoCollected(report.autoCollected());
        collectReachableAllocations(snapshots, nowEpochMillis);
    }

    /**
     * Grants allocations the service auto-collected because they hit their bounded lifetime while
     * their owner was reachable. Awarding here (rather than discarding) is what keeps that bound
     * from ever destroying experience: the full recorded amount still reaches the one player it was
     * assigned to, exactly as if they had walked into it.
     */
    private void awardAutoCollected(List<PrivateXpAllocation> autoCollected) {
        for (PrivateXpAllocation allocation : autoCollected) {
            ServerPlayer owner = server.getPlayerList().getPlayer(allocation.ownerId());
            if (owner == null) {
                // Only reachable owners are ever auto-collected, so this means they disconnected
                // between the snapshot and now; the allocation is already gone, so say so loudly.
                Constants.LOG.warn("Private XP allocation {} auto-collected for {}, but that player is no longer"
                        + " connected; {} point(s) could not be awarded", allocation.allocationId(),
                        allocation.ownerId(), allocation.amount());
                continue;
            }
            owner.giveExperiencePoints(allocation.amount());
        }
    }

    /**
     * Server-authoritative, exclusive collection: only players who actually own something are
     * considered at all (via the private XP service's owner index), only the allocations they
     * personally own are examined, and {@code PrivateXpService} independently re-checks ownership,
     * reachability, and distance before releasing one. A collected allocation grants its owner
     * exactly the recorded amount -- no rounding, no orb, and nothing visible to anyone else.
     */
    private void collectReachableAllocations(Map<UUID, PlayerSnapshot> snapshots, long nowEpochMillis) {
        for (UUID ownerId : privateXpRepository.ownerIds()) {
            PlayerSnapshot snapshot = snapshots.get(ownerId);
            if (snapshot == null) {
                continue;
            }
            ServerPlayer player = server.getPlayerList().getPlayer(ownerId);
            if (player == null) {
                continue;
            }
            for (PrivateXpAllocation allocation : privateXpRepository.allocationsForOwner(ownerId)) {
                PrivateXpCollectResult result =
                        privateXpCoordinator.attemptCollect(allocation.allocationId(), ownerId, snapshot, nowEpochMillis);
                if (!result.isSuccess()) {
                    continue;
                }
                privateXpRepository.markDirty();
                player.giveExperiencePoints(result.allocation().amount());
            }
        }
    }

    // ---- mob death XP ----

    /**
     * Decides what happens to one mob's final death XP, after vanilla and every other mod have
     * settled on the amount.
     * <p>
     * The award is only ever intercepted for a player-caused kill of a non-player mob. The idempotency
     * token is derived from the dying entity's own UUID and dimension, so a replayed or re-entered
     * call for the same death is recognised and never double-splits. The original public orb is
     * suppressed only once every private allocation for that split has actually been created
     * (or the event was already handled); every other outcome falls through to unchanged vanilla
     * behavior.
     *
     * @param mob         the entity that just died
     * @param dimensionId the canonical id of the dimension the death happened in
     * @param originX     the exact x the XP would have spawned at
     * @param originY     the exact y the XP would have spawned at
     * @param originZ     the exact z the XP would have spawned at
     * @param amount      the final XP amount vanilla (and any other mod) settled on
     * @return {@code true} if this mod fully handled the award and the caller must <em>not</em>
     * spawn the original public XP; {@code false} to preserve vanilla behavior
     */
    public boolean handleMobDeathExperience(LivingEntity mob, String dimensionId, double originX, double originY,
            double originZ, int amount) {
        Objects.requireNonNull(mob, "mob");
        Objects.requireNonNull(dimensionId, "dimensionId");
        if (stopped || amount <= 0) {
            return false;
        }

        ServerPlayer killer = resolveKiller(mob);
        if (killer == null) {
            return false;
        }

        XpDropEvent event = new XpDropEvent(
                killer.getUUID(), XpSourceKind.MOB_KILL, dimensionId, originX, originY, originZ, amount,
                eventToken(mob, dimensionId));

        XpSplitDecision decision =
                xpSplitService.resolve(event, ServerPlayerSnapshots.onlineSnapshots(server).values(), config);
        if (decision.outcome() == XpSplitOutcome.DUPLICATE_EVENT) {
            // Already resolved once for this exact death: reproduce that first decision rather than
            // awarding twice (if it was split) or deleting XP vanilla would have dropped (if not).
            return decision.suppressOriginalSpawn();
        }
        if (!decision.suppressOriginalSpawn()) {
            return false;
        }

        long now = System.currentTimeMillis();
        List<PrivateXpAllocation> created = new ArrayList<>(decision.allocations().size());
        for (XpAllocation allocation : decision.allocations()) {
            created.add(privateXpCoordinator.createAndSpawn(
                    allocation.recipientId(), allocation.amount(), dimensionId, originX, originY, originZ, now));
        }
        if (created.size() != decision.allocations().size()) {
            // Defensive only: never suppress the public orb unless every private replacement exists.
            for (PrivateXpAllocation allocation : created) {
                privateXpCoordinator.invalidate(allocation.allocationId());
            }
            privateXpRepository.markDirty();
            return false;
        }

        privateXpRepository.markDirty();
        // Resolving a split advanced this group's remainder rotation cursor directly on the shared
        // GroupService, which is persisted group state.
        groupRepository.markDirty();
        return true;
    }

    /**
     * @return the player credited with this kill if -- and only if -- a connected player killed a
     * non-player mob; {@code null} in every other case, which preserves vanilla behavior
     */
    private ServerPlayer resolveKiller(LivingEntity mob) {
        if (mob instanceof net.minecraft.world.entity.player.Player) {
            return null;
        }
        if (!(mob.getLastHurtByPlayer() instanceof ServerPlayer killer)) {
            return null;
        }
        return server.getPlayerList().getPlayer(killer.getUUID()) == null ? null : killer;
    }

    /**
     * A stable, per-death idempotency token. An entity UUID is unique and a given entity only dies
     * once, so the same death always produces the same token no matter which loader hook observed it
     * or how many times that hook fires.
     */
    private static String eventToken(LivingEntity mob, String dimensionId) {
        return "death:" + dimensionId + ':' + mob.getUUID();
    }

    // ---- group lifecycle ----

    /**
     * An explicit {@code groupDelete} (or a group emptying out) removed a group: every former
     * member's outstanding private XP loses the context that justified it, so it is discarded and
     * their clients are told to remove the visuals. Client resync itself is already handled by the
     * {@link GroupSyncCoordinator} bound into {@link GroupExpServerContext}.
     */
    private void onGroupDeleted(Group group) {
        boolean removedAny = false;
        for (UUID memberId : group.memberIds()) {
            if (!privateXpRepository.allocationsForOwner(memberId).isEmpty()) {
                privateXpCoordinator.invalidateAllForOwner(memberId);
                removedAny = true;
            }
        }
        if (removedAny) {
            privateXpRepository.markDirty();
        }
    }

    // ---- shutdown ----

    /** Writes any pending state into vanilla's saved data. Cheap and a no-op when nothing changed. */
    public void flush() {
        GroupExpWorldStorage.saveGroupsIfDirty(server, groupRepository);
        GroupExpWorldStorage.savePrivateXpIfDirty(server, privateXpRepository);
    }

    /**
     * The server is stopping: flush everything one last time and unbind, so nothing outlives the
     * server instance and the next world starts from a clean slate.
     */
    public void stop() {
        if (stopped) {
            return;
        }
        stopped = true;
        flush();
        GroupExpServers.remove(server);
        Constants.LOG.info("Group Experience runtime stopped and flushed for this world");
    }

    private void refreshCachedProfile(ServerPlayer player) {
        GameProfile profile = player.getGameProfile();
        String currentName = profile.name();
        if (currentName == null || currentName.isBlank()) {
            return;
        }
        // Caching the live skin here (not just the name) is what lets the HUD keep drawing this
        // member's real, dimmed face after they disconnect, even if they were added to the group
        // while offline and their textures could not be resolved back then.
        Property textures = MemberProfiles.texturesProperty(profile);
        // Fails harmlessly (and without dirtying anything) when the player is not in a group.
        groupRepository.updateMemberProfile(
                player.getUUID(),
                currentName,
                textures == null ? null : textures.value(),
                textures == null ? null : textures.signature(),
                System.currentTimeMillis());
    }
}
