package com.groupexp.networking;

import java.util.Objects;

/**
 * One active status effect on a group member, as seen by another member's client: which effect it
 * is (by registry id), how strong it is, whether it is ambient (beacon/conduit) or infinite, and
 * the server timing a client needs to count the remaining duration down on its own.
 * <p>
 * <b>Timing model.</b> The server never streams a packet per tick for a normal countdown. Instead
 * every finite effect carries {@link #endGameTick()}: the absolute level game tick the effect
 * expires at, in the same globally-shared game-time clock the receiving client already has. A
 * client derives the live remaining duration at any moment with
 * {@link #remainingTicksAt(long)}, passing its own {@code level.getGameTime()}. {@link #remainingTicks()}
 * is the value captured when the update was sent and exists only as a fallback for callers that
 * have no trustworthy tick base; it deliberately goes stale between updates.
 * <p>
 * <b>Unknown effects.</b> {@link #effectId()} is transported as a plain string and is never
 * resolved against a registry by shared code, so an effect added by a mod the receiving client does
 * not have is carried, stored, and counted down without error; renderers decide how to present an
 * id they cannot resolve.
 * <p>
 * Instances are immutable and normalized: an infinite effect always reports
 * {@code remainingTicks() == 0} and {@code endGameTick() == 0}, so two logically identical effects
 * always compare equal and produce the same fingerprint (see {@link MemberEffects}).
 *
 * @param effectId       the effect's registry id (e.g. {@code "minecraft:speed"}); never blank
 * @param amplifier      the effect's 0-based amplifier ({@code 0} = level I), at most
 *                       {@link #MAX_AMPLIFIER}
 * @param ambient        {@code true} if the effect comes from an ambient source (beacon/conduit)
 * @param infinite       {@code true} if the effect never expires on its own
 * @param remainingTicks the remaining duration in ticks captured when this was built, or {@code 0}
 *                       if {@link #infinite()}
 * @param endGameTick    the absolute level game tick this effect expires at, or {@code 0} if
 *                       {@link #infinite()}
 */
public record MemberEffect(
        String effectId,
        int amplifier,
        boolean ambient,
        boolean infinite,
        int remainingTicks,
        long endGameTick
) {

    /** Returned by {@link #remainingTicksAt(long)} for an effect that never expires. */
    public static final int INFINITE_REMAINING_TICKS = -1;

    /** Highest amplifier that can be transported; mirrors vanilla's amplifier bound. */
    public static final int MAX_AMPLIFIER = 255;

    /** Longest accepted {@link #effectId()}, a hard bound on how large one effect can be on the wire. */
    public static final int MAX_EFFECT_ID_LENGTH = 256;

    public MemberEffect {
        Objects.requireNonNull(effectId, "effectId");
        if (effectId.isBlank()) {
            throw new IllegalArgumentException("effectId must not be blank");
        }
        if (effectId.length() > MAX_EFFECT_ID_LENGTH) {
            throw new IllegalArgumentException(
                    "effectId must be at most " + MAX_EFFECT_ID_LENGTH + " characters, but was " + effectId.length());
        }
        if (!isWellFormedEffectId(effectId)) {
            throw new IllegalArgumentException("Malformed effect id '" + effectId + "'");
        }
        if (amplifier < 0 || amplifier > MAX_AMPLIFIER) {
            throw new IllegalArgumentException(
                    "amplifier must be between 0 and " + MAX_AMPLIFIER + ", but was " + amplifier);
        }
        if (infinite) {
            // Normalized so an infinite effect has exactly one representation on the wire and in
            // every fingerprint comparison, no matter what timing the caller happened to observe.
            remainingTicks = 0;
            endGameTick = 0L;
        } else {
            if (remainingTicks < 0) {
                throw new IllegalArgumentException(
                        "remainingTicks must not be negative, but was " + remainingTicks);
            }
            if (endGameTick < 0) {
                throw new IllegalArgumentException("endGameTick must not be negative, but was " + endGameTick);
            }
        }
    }

    /**
     * @param currentGameTick the level game tick the effect was read at (server side) or is being
     *                        captured for
     * @return a finite effect expiring {@code remainingTicks} ticks after {@code currentGameTick}
     */
    public static MemberEffect finite(String effectId, int amplifier, boolean ambient, int remainingTicks,
            long currentGameTick) {
        if (currentGameTick < 0) {
            throw new IllegalArgumentException("currentGameTick must not be negative, but was " + currentGameTick);
        }
        if (remainingTicks < 0) {
            throw new IllegalArgumentException("remainingTicks must not be negative, but was " + remainingTicks);
        }
        return new MemberEffect(effectId, amplifier, ambient, false, remainingTicks, currentGameTick + remainingTicks);
    }

    /**
     * @return an effect that never expires on its own (e.g. a creative/command effect with an
     * infinite duration, or a beacon effect while its owner stays in range)
     */
    public static MemberEffect infinite(String effectId, int amplifier, boolean ambient) {
        return new MemberEffect(effectId, amplifier, ambient, true, 0, 0L);
    }

    /**
     * The client-side countdown: how much of this effect is left <em>right now</em>, derived purely
     * from the synchronized {@link #endGameTick()} and the caller's own game tick, so no packet is
     * needed per tick.
     *
     * @param currentGameTick the receiver's current level game tick (e.g. {@code level.getGameTime()})
     * @return {@link #INFINITE_REMAINING_TICKS} for an infinite effect, otherwise the remaining
     * ticks, never negative
     */
    public int remainingTicksAt(long currentGameTick) {
        if (infinite) {
            return INFINITE_REMAINING_TICKS;
        }
        long remaining = endGameTick - currentGameTick;
        if (remaining <= 0L) {
            return 0;
        }
        return remaining > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) remaining;
    }

    /**
     * @param currentGameTick the receiver's current level game tick
     * @return {@code true} if this (finite) effect has already run out at {@code currentGameTick},
     * so a renderer should stop showing it even though no newer packet has arrived yet
     */
    public boolean isExpiredAt(long currentGameTick) {
        return !infinite && endGameTick <= currentGameTick;
    }

    /**
     * Loose, registry-independent validation of a namespaced id: it rejects obvious garbage
     * (whitespace, control characters, multiple separators) while accepting any namespace/path this
     * build has never heard of, which is what keeps effects from other mods transportable.
     */
    private static boolean isWellFormedEffectId(String effectId) {
        if (effectId.charAt(0) == ':' || effectId.charAt(effectId.length() - 1) == ':') {
            return false;
        }
        int separators = 0;
        for (int i = 0; i < effectId.length(); i++) {
            char c = effectId.charAt(i);
            if (c == ':') {
                if (++separators > 1) {
                    return false;
                }
                continue;
            }
            boolean allowed = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '-' || c == '.' || c == '/';
            if (!allowed) {
                return false;
            }
        }
        return true;
    }
}
