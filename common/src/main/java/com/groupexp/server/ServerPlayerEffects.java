package com.groupexp.server;

import com.groupexp.networking.MemberEffect;
import com.groupexp.networking.MemberEffects;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Translates a connected player's live {@code MobEffectInstance}s into the loader-neutral
 * {@link MemberEffect} DTOs the group sync coordinator broadcasts, so nothing downstream of this
 * class touches Minecraft effect APIs.
 * <p>
 * Only currently connected players are ever read: an offline player has no entity and therefore no
 * live effects at all, which is why {@link ServerMemberStateLookup} reports an empty list for them
 * rather than a stale, permanently counting-down set.
 * <p>
 * Each effect is anchored to the player's own level game tick, so the absolute
 * {@link MemberEffect#endGameTick()} that ends up on the wire is expressed in exactly the clock the
 * receiving client already has, and a client can count the duration down without any further
 * packets. Effects whose registry key cannot be resolved (an unregistered, directly-held effect)
 * are skipped rather than transported with an unusable id.
 */
public final class ServerPlayerEffects {

    private ServerPlayerEffects() {
    }

    /**
     * @param player a currently connected player
     * @return that player's active effects, normalized and anchored to their level's game tick
     */
    public static List<MemberEffect> activeEffects(ServerPlayer player) {
        Objects.requireNonNull(player, "player");
        return activeEffects(player, player.level().getGameTime());
    }

    /**
     * @param entity          the entity to read effects from
     * @param currentGameTick the level game tick the effects are being observed at
     * @return the entity's active effects, normalized (see {@link MemberEffects#normalize})
     */
    public static List<MemberEffect> activeEffects(LivingEntity entity, long currentGameTick) {
        Objects.requireNonNull(entity, "entity");
        Collection<MobEffectInstance> active = entity.getActiveEffects();
        if (active.isEmpty()) {
            return List.of();
        }
        List<MemberEffect> effects = new ArrayList<>(active.size());
        for (MobEffectInstance instance : active) {
            MemberEffect effect = toMemberEffect(instance, currentGameTick);
            if (effect != null) {
                effects.add(effect);
            }
        }
        return MemberEffects.normalize(effects);
    }

    private static MemberEffect toMemberEffect(MobEffectInstance instance, long currentGameTick) {
        String effectId = effectId(instance);
        if (effectId == null) {
            return null;
        }
        int amplifier = Math.clamp(instance.getAmplifier(), 0, MemberEffect.MAX_AMPLIFIER);
        boolean ambient = instance.isAmbient();
        if (instance.isInfiniteDuration()) {
            return MemberEffect.infinite(effectId, amplifier, ambient);
        }
        int remainingTicks = Math.max(0, instance.getDuration());
        return MemberEffect.finite(effectId, amplifier, ambient, remainingTicks, Math.max(0L, currentGameTick));
    }

    /**
     * @return the effect's registry id, or {@code null} for an effect that is not registered (and so
     * cannot be meaningfully identified to any client)
     */
    private static String effectId(MobEffectInstance instance) {
        Holder<MobEffect> holder = instance.getEffect();
        Optional<ResourceKey<MobEffect>> key = holder.unwrapKey();
        return key.map(resourceKey -> resourceKey.identifier().toString()).orElse(null);
    }
}
