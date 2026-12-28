package com.groupexp.xp;

import com.groupexp.config.GroupExpConfig;
import com.groupexp.group.Group;
import com.groupexp.group.GroupOperationResult;
import com.groupexp.group.GroupService;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Loader-neutral orchestrator that decides, for a single candidate mob-kill XP award, whether it
 * should be split among a killer's group and, if so, exactly how.
 * <p>
 * This is the sole entry point loader-specific code (mixins/event handlers, not part of this
 * package) should call: it wires together group lookup ({@link GroupService}), eligibility
 * filtering and integer division ({@link XpAllocationCalculator}), and the group's persisted
 * remainder rotation cursor (via {@code GroupService#nextRemainderRecipients}) into one
 * {@link XpSplitDecision}. Vanilla behavior is always preserved (see {@link XpSplitOutcome}) when
 * the source isn't a mob kill, the amount isn't positive, the killer has no group, or the group
 * has no currently eligible recipient -- callers can therefore always apply the returned decision
 * without any additional special-casing.
 * <p>
 * Holds two pieces of mutable state: a small bounded cache of recently seen
 * {@linkplain XpDropEvent#eventToken() event tokens} used to guard against processing the exact
 * same kill more than once, and (indirectly, through the injected {@link GroupService}) each
 * group's rotation cursor. Like {@link GroupService}, this class is not thread-safe and callers
 * must confine all access to a single thread (e.g. the server thread).
 */
public final class XpSplitService {

    /**
     * Upper bound on how many distinct event tokens are remembered for duplicate detection. Sized
     * generously above any plausible number of kills processed in a single tick/window; once
     * exceeded, the oldest token is forgotten first (a token that old is exceedingly unlikely to
     * be replayed).
     */
    static final int MAX_TRACKED_EVENT_TOKENS = 4096;

    private final GroupService groupService;
    /**
     * Recently resolved event tokens mapped to whether that resolution suppressed the original
     * vanilla spawn, so a replay of the same death can reproduce the first decision exactly.
     */
    private final Map<String, Boolean> processedEventTokens = new LinkedHashMap<>(16, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
            return size() > MAX_TRACKED_EVENT_TOKENS;
        }
    };

    public XpSplitService(GroupService groupService) {
        this.groupService = Objects.requireNonNull(groupService, "groupService");
    }

    /**
     * Resolves a single candidate XP award into an explicit {@link XpSplitDecision}.
     *
     * @param event         the candidate award: killer, source, dimension, origin, final amount,
     *                       and idempotency token
     * @param playerSnapshots current snapshots of every player the caller knows about (typically
     *                       all online players); snapshots for players not currently online may
     *                       be omitted or included with {@link PlayerSnapshot#online()} false --
     *                       both are treated identically
     * @param config        the current server configuration (consulted for
     *                      {@link GroupExpConfig#sharingRadiusBlocks()})
     * @return an explicit decision; see {@link XpSplitOutcome} for every case that preserves
     * vanilla behavior instead of splitting
     */
    public XpSplitDecision resolve(XpDropEvent event, Collection<PlayerSnapshot> playerSnapshots, GroupExpConfig config) {
        Objects.requireNonNull(event, "event");
        Objects.requireNonNull(playerSnapshots, "playerSnapshots");
        Objects.requireNonNull(config, "config");

        if (event.sourceKind() != XpSourceKind.MOB_KILL) {
            return XpSplitDecision.vanilla(XpSplitOutcome.NON_MOB_SOURCE);
        }
        if (event.finalXpAmount() <= 0) {
            return XpSplitDecision.vanilla(XpSplitOutcome.NON_POSITIVE_XP);
        }

        // Mark-then-check so a re-entrant/replayed call for this exact token is always recognised
        // as a duplicate from this point on, even if this same invocation is somehow re-entered
        // before it returns. The recorded value is exactly the decision a replay has to reproduce:
        // it starts as "preserve vanilla" and is only upgraded once this resolution has actually
        // produced a split, so a replayed vanilla fallback can never silently delete XP the game
        // would otherwise have dropped.
        Boolean alreadyResolved = processedEventTokens.putIfAbsent(event.eventToken(), Boolean.FALSE);
        if (alreadyResolved != null) {
            return XpSplitDecision.duplicate(alreadyResolved);
        }

        XpSplitDecision decision = resolveFresh(event, playerSnapshots, config);
        if (decision.suppressOriginalSpawn()) {
            processedEventTokens.put(event.eventToken(), Boolean.TRUE);
        }
        return decision;
    }

    /** Resolves an event whose token has just been claimed for the first time. */
    private XpSplitDecision resolveFresh(
            XpDropEvent event, Collection<PlayerSnapshot> playerSnapshots, GroupExpConfig config) {
        Optional<Group> groupOpt = groupService.findGroupOfPlayer(event.killerId());
        if (groupOpt.isEmpty()) {
            return XpSplitDecision.vanilla(XpSplitOutcome.NO_GROUP);
        }
        Group group = groupOpt.get();

        Map<UUID, PlayerSnapshot> snapshotsById = new LinkedHashMap<>();
        for (PlayerSnapshot snapshot : playerSnapshots) {
            snapshotsById.putIfAbsent(snapshot.playerId(), snapshot);
        }

        List<UUID> eligibleRecipients = XpAllocationCalculator.selectEligibleRecipients(
                group.memberIds(),
                snapshotsById,
                event.dimensionId(),
                event.originX(), event.originY(), event.originZ(),
                config.sharingRadiusBlocks());

        if (eligibleRecipients.isEmpty()) {
            return XpSplitDecision.vanilla(XpSplitOutcome.NO_ELIGIBLE_RECIPIENTS);
        }

        int remainderCount = event.finalXpAmount() % eligibleRecipients.size();
        List<UUID> remainderRecipients;
        if (remainderCount == 0) {
            remainderRecipients = List.of();
        } else {
            GroupOperationResult<List<UUID>> rotationResult = groupService.nextRemainderRecipients(
                    group.name().raw(), eligibleRecipients, remainderCount);
            if (rotationResult.isFailure()) {
                // Defensive only: the group was just looked up above, so this should be
                // unreachable in practice. Fall back to vanilla rather than risk an inconsistent
                // split if it ever somehow occurs (e.g. the group was concurrently deleted).
                return XpSplitDecision.vanilla(XpSplitOutcome.NO_GROUP);
            }
            remainderRecipients = rotationResult.value();
        }

        List<XpAllocation> allocations = XpAllocationCalculator.allocate(
                event.finalXpAmount(), eligibleRecipients, remainderRecipients);

        int allocatedTotal = allocations.stream().mapToInt(XpAllocation::amount).sum();
        if (allocatedTotal != event.finalXpAmount()) {
            // Defensive only: allocate() is proven to conserve the total by construction. Never
            // suppress the original spawn on top of an unvalidated/invalid replacement.
            return XpSplitDecision.vanilla(XpSplitOutcome.INVALID_ALLOCATION);
        }

        return XpSplitDecision.split(allocations);
    }
}
