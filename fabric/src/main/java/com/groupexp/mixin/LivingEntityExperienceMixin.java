package com.groupexp.mixin;

import com.groupexp.server.MobExperienceHook;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Fabric-only interception of a mob's final death experience.
 * <p>
 * Fabric API exposes no experience-drop event (unlike NeoForge's {@code LivingExperienceDropEvent},
 * which this mod uses there instead), so a mixin is the only way to see the <em>final</em> amount.
 * The wrap operation sits on the single {@code ExperienceOrb#award} call inside
 * {@code LivingEntity#dropExperience}, which is reached only after every vanilla precondition has
 * passed and after {@code EnchantmentHelper#processMobExperience} (and therefore any other mod that
 * modifies the reward) has already run -- so the value handed to
 * {@link MobExperienceHook#interceptMobDeathExperience} is exactly what would have spawned.
 * <p>
 * This mixin is registered only in the Fabric module's mixin config, so the event-based NeoForge
 * path and this path can never both be active and double-award experience.
 * <p>
 * {@code @WrapOperation} (from MixinExtras, which Fabric Loader has bundled at runtime since
 * 0.14.22) is used instead of {@code @Redirect} because it composes: unlike a redirect, another
 * mod can wrap this same call site (or this one wrap another mod's) without either injector
 * silently overriding the other, while still guaranteeing exactly one interception per death here.
 * When the hook declines (not a player kill, no group, no eligible recipient, ...), the original
 * operation is invoked unchanged, preserving vanilla behavior exactly; it is only ever suppressed
 * after the hook has confirmed the private per-recipient orbs were successfully created.
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityExperienceMixin {

    @WrapOperation(
            method = "dropExperience",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/ExperienceOrb;award(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/phys/Vec3;I)V"))
    private void groupexp$splitFinalMobExperience(
            ServerLevel level, Vec3 pos, int amount, Operation<Void> original) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (MobExperienceHook.interceptMobDeathExperience(self, level, pos.x(), pos.y(), pos.z(), amount)) {
            return;
        }
        original.call(level, pos, amount);
    }
}
