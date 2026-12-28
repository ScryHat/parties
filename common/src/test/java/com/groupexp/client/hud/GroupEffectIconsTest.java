package com.groupexp.client.hud;

import com.groupexp.client.hud.GroupEffectIcons.MobEffectLookup;
import com.groupexp.client.hud.GroupEffectIcons.ResolvedEffect;
import com.groupexp.networking.MemberEffect;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderOwner;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.StringUtil;
import net.minecraft.world.effect.MobEffect;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers turning synchronized effect DTOs into drawable sprites and duration text: the vanilla
 * sprite mapping (which is also what makes modded and resource-pack icons work), the vanilla
 * duration formatting, the infinite marker, the locally derived countdown, and -- most importantly
 * -- that an effect id this client cannot resolve is skipped instead of crashing the HUD.
 */
class GroupEffectIconsTest {

    private static final long NOW = 10_000L;
    private static final float TICKRATE = 20.0F;

    /**
     * A registry stand-in: only the ids handed to it exist, everything else resolves to empty, which
     * is exactly what a client sees for an effect from a mod it does not have.
     */
    private static MobEffectLookup lookupOf(String... registeredIds) {
        Map<Identifier, Holder.Reference<MobEffect>> registered = new java.util.LinkedHashMap<>();
        HolderOwner<MobEffect> owner = new HolderOwner<>() {
        };
        for (String id : registeredIds) {
            Identifier identifier = Identifier.parse(id);
            registered.put(identifier,
                    Holder.Reference.createStandAlone(owner, ResourceKey.create(Registries.MOB_EFFECT, identifier)));
        }
        return effectId -> Optional.ofNullable(registered.get(effectId));
    }

    @Test
    void resolvesARegisteredEffectToTheVanillaStatusEffectSprite() {
        MemberEffect effect = MemberEffect.finite("minecraft:speed", 0, false, 200, NOW);

        ResolvedEffect resolved = GroupEffectIcons.resolve(effect, lookupOf("minecraft:speed"), NOW, TICKRATE)
                .orElseThrow();

        // Vanilla's Hud#getMobEffectSprite maps an effect to <namespace>:mob_effect/<path>, which is
        // the sprite vanilla, resource packs and mods all supply -- hence modded icons work for free.
        assertEquals(Identifier.withDefaultNamespace("mob_effect/speed"), resolved.sprite());
        assertEquals("00:10", resolved.duration().getString());
    }

    @Test
    void resolvesAModdedEffectIdToThatModsOwnSprite() {
        MemberEffect effect = MemberEffect.infinite("some_mod:temporal_shift", 2, false);

        ResolvedEffect resolved = GroupEffectIcons
                .resolve(effect, lookupOf("some_mod:temporal_shift"), NOW, TICKRATE)
                .orElseThrow();

        assertEquals(Identifier.fromNamespaceAndPath("some_mod", "mob_effect/temporal_shift"), resolved.sprite());
    }

    @Test
    void skipsAnEffectIdThisClientHasNoRegistryEntryFor() {
        MemberEffect unknown = MemberEffect.finite("some_mod:unknown_effect", 0, false, 100, NOW);

        assertEquals(Optional.empty(), GroupEffectIcons.resolve(unknown, lookupOf("minecraft:speed"), NOW, TICKRATE));
    }

    @Test
    void skipsAnEffectIdThatIsNotEvenAValidIdentifier() {
        // The wire format accepts any well-formed namespaced-looking id so unknown mods stay
        // transportable; a namespace with a slash is still not a legal Identifier, and must be
        // rejected before it ever reaches a registry (Identifier.parse would throw).
        MemberEffect malformed = MemberEffect.finite("bad/namespace:effect", 0, false, 100, NOW);
        MobEffectLookup neverCalled = effectId -> {
            throw new AssertionError("a malformed id must never reach the registry, but got " + effectId);
        };

        assertEquals(Optional.empty(), GroupEffectIcons.resolve(malformed, neverCalled, NOW, TICKRATE));
    }

    @Test
    void resolvingASetKeepsOrderAndDropsOnlyTheUnresolvableOnes() {
        List<MemberEffect> effects = List.of(
                MemberEffect.finite("minecraft:speed", 0, false, 200, NOW),
                MemberEffect.finite("some_mod:unknown_effect", 0, false, 200, NOW),
                MemberEffect.infinite("minecraft:night_vision", 0, true));

        List<ResolvedEffect> resolved = GroupEffectIcons.resolveAll(effects,
                lookupOf("minecraft:speed", "minecraft:night_vision"), NOW, TICKRATE);

        assertEquals(2, resolved.size());
        assertEquals(Identifier.withDefaultNamespace("mob_effect/speed"), resolved.get(0).sprite());
        assertEquals(Identifier.withDefaultNamespace("mob_effect/night_vision"), resolved.get(1).sprite());
    }

    @Test
    void resolvingAnEmptySetAllocatesNothing() {
        assertSame(List.of(), GroupEffectIcons.resolveAll(List.of(), lookupOf("minecraft:speed"), NOW, TICKRATE));
    }

    @Test
    void anUnboundRegistryEntryStillDrawsAndIsNeverAskedForItsValue() {
        // A stand-alone reference has a key but no bound value; reading isBeneficial() off it would
        // throw, so the renderer must fall back instead of crashing mid-frame.
        ResolvedEffect resolved = GroupEffectIcons
                .resolve(MemberEffect.infinite("minecraft:speed", 0, false), lookupOf("minecraft:speed"), NOW, TICKRATE)
                .orElseThrow();

        assertFalse(resolved.beneficial());
    }

    @Test
    void formatsFiniteRemainingTimeExactlyLikeVanilla() {
        assertEquals("00:10", GroupEffectIcons.formatRemaining(200, TICKRATE));
        assertEquals("01:05", GroupEffectIcons.formatRemaining(65 * 20, TICKRATE));
        assertEquals("01:00:00", GroupEffectIcons.formatRemaining(3600 * 20, TICKRATE));
        assertEquals(StringUtil.formatTickDuration(1234, TICKRATE), GroupEffectIcons.formatRemaining(1234, TICKRATE));
    }

    @Test
    void treatsAnAlreadyExpiredDurationAsZero() {
        assertEquals("00:00", GroupEffectIcons.formatRemaining(0, TICKRATE));
        assertEquals("00:00", GroupEffectIcons.formatRemaining(-40, TICKRATE));
    }

    @Test
    void fallsBackToTheVanillaTickRateWhenTheLevelReportsAnUnusableOne() {
        assertEquals(GroupEffectIcons.DEFAULT_TICKRATE, GroupEffectIcons.safeTickrate(0.0F));
        assertEquals(GroupEffectIcons.DEFAULT_TICKRATE, GroupEffectIcons.safeTickrate(-5.0F));
        assertEquals(GroupEffectIcons.DEFAULT_TICKRATE, GroupEffectIcons.safeTickrate(Float.NaN));
        assertEquals(GroupEffectIcons.DEFAULT_TICKRATE, GroupEffectIcons.safeTickrate(Float.POSITIVE_INFINITY));
        assertEquals(10.0F, GroupEffectIcons.safeTickrate(10.0F));
        assertEquals("00:20", GroupEffectIcons.formatRemaining(200, 10.0F));
        assertEquals("00:10", GroupEffectIcons.formatRemaining(200, 0.0F));
    }

    @Test
    void usesVanillasOwnInfiniteMarkerForAnInfiniteEffect() {
        Component duration = GroupEffectIcons.durationText(MemberEffect.infinite("minecraft:speed", 0, false), NOW,
                TICKRATE);

        TranslatableContents contents = assertInstanceOf(TranslatableContents.class, duration.getContents());
        assertEquals(GroupEffectIcons.INFINITE_DURATION_KEY, contents.getKey());
        assertEquals("effect.duration.infinite", contents.getKey());
    }

    @Test
    void countsTheRemainingDurationDownAgainstTheClientsOwnGameTick() {
        MemberEffect effect = MemberEffect.finite("minecraft:regeneration", 0, false, 20 * 30, NOW);

        assertEquals("00:30", GroupEffectIcons.durationText(effect, NOW, TICKRATE).getString());
        assertEquals("00:20", GroupEffectIcons.durationText(effect, NOW + 20 * 10, TICKRATE).getString());
        assertEquals("00:00", GroupEffectIcons.durationText(effect, NOW + 20 * 30, TICKRATE).getString());
        assertEquals("00:00", GroupEffectIcons.durationText(effect, NOW + 20 * 999, TICKRATE).getString());
    }

    @Test
    void hasNoRegistryToLookInWhenTheClientIsNotConnected() {
        assertTrue(GroupEffectIcons.mobEffectRegistry(null).isEmpty());
    }
}
