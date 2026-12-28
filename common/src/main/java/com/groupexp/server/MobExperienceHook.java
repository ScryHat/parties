package com.groupexp.server;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;

/**
 * The single shared decision point both loaders route final mob-death XP through, so Fabric (which
 * has no XP event and therefore uses a narrowly scoped mixin) and NeoForge (which fires
 * {@code LivingExperienceDropEvent}) reach byte-for-byte the same outcome.
 * <p>
 * Each loader calls this <em>once</em> per death, at the point where the amount is already final --
 * after vanilla's enchantment processing and after any other mod has adjusted it -- and never
 * installs both paths, so no award can ever be counted twice. Idempotency is additionally enforced
 * inside {@code XpSplitService} via a per-death token, which makes even a replayed or re-entered
 * call harmless.
 */
public final class MobExperienceHook {

    private MobExperienceHook() {
    }

    /**
     * @param mob    the entity that just died
     * @param level  the server level the death happened in
     * @param x      the exact x the XP would have spawned at
     * @param y      the exact y the XP would have spawned at
     * @param z      the exact z the XP would have spawned at
     * @param amount the final XP amount, after every other adjustment
     * @return {@code true} if this mod took over the award and the caller must not spawn the
     * original public XP; {@code false} to preserve unchanged vanilla behavior
     */
    public static boolean interceptMobDeathExperience(
            LivingEntity mob, ServerLevel level, double x, double y, double z, int amount) {
        if (mob == null || level == null) {
            return false;
        }
        MinecraftServer server = level.getServer();
        if (server == null) {
            return false;
        }
        GroupExpRuntime runtime = GroupExpRuntime.of(server);
        if (runtime == null) {
            // No runtime for this server yet (or already stopped): vanilla behavior is the safe default.
            return false;
        }
        return runtime.handleMobDeathExperience(mob, ServerPlayerSnapshots.dimensionId(level), x, y, z, amount);
    }
}
