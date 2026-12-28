package com.groupexp.xp.privatexp;

import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;

/**
 * The explicit outcome of {@link PrivateXpService#attemptCollect}: whether collection was
 * authorized and, if so, the now-removed {@link PrivateXpAllocation} the caller should award to
 * the player and report as collected (e.g. via a targeted "remove" network payload).
 * <p>
 * Modeled as an explicit result object, mirroring
 * {@code com.groupexp.group.GroupOperationResult}/{@code com.groupexp.xp.XpSplitDecision}, so that
 * every rejection reason (wrong owner, owner unreachable, out of range, unknown allocation) is
 * ordinary control flow for callers rather than an exception.
 */
public final class PrivateXpCollectResult {

    private final PrivateXpCollectOutcome outcome;
    private final PrivateXpAllocation allocation;

    private PrivateXpCollectResult(PrivateXpCollectOutcome outcome, PrivateXpAllocation allocation) {
        this.outcome = outcome;
        this.allocation = allocation;
    }

    /**
     * @return a successful result carrying the collected, now-removed allocation
     */
    public static PrivateXpCollectResult success(PrivateXpAllocation allocation) {
        Objects.requireNonNull(allocation, "allocation");
        return new PrivateXpCollectResult(PrivateXpCollectOutcome.COLLECTED, allocation);
    }

    /**
     * @return a failed result carrying the given rejection reason
     * @throws IllegalArgumentException if {@code outcome} is {@link PrivateXpCollectOutcome#COLLECTED}
     */
    public static PrivateXpCollectResult failure(PrivateXpCollectOutcome outcome) {
        Objects.requireNonNull(outcome, "outcome");
        if (outcome == PrivateXpCollectOutcome.COLLECTED) {
            throw new IllegalArgumentException("COLLECTED must be reported via success(...), not failure(...)");
        }
        return new PrivateXpCollectResult(outcome, null);
    }

    /**
     * @return {@code true} if collection was authorized
     */
    public boolean isSuccess() {
        return outcome == PrivateXpCollectOutcome.COLLECTED;
    }

    /**
     * @return the specific outcome of this attempt
     */
    public PrivateXpCollectOutcome outcome() {
        return outcome;
    }

    /**
     * @return the collected, now-removed allocation
     * @throws NoSuchElementException if this result is not a success
     */
    public PrivateXpAllocation allocation() {
        if (allocation == null) {
            throw new NoSuchElementException("Cannot get allocation of a non-success result: " + outcome);
        }
        return allocation;
    }

    /**
     * @return the collected allocation, or {@link Optional#empty()} if this result is not a success
     */
    public Optional<PrivateXpAllocation> allocationOptional() {
        return Optional.ofNullable(allocation);
    }

    @Override
    public String toString() {
        return isSuccess() ? "Collected[" + allocation + "]" : "Rejected[" + outcome + "]";
    }
}
