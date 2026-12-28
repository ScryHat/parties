package com.groupexp.networking;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the effect DTO itself: the timing model clients count down with, the normalization that
 * makes two logically identical effect sets compare (and fingerprint) equal, and the validation
 * that keeps malformed data off the wire while still tolerating registry ids this build has never
 * heard of.
 */
class MemberEffectTest {

    private static final String SPEED = "minecraft:speed";
    private static final String MODDED = "some_mod:arcane_haste";

    @Test
    void aFiniteEffectAnchorsItsEndTickToTheObservedGameTick() {
        MemberEffect effect = MemberEffect.finite(SPEED, 0, false, 200, 1_000L);

        assertEquals(1_200L, effect.endGameTick());
        assertEquals(200, effect.remainingTicks());
        assertFalse(effect.infinite());
    }

    @Test
    void remainingDurationIsDerivedFromTheEndTickWithoutAnyFurtherPackets() {
        MemberEffect effect = MemberEffect.finite(SPEED, 0, false, 200, 1_000L);

        assertEquals(200, effect.remainingTicksAt(1_000L));
        assertEquals(150, effect.remainingTicksAt(1_050L));
        assertEquals(1, effect.remainingTicksAt(1_199L));
        assertEquals(0, effect.remainingTicksAt(1_200L), "an effect that just ran out has nothing left");
        assertEquals(0, effect.remainingTicksAt(9_999L), "the countdown never goes negative");
    }

    @Test
    void anExpiredEffectIsRecognizedLocallyEvenWithoutANewerUpdate() {
        MemberEffect effect = MemberEffect.finite(SPEED, 0, false, 40, 100L);

        assertFalse(effect.isExpiredAt(139L));
        assertTrue(effect.isExpiredAt(140L));
        assertTrue(effect.isExpiredAt(1_000L));
    }

    @Test
    void anInfiniteEffectNeverCountsDownAndIsNormalizedToOneRepresentation() {
        MemberEffect infinite = MemberEffect.infinite(SPEED, 2, true);
        MemberEffect fromRawTiming = new MemberEffect(SPEED, 2, true, true, 987, 654_321L);

        assertEquals(MemberEffect.INFINITE_REMAINING_TICKS, infinite.remainingTicksAt(0L));
        assertEquals(MemberEffect.INFINITE_REMAINING_TICKS, infinite.remainingTicksAt(Long.MAX_VALUE));
        assertFalse(infinite.isExpiredAt(Long.MAX_VALUE));
        assertEquals(0, fromRawTiming.remainingTicks(), "an infinite effect carries no stale duration");
        assertEquals(0L, fromRawTiming.endGameTick());
        assertEquals(infinite, fromRawTiming, "timing must not distinguish two infinite effects");
    }

    @Test
    void unknownRegistryIdsAreCarriedVerbatim() {
        MemberEffect effect = MemberEffect.finite(MODDED, 3, false, 100, 5L);

        assertEquals(MODDED, effect.effectId());
        assertEquals(3, effect.amplifier());
    }

    @Test
    void malformedEffectDataIsRejected() {
        assertThrows(NullPointerException.class, () -> MemberEffect.infinite(null, 0, false));
        assertThrows(IllegalArgumentException.class, () -> MemberEffect.infinite("   ", 0, false));
        assertThrows(IllegalArgumentException.class, () -> MemberEffect.infinite("minecraft:speed extra", 0, false));
        assertThrows(IllegalArgumentException.class, () -> MemberEffect.infinite("Minecraft:Speed", 0, false));
        assertThrows(IllegalArgumentException.class, () -> MemberEffect.infinite("a:b:c", 0, false));
        assertThrows(IllegalArgumentException.class, () -> MemberEffect.infinite(":speed", 0, false));
        assertThrows(IllegalArgumentException.class,
                () -> MemberEffect.infinite("m:" + "x".repeat(MemberEffect.MAX_EFFECT_ID_LENGTH), 0, false));
        assertThrows(IllegalArgumentException.class, () -> MemberEffect.infinite(SPEED, -1, false));
        assertThrows(IllegalArgumentException.class,
                () -> MemberEffect.infinite(SPEED, MemberEffect.MAX_AMPLIFIER + 1, false));
        assertThrows(IllegalArgumentException.class, () -> MemberEffect.finite(SPEED, 0, false, -1, 10L));
        assertThrows(IllegalArgumentException.class, () -> MemberEffect.finite(SPEED, 0, false, 10, -1L));
        assertThrows(IllegalArgumentException.class, () -> new MemberEffect(SPEED, 0, false, false, 10, -5L));
    }

    @Test
    void normalizationOrdersDeterministicallyAndCollapsesDuplicateEffectIds() {
        MemberEffect weakSpeed = MemberEffect.finite(SPEED, 0, false, 100, 0L);
        MemberEffect strongSpeed = MemberEffect.finite(SPEED, 4, false, 100, 0L);
        MemberEffect modded = MemberEffect.infinite(MODDED, 0, false);

        List<MemberEffect> normalized = MemberEffects.normalize(List.of(weakSpeed, modded, strongSpeed));

        assertEquals(List.of(SPEED, MODDED), normalized.stream().map(MemberEffect::effectId).toList());
        assertEquals(4, normalized.get(0).amplifier(), "the strongest instance of an effect wins");
        assertEquals(normalized, MemberEffects.normalize(List.of(strongSpeed, weakSpeed, modded)),
                "input order must not change the canonical form");
        assertThrows(UnsupportedOperationException.class, normalized::clear);
    }

    @Test
    void normalizationBoundsHowMuchOneMemberCanEverPutOnTheWire() {
        List<MemberEffect> tooMany = new ArrayList<>();
        for (int i = 0; i < MemberEffects.MAX_EFFECTS_PER_MEMBER + 10; i++) {
            tooMany.add(MemberEffect.infinite("mod:effect_" + i, 0, false));
        }

        assertEquals(MemberEffects.MAX_EFFECTS_PER_MEMBER, MemberEffects.normalize(tooMany).size());
        assertThrows(NullPointerException.class, () -> MemberEffects.normalize(java.util.Arrays.asList(
                MemberEffect.infinite(SPEED, 0, false), null)));
    }

    @Test
    void fingerprintsIgnoreTimingButNotIdentity() {
        List<MemberEffect> atTickZero = MemberEffects.normalize(List.of(MemberEffect.finite(SPEED, 1, false, 200, 0L)));
        List<MemberEffect> laterButSameEnd =
                MemberEffects.normalize(List.of(MemberEffect.finite(SPEED, 1, false, 100, 100L)));

        assertEquals(MemberEffects.fingerprint(atTickZero), MemberEffects.fingerprint(laterButSameEnd),
                "a plain countdown must not change the fingerprint");
        assertNotEquals(MemberEffects.fingerprint(atTickZero),
                MemberEffects.fingerprint(MemberEffects.normalize(List.of(
                        MemberEffect.finite(SPEED, 2, false, 200, 0L)))),
                "a stronger amplifier is a different state");
        assertNotEquals(MemberEffects.fingerprint(atTickZero),
                MemberEffects.fingerprint(MemberEffects.normalize(List.of(
                        MemberEffect.finite(SPEED, 1, true, 200, 0L)))),
                "an ambient effect is a different state");
        assertNotEquals(MemberEffects.fingerprint(atTickZero),
                MemberEffects.fingerprint(MemberEffects.normalize(List.of(MemberEffect.infinite(SPEED, 1, false)))),
                "an infinite effect is a different state");
        assertEquals("", MemberEffects.fingerprint(List.of()));
    }

    @Test
    void materialDifferenceIgnoresCountdownButCatchesRefreshesAndRoster() {
        List<MemberEffect> known = MemberEffects.normalize(List.of(MemberEffect.finite(SPEED, 0, false, 600, 0L)));
        List<MemberEffect> countedDown =
                MemberEffects.normalize(List.of(MemberEffect.finite(SPEED, 0, false, 300, 300L)));
        List<MemberEffect> refreshed =
                MemberEffects.normalize(List.of(MemberEffect.finite(SPEED, 0, false, 600, 300L)));
        List<MemberEffect> slightlyDrifted =
                MemberEffects.normalize(List.of(MemberEffect.finite(SPEED, 0, false, 302, 300L)));

        assertFalse(MemberEffects.materiallyDiffers(known, countedDown, 20));
        assertFalse(MemberEffects.materiallyDiffers(known, slightlyDrifted, 20),
                "a couple of ticks of clock jitter is left to the client's own countdown");
        assertTrue(MemberEffects.materiallyDiffers(known, refreshed, 20), "a refreshed duration is worth a packet");
        assertTrue(MemberEffects.materiallyDiffers(known, List.of(), 20), "losing every effect is worth a packet");
        assertTrue(MemberEffects.materiallyDiffers(List.of(), known, 20), "gaining an effect is worth a packet");
        assertThrows(IllegalArgumentException.class, () -> MemberEffects.materiallyDiffers(known, countedDown, -1));
    }

    @Test
    void activeAtDropsEffectsThatRanOutSinceTheLastUpdate() {
        List<MemberEffect> effects = MemberEffects.normalize(List.of(
                MemberEffect.finite("minecraft:haste", 0, false, 40, 100L),
                MemberEffect.finite(SPEED, 0, false, 400, 100L),
                MemberEffect.infinite(MODDED, 0, false)));

        assertEquals(3, MemberEffects.activeAt(effects, 100L).size());
        assertEquals(List.of(SPEED, MODDED),
                MemberEffects.activeAt(effects, 200L).stream().map(MemberEffect::effectId).toList());
        assertEquals(List.of(MODDED),
                MemberEffects.activeAt(effects, 9_000L).stream().map(MemberEffect::effectId).toList(),
                "an infinite effect survives any tick");
        assertTrue(MemberEffects.hasFiniteEffect(effects));
        assertFalse(MemberEffects.hasFiniteEffect(List.of(MemberEffect.infinite(MODDED, 0, false))));
    }

    @Test
    void membersAndLiveStateNormalizeTheirEffectsToo() {
        java.util.UUID id = java.util.UUID.randomUUID();
        List<MemberEffect> unsorted = List.of(MemberEffect.infinite(SPEED, 0, false),
                MemberEffect.infinite("minecraft:haste", 0, false));

        MemberSnapshot member = new MemberSnapshot(id, "Ada", true, "minecraft:overworld", 20f, 20f, "", "", unsorted);
        MemberLiveState live = new MemberLiveState(true, "minecraft:overworld", 20f, 20f, "", "", unsorted);

        assertEquals(List.of("minecraft:haste", SPEED), member.effects().stream().map(MemberEffect::effectId).toList());
        assertEquals(member.effects(), live.effects());
        assertTrue(new MemberSnapshot(id, "Ada", false, "", 0f, 0f, "", "").effects().isEmpty(),
                "the compatibility constructor means no effects at all");
        assertTrue(MemberLiveState.OFFLINE.effects().isEmpty(), "an offline player has no live effects");
    }
}
