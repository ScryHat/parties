package com.groupexp.server;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards the two vanilla members both loaders' mob-XP interception is pinned to, so a Minecraft
 * update that renames or reshapes either one fails this build instead of failing at runtime.
 * <p>
 * Fabric wraps the {@code ExperienceOrb#award} call inside {@code LivingEntity#dropExperience}
 * with a MixinExtras {@code @WrapOperation} (see
 * {@code com.groupexp.mixin.LivingEntityExperienceMixin}, whose config uses
 * {@code defaultRequire: 1} so a missed injection is fatal), and NeoForge fires
 * {@code LivingExperienceDropEvent} at that same call site -- which is why
 * {@link MobExperienceHook} is handed exactly a level, a position and the final amount.
 */
class MobExperienceHookTargetsTest {

    @Test
    void theWrappedExperienceOrbAwardMethodStillExists() throws NoSuchMethodException {
        Method award = ExperienceOrb.class.getDeclaredMethod("award", ServerLevel.class, Vec3.class, int.class);

        assertTrue(Modifier.isStatic(award.getModifiers()), "the mixin wraps a static invocation");
        assertEquals(void.class, award.getReturnType());
    }

    @Test
    void theInjectedDropExperienceMethodStillExists() throws NoSuchMethodException {
        Method dropExperience = LivingEntity.class.getDeclaredMethod("dropExperience", ServerLevel.class, Entity.class);

        assertEquals(void.class, dropExperience.getReturnType());
        assertTrue(Modifier.isProtected(dropExperience.getModifiers()) || Modifier.isPublic(dropExperience.getModifiers()));
    }

    @Test
    void theKillerLookupUsedToDecideOwnershipStillExists() throws NoSuchMethodException {
        // GroupExpRuntime#resolveKiller reads this, and it is also what NeoForge's patched
        // dropExperience passes to LivingExperienceDropEvent, so both loaders credit the same player.
        Method lastHurtByPlayer = LivingEntity.class.getDeclaredMethod("getLastHurtByPlayer");

        assertEquals(net.minecraft.world.entity.player.Player.class, lastHurtByPlayer.getReturnType());
    }
}
