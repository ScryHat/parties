package com.groupexp.client.hud;

import com.groupexp.networking.MemberEffect;
import net.minecraft.client.gui.Hud;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.StringUtil;
import net.minecraft.world.effect.MobEffect;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Turns the loader-neutral {@link MemberEffect} DTOs the client store holds into something the HUD
 * can actually draw: the vanilla status-effect sprite for the effect, and its remaining duration as
 * text.
 * <p>
 * <b>Registry safety.</b> Effect ids arrive as plain strings and are never assumed to exist: they
 * are parsed with {@link Identifier#tryParse(String)} and looked up in the connected client's own
 * {@code minecraft:mob_effect} registry. An id this client has no effect registered for (a mod the
 * sender has and the receiver does not, a removed effect, a malformed namespace) resolves to
 * {@link Optional#empty()} and is skipped -- it never throws, never draws a missing-texture block,
 * and never counts towards the layout.
 * <p>
 * <b>Modded and resource-pack icons.</b> The sprite is produced by vanilla's own
 * {@link Hud#getMobEffectSprite(Holder)}, which maps a registered effect to the
 * {@code <namespace>:mob_effect/<path>} GUI sprite. Because that is exactly the sprite vanilla, mods
 * and resource packs supply and override, a modded effect's own icon -- or a resource pack's
 * replacement for a vanilla one -- is picked up automatically with no special handling here.
 * <p>
 * <b>Duration.</b> Remaining time is derived from the effect's synchronized absolute end tick and
 * the client's current level game tick, then formatted with vanilla's own
 * {@link StringUtil#formatTickDuration(int, float)} so it reads exactly like the durations in the
 * inventory effect list ({@code mm:ss}, or {@code hh:mm:ss} past an hour). Infinite effects use
 * vanilla's own {@code effect.duration.infinite} translation, so they show the same marker (and the
 * same localization) the rest of the game uses.
 */
final class GroupEffectIcons {

    /** Vanilla's translation key for an effect that never expires; renders as its infinity marker. */
    static final String INFINITE_DURATION_KEY = "effect.duration.infinite";

    /** Fallback tick rate when the level reports a nonsensical one (frozen/stepping worlds, mods). */
    static final float DEFAULT_TICKRATE = 20.0F;

    private GroupEffectIcons() {
    }

    /**
     * Looks up one effect id in a client registry.
     * <p>
     * The seam exists so the skip-on-unknown-id behavior is testable without a bootstrapped game
     * registry; production always passes {@code registry::get}.
     */
    @FunctionalInterface
    interface MobEffectLookup {

        Optional<Holder.Reference<MobEffect>> find(Identifier effectId);
    }

    /**
     * One effect, ready to draw.
     *
     * @param sprite     the GUI sprite id from {@link Hud#getMobEffectSprite(Holder)}
     * @param duration   the remaining-duration text
     * @param beneficial whether the effect helps its owner; {@code false} for an effect whose
     *                   registry entry is not bound yet, which only affects the duration text's color
     */
    record ResolvedEffect(Identifier sprite, Component duration, boolean beneficial) {

        ResolvedEffect {
            Objects.requireNonNull(sprite, "sprite");
            Objects.requireNonNull(duration, "duration");
        }
    }

    /**
     * @return the connected client's {@code minecraft:mob_effect} registry, or empty if the client
     * is not connected to a world with one (in which case no effects are drawn)
     */
    static Optional<Registry<MobEffect>> mobEffectRegistry(RegistryAccess registryAccess) {
        return registryAccess == null ? Optional.empty() : registryAccess.lookup(Registries.MOB_EFFECT);
    }

    /**
     * Resolves every effect that this client can actually draw, in the order given (which is the
     * canonical, deterministic order {@code MemberEffects#normalize} produced).
     *
     * @param effects         the member's currently active effects
     * @param lookup          the client registry lookup, normally {@code registry::get}
     * @param currentGameTick the client's current level game tick, used for the countdown
     * @param tickrate        the level's tick rate
     * @return the drawable effects; ids this client cannot resolve are simply absent
     */
    static List<ResolvedEffect> resolveAll(List<MemberEffect> effects, MobEffectLookup lookup, long currentGameTick,
            float tickrate) {
        Objects.requireNonNull(effects, "effects");
        Objects.requireNonNull(lookup, "lookup");
        if (effects.isEmpty()) {
            return List.of();
        }
        List<ResolvedEffect> resolved = new ArrayList<>(effects.size());
        for (MemberEffect effect : effects) {
            resolve(effect, lookup, currentGameTick, tickrate).ifPresent(resolved::add);
        }
        return List.copyOf(resolved);
    }

    /**
     * @return the drawable form of {@code effect}, or {@link Optional#empty()} if its id is
     * malformed or not registered on this client
     */
    static Optional<ResolvedEffect> resolve(MemberEffect effect, MobEffectLookup lookup, long currentGameTick,
            float tickrate) {
        Objects.requireNonNull(effect, "effect");
        Objects.requireNonNull(lookup, "lookup");
        Identifier effectId = Identifier.tryParse(effect.effectId());
        if (effectId == null) {
            return Optional.empty();
        }
        Optional<Holder.Reference<MobEffect>> holder = lookup.find(effectId);
        if (holder.isEmpty()) {
            return Optional.empty();
        }
        Holder.Reference<MobEffect> reference = holder.get();
        return Optional.of(new ResolvedEffect(Hud.getMobEffectSprite(reference),
                durationText(effect, currentGameTick, tickrate),
                reference.isBound() && reference.value().isBeneficial()));
    }

    /**
     * @param effect          the effect to describe
     * @param currentGameTick the client's current level game tick
     * @param tickrate        the level's tick rate
     * @return vanilla's infinite-duration marker for an infinite effect, otherwise the compact
     * {@code mm:ss}/{@code hh:mm:ss} remaining time
     */
    static Component durationText(MemberEffect effect, long currentGameTick, float tickrate) {
        Objects.requireNonNull(effect, "effect");
        int remaining = effect.remainingTicksAt(currentGameTick);
        if (remaining == MemberEffect.INFINITE_REMAINING_TICKS) {
            return Component.translatable(INFINITE_DURATION_KEY);
        }
        return Component.literal(formatRemaining(remaining, tickrate));
    }

    /**
     * @param remainingTicks remaining duration in ticks; negative values are treated as expired
     * @param tickrate       the level's tick rate
     * @return the same text vanilla shows for an effect's remaining duration
     */
    static String formatRemaining(int remainingTicks, float tickrate) {
        return StringUtil.formatTickDuration(Math.max(0, remainingTicks), safeTickrate(tickrate));
    }

    /**
     * @return {@code tickrate} if it is a usable positive rate, otherwise the vanilla default; a
     * frozen or stepping world can report zero, which would otherwise divide the duration by zero
     */
    static float safeTickrate(float tickrate) {
        return Float.isFinite(tickrate) && tickrate > 0.0F ? tickrate : DEFAULT_TICKRATE;
    }
}
