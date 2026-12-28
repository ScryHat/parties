package com.groupexp.xp;

import java.util.Objects;

/**
 * A loader-neutral snapshot of a single candidate experience award, taken at the moment vanilla
 * would otherwise spawn experience orbs, after all vanilla modifiers (looting, mob-specific
 * base XP, etc.) have already been applied.
 * <p>
 * This is a plain, immutable description of "what happened" -- it deliberately carries no
 * reference to any Minecraft entity or world so that {@link XpSplitService} and
 * {@link XpAllocationCalculator} stay completely loader- and engine-neutral and can be unit
 * tested in isolation. Loader-specific code (not part of this package) is responsible for
 * constructing an instance from the real death/XP event and for applying the resulting
 * {@link XpSplitDecision}.
 *
 * @param killerId       the UUID of the player credited with the kill
 * @param sourceKind     what produced this XP; only {@link XpSourceKind#MOB_KILL} is ever split
 * @param dimensionId    a stable identifier for the dimension the kill occurred in (e.g. a
 *                       registry key string); compared for equality only, never parsed
 * @param originX        world X coordinate of the killed mob/origin at time of death
 * @param originY        world Y coordinate of the killed mob/origin at time of death
 * @param originZ        world Z coordinate of the killed mob/origin at time of death
 * @param finalXpAmount  the final, already-modified XP amount vanilla would award; may be zero or
 *                       negative (e.g. a mod/config reduces it to nothing), in which case vanilla
 *                       behavior is always preserved
 * @param eventToken     an opaque, unique-per-kill token (e.g. the dying entity's UUID combined
 *                       with a tick/attempt counter) used solely to detect and guard against this
 *                       same kill being submitted for processing more than once
 */
public record XpDropEvent(
        java.util.UUID killerId,
        XpSourceKind sourceKind,
        String dimensionId,
        double originX,
        double originY,
        double originZ,
        int finalXpAmount,
        String eventToken
) {

    public XpDropEvent {
        Objects.requireNonNull(killerId, "killerId");
        Objects.requireNonNull(sourceKind, "sourceKind");
        Objects.requireNonNull(dimensionId, "dimensionId");
        Objects.requireNonNull(eventToken, "eventToken");
        if (dimensionId.isBlank()) {
            throw new IllegalArgumentException("dimensionId must not be blank");
        }
        if (eventToken.isBlank()) {
            throw new IllegalArgumentException("eventToken must not be blank");
        }
        if (!Double.isFinite(originX) || !Double.isFinite(originY) || !Double.isFinite(originZ)) {
            throw new IllegalArgumentException(
                    "origin coordinates must be finite, but were (" + originX + ", " + originY + ", " + originZ
                            + ")");
        }
    }
}
