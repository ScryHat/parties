package com.groupexp.networking;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Normalization and change-detection helpers for a member's set of {@link MemberEffect}s.
 * <p>
 * Everything that carries effects ({@link MemberSnapshot}, {@link MemberLiveState},
 * {@link MemberEffectsUpdate}) runs its list through {@link #normalize(Collection)} first, so the
 * wire, the server's change detection, and the client's store all agree on one canonical
 * representation: deterministically ordered, at most one entry per effect id, and bounded in size.
 * <p>
 * {@link #fingerprint(List)} plus {@link #endTimesDrifted(List, List, int)} are what let the server
 * send a packet only when something a viewer can actually notice changed. A plain countdown never
 * changes either of them: as game time advances, an effect's remaining duration falls by exactly
 * the same amount its {@link MemberEffect#endGameTick()} stays fixed at, so clients keep counting
 * down locally and the server stays silent.
 */
public final class MemberEffects {

    /**
     * Hard bound on how many effects are ever transported for a single member. Vanilla has far
     * fewer registered effects than this; the bound exists so a buggy or hostile effect set can
     * never produce an unbounded packet.
     */
    public static final int MAX_EFFECTS_PER_MEMBER = 64;

    /**
     * How far a re-observed end tick may move before it counts as a material change. Server and
     * client tick counters can legitimately disagree by a tick or two around lag spikes; anything
     * within this window is left to the client's own countdown instead of costing a packet.
     */
    public static final int DEFAULT_END_TICK_TOLERANCE_TICKS = 20;

    private static final Comparator<MemberEffect> CANONICAL_ORDER = Comparator
            .comparing(MemberEffect::effectId)
            .thenComparing(Comparator.comparingInt(MemberEffect::amplifier).reversed());

    private MemberEffects() {
    }

    /**
     * @param effects the effects to canonicalize; must not contain {@code null}
     * @return an immutable, canonically ordered copy with duplicate effect ids collapsed (keeping
     * the strongest amplifier) and at most {@link #MAX_EFFECTS_PER_MEMBER} entries
     * @throws NullPointerException if {@code effects} or any element is {@code null}
     */
    public static List<MemberEffect> normalize(Collection<MemberEffect> effects) {
        Objects.requireNonNull(effects, "effects");
        if (effects.isEmpty()) {
            return List.of();
        }
        List<MemberEffect> sorted = new ArrayList<>(effects.size());
        for (MemberEffect effect : effects) {
            sorted.add(Objects.requireNonNull(effect, "effects must not contain null"));
        }
        sorted.sort(CANONICAL_ORDER);
        List<MemberEffect> normalized = new ArrayList<>(Math.min(sorted.size(), MAX_EFFECTS_PER_MEMBER));
        String previousId = null;
        for (MemberEffect effect : sorted) {
            if (effect.effectId().equals(previousId)) {
                continue;
            }
            if (normalized.size() == MAX_EFFECTS_PER_MEMBER) {
                break;
            }
            normalized.add(effect);
            previousId = effect.effectId();
        }
        return Collections.unmodifiableList(normalized);
    }

    /**
     * The identity of an effect set, ignoring all timing: which effects are present, how strong they
     * are, whether each is ambient, and whether each is infinite. Two normalized lists with equal
     * fingerprints differ at most in their (countdown-driven) timing.
     *
     * @param effects a {@link #normalize(Collection) normalized} effect list
     * @return a compact, comparable fingerprint; {@code ""} for an empty list
     */
    public static String fingerprint(List<MemberEffect> effects) {
        Objects.requireNonNull(effects, "effects");
        if (effects.isEmpty()) {
            return "";
        }
        StringBuilder builder = new StringBuilder(effects.size() * 24);
        for (MemberEffect effect : effects) {
            builder.append(effect.effectId())
                    .append('/')
                    .append(effect.amplifier())
                    .append(effect.ambient() ? 'a' : '-')
                    .append(effect.infinite() ? 'i' : '-')
                    .append(';');
        }
        return builder.toString();
    }

    /**
     * @param previous          the effect list clients were last told about
     * @param current           the freshly observed effect list
     * @param toleranceTicks    how far an end tick may move before it matters; must not be negative
     * @return {@code true} if any effect's effective end time moved further than
     * {@code toleranceTicks} (i.e. it was refreshed, extended, or cut short) rather than simply
     * counting down
     */
    public static boolean endTimesDrifted(List<MemberEffect> previous, List<MemberEffect> current,
            int toleranceTicks) {
        Objects.requireNonNull(previous, "previous");
        Objects.requireNonNull(current, "current");
        if (toleranceTicks < 0) {
            throw new IllegalArgumentException("toleranceTicks must not be negative, but was " + toleranceTicks);
        }
        if (previous.size() != current.size()) {
            return true;
        }
        for (int i = 0; i < current.size(); i++) {
            MemberEffect before = previous.get(i);
            MemberEffect now = current.get(i);
            if (!before.effectId().equals(now.effectId()) || before.infinite() != now.infinite()) {
                return true;
            }
            if (now.infinite()) {
                continue;
            }
            if (Math.abs(now.endGameTick() - before.endGameTick()) > toleranceTicks) {
                return true;
            }
        }
        return false;
    }

    /**
     * The full "is this worth a packet?" test: {@code true} when the effect set/amplifier/ambient/
     * infinite state differs, or when any effective end time drifted beyond {@code toleranceTicks}.
     *
     * @param previous       a {@link #normalize(Collection) normalized} list of what clients know
     * @param current        a {@link #normalize(Collection) normalized} list of what is true now
     * @param toleranceTicks see {@link #endTimesDrifted(List, List, int)}
     */
    public static boolean materiallyDiffers(List<MemberEffect> previous, List<MemberEffect> current,
            int toleranceTicks) {
        return !fingerprint(previous).equals(fingerprint(current))
                || endTimesDrifted(previous, current, toleranceTicks);
    }

    /**
     * @return {@code true} if at least one effect actually counts down, i.e. a client's derived
     * remaining duration for this member can drift out of date over time
     */
    public static boolean hasFiniteEffect(List<MemberEffect> effects) {
        Objects.requireNonNull(effects, "effects");
        for (MemberEffect effect : effects) {
            if (!effect.infinite()) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param effects         a member's known effects
     * @param currentGameTick the receiver's current level game tick
     * @return only the effects that have not run out yet at {@code currentGameTick}, so a renderer
     * stops showing an expired effect without waiting for the next packet
     */
    public static List<MemberEffect> activeAt(List<MemberEffect> effects, long currentGameTick) {
        Objects.requireNonNull(effects, "effects");
        List<MemberEffect> active = new ArrayList<>(effects.size());
        for (MemberEffect effect : effects) {
            if (!effect.isExpiredAt(currentGameTick)) {
                active.add(effect);
            }
        }
        return Collections.unmodifiableList(active);
    }
}
