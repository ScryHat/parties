package com.groupexp.client.privatexp;

import com.groupexp.networking.privatexp.PrivateXpRemoveReason;
import com.groupexp.networking.privatexp.sync.ClientPrivateXpStore.VisualState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Client-only renderer for private XP: draws the owner's -- and only the owner's -- assigned
 * experience as purely local particle effects at the authoritative position streamed by the server.
 * <p>
 * Nothing rendered here exists as an entity, so there is no public {@code ExperienceOrb} (or any
 * other shared entity) that could reveal one player's private XP to anyone else: the visuals are
 * created from {@link PrivateXpClientAccess#store()}, which is only ever fed by packets addressed
 * to this client.
 * <p>
 * {@link #renderWorld()} is driven by each loader's client world-render hook, but emission is keyed
 * off the client level's game time so the effect is identical regardless of frame rate, and a
 * render pass that happens twice within one tick emits nothing the second time. Because the server
 * coalesces movement into one payload every couple of ticks, each emission is drawn at a position
 * interpolated between the last two authoritative positions rather than at the raw latest one,
 * which keeps the trail continuous instead of stepping once per packet.
 * <p>
 * Also implements {@link PrivateXpVisualHook} so spawn/collect moments get their own immediate,
 * owner-only feedback (a burst, and the familiar pickup sound played locally) rather than waiting
 * for the next emission.
 */
public final class PrivateXpWorldRenderer implements PrivateXpVisualHook {

    public static final PrivateXpWorldRenderer INSTANCE = new PrivateXpWorldRenderer();

    /**
     * How many client ticks a position update is interpolated across, matching the server's
     * {@code PrivateXpSyncCoordinator#SEND_INTERVAL_TICKS} send cadence: the trail is drawn every
     * tick along the path between the last two authoritative positions instead of jumping once per
     * received payload.
     */
    private static final double INTERPOLATION_TICKS = 2.0;
    /** Beyond this distance the trail is skipped entirely; homing always brings it closer anyway. */
    private static final double MAX_RENDER_DISTANCE_BLOCKS = 96.0;
    private static final int SPAWN_BURST_PARTICLES = 8;

    private long lastEmittedGameTime = Long.MIN_VALUE;
    /** Client game time each allocation's latest position was applied at, for interpolation. */
    private final Map<UUID, Long> updatedAtGameTime = new HashMap<>();

    private PrivateXpWorldRenderer() {
    }

    /**
     * Emits this frame's private XP visuals. Safe to call every frame and cheap when the local
     * player owns nothing outstanding.
     */
    public void renderWorld() {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        if (level == null || minecraft.player == null) {
            return;
        }

        long gameTime = level.getGameTime();
        if (gameTime == lastEmittedGameTime) {
            // Already emitted for this tick: keeps the effect frame-rate independent.
            return;
        }
        lastEmittedGameTime = gameTime;

        String dimensionId = level.dimension().identifier().toString();
        for (VisualState visual : PrivateXpClientAccess.store().all()) {
            if (!visual.dimensionId().equals(dimensionId)) {
                // Left behind in another dimension; it stays reserved server-side until resumed.
                continue;
            }
            double alpha = interpolationAlpha(visual.allocationId(), gameTime);
            double x = visual.interpolatedX(alpha);
            double y = visual.interpolatedY(alpha);
            double z = visual.interpolatedZ(alpha);
            if (minecraft.player.distanceToSqr(x, y, z)
                    > MAX_RENDER_DISTANCE_BLOCKS * MAX_RENDER_DISTANCE_BLOCKS) {
                continue;
            }
            level.addParticle(particleFor(visual), x, y, z, 0.0, 0.0, 0.0);
        }
        forgetUnknownAllocations();
    }

    @Override
    public void onSpawn(VisualState state) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            return;
        }
        updatedAtGameTime.put(state.allocationId(), level.getGameTime());
        int count = Mth.clamp(state.amount(), 1, SPAWN_BURST_PARTICLES);
        for (int i = 0; i < count; i++) {
            level.addParticle(ParticleTypes.GLOW, state.x(), state.y() + 0.25, state.z(),
                    (level.getRandom().nextDouble() - 0.5) * 0.1,
                    level.getRandom().nextDouble() * 0.1,
                    (level.getRandom().nextDouble() - 0.5) * 0.1);
        }
    }

    @Override
    public void onUpdate(VisualState state) {
        // Continuous motion is drawn by renderWorld() from the store; all that is recorded here is
        // when this position arrived, so the trail can be interpolated toward it rather than snap.
        ClientLevel level = Minecraft.getInstance().level;
        if (level != null) {
            updatedAtGameTime.put(state.allocationId(), level.getGameTime());
        }
    }

    @Override
    public void onRemove(UUID allocationId, PrivateXpRemoveReason reason) {
        updatedAtGameTime.remove(allocationId);
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null || reason != PrivateXpRemoveReason.COLLECTED) {
            return;
        }
        // Played locally, so only the owner ever hears their own private XP being collected.
        level.playPlayerSound(SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.35f,
                0.9f + level.getRandom().nextFloat() * 0.2f);
    }

    private double interpolationAlpha(UUID allocationId, long gameTime) {
        Long updatedAt = updatedAtGameTime.get(allocationId);
        if (updatedAt == null) {
            return 1.0;
        }
        return Math.clamp((gameTime - updatedAt) / INTERPOLATION_TICKS, 0.0, 1.0);
    }

    /** Drops timing state for anything the store no longer knows about (e.g. after a reset). */
    private void forgetUnknownAllocations() {
        if (updatedAtGameTime.isEmpty()) {
            return;
        }
        updatedAtGameTime.keySet().removeIf(id -> PrivateXpClientAccess.store().find(id).isEmpty());
    }

    private static ParticleOptions particleFor(VisualState visual) {
        // Reserved allocations are parked waiting for their owner: shown dimmer/calmer than active ones.
        return visual.reserved() ? ParticleTypes.ENCHANT : ParticleTypes.GLOW;
    }
}
