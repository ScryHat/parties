package com.groupexp.xp;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * The explicit outcome of {@link XpSplitService#resolve}: whether the caller should suppress the
 * original (vanilla) XP spawn, and if so, exactly which players should instead be credited with
 * how much XP.
 * <p>
 * {@link #suppressOriginalSpawn()} is {@code true} if and only if {@link #allocations()} is a
 * non-empty, already-validated set of replacement awards whose amounts sum to the original final
 * XP amount -- callers never need to re-validate conservation themselves. Every factory method on
 * this class enforces that invariant so an {@code XpSplitDecision} can never be constructed in an
 * inconsistent state (e.g. suppressing the original spawn without any valid replacement).
 */
public final class XpSplitDecision {

    private final boolean suppressOriginalSpawn;
    private final List<XpAllocation> allocations;
    private final XpSplitOutcome outcome;

    private XpSplitDecision(boolean suppressOriginalSpawn, List<XpAllocation> allocations, XpSplitOutcome outcome) {
        this.suppressOriginalSpawn = suppressOriginalSpawn;
        this.allocations = allocations;
        this.outcome = outcome;
    }

    /**
     * Preserves vanilla behavior: the original XP spawn must not be suppressed, and no
     * replacement allocations are produced.
     *
     * @param outcome the reason vanilla behavior was preserved; must not be
     *                {@link XpSplitOutcome#SPLIT}
     */
    public static XpSplitDecision vanilla(XpSplitOutcome outcome) {
        Objects.requireNonNull(outcome, "outcome");
        if (outcome == XpSplitOutcome.SPLIT) {
            throw new IllegalArgumentException("SPLIT must be reported via split(...), not vanilla(...)");
        }
        return new XpSplitDecision(false, Collections.emptyList(), outcome);
    }

    /**
     * Reports that this event's token had already been processed, mirroring the decision the first
     * resolution reached so a replay of the same event changes nothing: a replayed split stays
     * suppressed (never awarded twice), and a replayed vanilla fallback stays vanilla (never
     * silently deleting XP the game would otherwise have dropped). No new allocations are produced
     * either way.
     *
     * @param suppressOriginalSpawn whether the first resolution of this token suppressed the
     *                              original spawn
     */
    public static XpSplitDecision duplicate(boolean suppressOriginalSpawn) {
        return new XpSplitDecision(suppressOriginalSpawn, Collections.emptyList(), XpSplitOutcome.DUPLICATE_EVENT);
    }

    /**
     * Replaces the original XP spawn with the given, already-validated replacement allocations.
     *
     * @param allocations the non-empty set of recipients and amounts to award instead of vanilla
     *                     XP orbs
     * @throws IllegalArgumentException if {@code allocations} is empty -- a split with no
     *                                   recipients is not a valid replacement for vanilla behavior
     */
    public static XpSplitDecision split(List<XpAllocation> allocations) {
        Objects.requireNonNull(allocations, "allocations");
        if (allocations.isEmpty()) {
            throw new IllegalArgumentException("a split decision requires at least one allocation");
        }
        return new XpSplitDecision(true, List.copyOf(allocations), XpSplitOutcome.SPLIT);
    }

    /**
     * @return {@code true} if the caller must suppress the original (vanilla) XP spawn because
     * {@link #allocations()} already contains a valid, conserved replacement (or because this is
     * a guarded duplicate of an already-handled event)
     */
    public boolean suppressOriginalSpawn() {
        return suppressOriginalSpawn;
    }

    /**
     * @return an unmodifiable list of replacement awards, in stable order; empty unless
     * {@link #outcome()} is {@link XpSplitOutcome#SPLIT}
     */
    public List<XpAllocation> allocations() {
        return allocations;
    }

    /**
     * @return the specific reason behind this decision
     */
    public XpSplitOutcome outcome() {
        return outcome;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof XpSplitDecision that)) {
            return false;
        }
        return suppressOriginalSpawn == that.suppressOriginalSpawn
                && outcome == that.outcome
                && allocations.equals(that.allocations);
    }

    @Override
    public int hashCode() {
        return Objects.hash(suppressOriginalSpawn, allocations, outcome);
    }

    @Override
    public String toString() {
        return "XpSplitDecision[outcome=" + outcome + ", suppressOriginalSpawn=" + suppressOriginalSpawn
                + ", allocations=" + allocations + "]";
    }
}
