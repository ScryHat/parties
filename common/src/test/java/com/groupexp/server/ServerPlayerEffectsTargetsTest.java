package com.groupexp.server;

import com.groupexp.networking.MemberEffect;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.LevelAccessor;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards the vanilla members {@link ServerPlayerEffects} reads when it turns a player's live status
 * effects into the loader-neutral DTOs the group sync coordinator broadcasts, so a Minecraft update
 * that renames or reshapes one of them fails this build instead of silently breaking effect
 * synchronization at runtime.
 * <p>
 * It also pins the numeric ranges the shared DTO validates against, so a vanilla change to the
 * amplifier bound cannot start silently clamping real effects.
 */
class ServerPlayerEffectsTargetsTest {

    @Test
    void theActiveEffectLookupStillExists() throws NoSuchMethodException {
        Method getActiveEffects = LivingEntity.class.getMethod("getActiveEffects");

        assertEquals(Collection.class, getActiveEffects.getReturnType());
    }

    @Test
    void everyEffectFieldThatIsSynchronizedStillExists() throws NoSuchMethodException {
        assertEquals(int.class, MobEffectInstance.class.getMethod("getAmplifier").getReturnType());
        assertEquals(int.class, MobEffectInstance.class.getMethod("getDuration").getReturnType());
        assertEquals(boolean.class, MobEffectInstance.class.getMethod("isAmbient").getReturnType());
        assertEquals(boolean.class, MobEffectInstance.class.getMethod("isInfiniteDuration").getReturnType());
        assertEquals(Holder.class, MobEffectInstance.class.getMethod("getEffect").getReturnType());
    }

    @Test
    void theRegistryIdentityUsedAsTheWireEffectIdStillExists() throws NoSuchMethodException {
        assertEquals(Optional.class, Holder.class.getMethod("unwrapKey").getReturnType());
        assertEquals(Identifier.class, ResourceKey.class.getMethod("identifier").getReturnType());
    }

    @Test
    void theGameTickClientsCountDownAgainstStillExists() throws NoSuchMethodException {
        // Server and client read the same globally shared clock, which is exactly why an absolute
        // end tick can be transported instead of a per-tick remaining duration.
        assertEquals(long.class, LevelAccessor.class.getMethod("getGameTime").getReturnType());
    }

    @Test
    void theTransportedAmplifierRangeStillCoversVanillas() {
        assertEquals(0, MobEffectInstance.MIN_AMPLIFIER);
        assertTrue(MemberEffect.MAX_AMPLIFIER >= MobEffectInstance.MAX_AMPLIFIER,
                "vanilla amplifiers must never have to be clamped away: vanilla allows up to "
                        + MobEffectInstance.MAX_AMPLIFIER);
    }

    @Test
    void infiniteDurationIsStillSignalledOutOfBandRatherThanAsALargeDuration() {
        // A negative sentinel is why the DTO carries an explicit infinite flag instead of trying to
        // transport MobEffectInstance#getDuration verbatim.
        assertTrue(MobEffectInstance.INFINITE_DURATION < 0);
    }
}
