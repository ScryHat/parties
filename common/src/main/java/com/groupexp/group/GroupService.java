package com.groupexp.group;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Loader-neutral service that owns all {@link Group} state: creation, deletion, membership
 * changes, lookups, and fair remainder rotation. This is the single mutation boundary for groups
 * -- {@link Group} itself only exposes package-private mutators, all of which are called from
 * here, so callers outside {@code com.groupexp.group} can only observe state through the
 * unmodifiable views returned by this class and by {@link Group}.
 * <p>
 * Group identity is case-insensitive (see {@link GroupName}), and the service enforces a strict
 * one-group-per-player invariant: a player may belong to at most one group at a time. Group and
 * member ordering are deterministic: groups are listed in creation order and members within a
 * group are listed in join order (see {@link GroupMember#JOIN_ORDER}).
 * <p>
 * This class is intentionally free of any Minecraft/loader dependency so it can be unit tested
 * and reused unchanged by every loader module. It is not thread-safe; callers must confine all
 * access to a single thread (e.g. the server thread) or provide their own external
 * synchronization.
 */
public final class GroupService {

    private final Map<String, Group> groupsByKey = new LinkedHashMap<>();
    private final Map<UUID, String> groupKeyByPlayer = new HashMap<>();
    private final List<GroupLifecycleListener> lifecycleListeners = new ArrayList<>();

    /**
     * Registers a listener to be notified whenever a group is explicitly deleted via
     * {@link #deleteGroup(String)}. Typically used by persistence or other subsystems that need to
     * clean up state keyed by a now-defunct group. Groups are never implicitly deleted merely for
     * becoming empty (see {@link #leaveGroup(UUID)}, {@link #removeMember(String, UUID)}), so this
     * listener only ever fires as a direct result of an explicit delete.
     */
    public void addLifecycleListener(GroupLifecycleListener listener) {
        lifecycleListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /**
     * Unregisters a previously registered listener. No-op if {@code listener} is not currently
     * registered.
     */
    public void removeLifecycleListener(GroupLifecycleListener listener) {
        lifecycleListeners.remove(listener);
    }

    private void notifyGroupDeleted(Group group) {
        for (GroupLifecycleListener listener : lifecycleListeners) {
            listener.onGroupDeleted(group);
        }
    }

    /**
     * Creates a new group with {@code creator} as its sole initial member.
     *
     * @param rawName the desired group name, as typed by the creator
     * @param creator the creator's cached profile
     * @param nowEpochMillis the current wall-clock time, used as both the group's creation time
     *                       and the creator's join time
     * @return success with the newly created {@link Group}, or failure with
     * {@link GroupOperationError#INVALID_NAME}, {@link GroupOperationError#DUPLICATE_GROUP}, or
     * {@link GroupOperationError#MEMBER_OF_OTHER_GROUP}
     */
    public GroupOperationResult<Group> createGroup(String rawName, MemberProfile creator, long nowEpochMillis) {
        Objects.requireNonNull(creator, "creator");

        Optional<GroupName> parsedName = GroupName.tryParse(rawName);
        if (parsedName.isEmpty()) {
            return GroupOperationResult.failure(GroupOperationError.INVALID_NAME,
                    "'" + rawName + "' must be 1-32 ASCII letters, digits, underscores, or hyphens");
        }
        GroupName name = parsedName.get();

        if (groupsByKey.containsKey(name.key())) {
            return GroupOperationResult.failure(GroupOperationError.DUPLICATE_GROUP,
                    "A group named '" + name.raw() + "' already exists");
        }

        String existingGroupKey = groupKeyByPlayer.get(creator.id());
        if (existingGroupKey != null) {
            return GroupOperationResult.failure(GroupOperationError.MEMBER_OF_OTHER_GROUP,
                    "Player " + creator.id() + " must leave '" + groupsByKey.get(existingGroupKey).name().raw()
                            + "' before creating another group");
        }

        Group group = new Group(name, nowEpochMillis, GroupMember.of(creator, nowEpochMillis));
        groupsByKey.put(name.key(), group);
        groupKeyByPlayer.put(creator.id(), name.key());
        return GroupOperationResult.success(group);
    }

    /**
     * Creates a new, empty group with no initial members. This is the overload used by the
     * operator-only {@code /groupExp groupCreate <group-name>} command, which does not name a
     * player: groups are a purely administrative construct that players subsequently join via a
     * separate operation, so an empty group is a normal, permanently valid state (it is not
     * auto-deleted -- see {@link #leaveGroup(UUID)}/{@link #removeMember(String, UUID)}) and must
     * survive a server restart like any other group.
     *
     * @param rawName        the desired group name
     * @param nowEpochMillis the current wall-clock time, used as the group's creation time
     * @return success with the newly created, empty {@link Group}, or failure with
     * {@link GroupOperationError#INVALID_NAME} or {@link GroupOperationError#DUPLICATE_GROUP}
     */
    public GroupOperationResult<Group> createGroup(String rawName, long nowEpochMillis) {
        Optional<GroupName> parsedName = GroupName.tryParse(rawName);
        if (parsedName.isEmpty()) {
            return GroupOperationResult.failure(GroupOperationError.INVALID_NAME,
                    "'" + rawName + "' must be 1-32 ASCII letters, digits, underscores, or hyphens");
        }
        GroupName name = parsedName.get();

        if (groupsByKey.containsKey(name.key())) {
            return GroupOperationResult.failure(GroupOperationError.DUPLICATE_GROUP,
                    "A group named '" + name.raw() + "' already exists");
        }

        Group group = new Group(name, nowEpochMillis);
        groupsByKey.put(name.key(), group);
        return GroupOperationResult.success(group);
    }

    /**
     * Permanently deletes a group and clears every remaining member's association with it.
     *
     * @param rawName the group name to delete
     * @return success, or failure with {@link GroupOperationError#INVALID_NAME} or
     * {@link GroupOperationError#UNKNOWN_GROUP}
     */
    public GroupOperationResult<Void> deleteGroup(String rawName) {
        Optional<GroupName> parsedName = GroupName.tryParse(rawName);
        if (parsedName.isEmpty()) {
            return GroupOperationResult.failure(GroupOperationError.INVALID_NAME,
                    "'" + rawName + "' must be 1-32 ASCII letters, digits, underscores, or hyphens");
        }

        Group group = groupsByKey.remove(parsedName.get().key());
        if (group == null) {
            return GroupOperationResult.failure(GroupOperationError.UNKNOWN_GROUP,
                    "No group named '" + rawName + "' exists");
        }

        for (UUID memberId : group.memberIds()) {
            groupKeyByPlayer.remove(memberId);
        }
        notifyGroupDeleted(group);
        return GroupOperationResult.success();
    }

    /**
     * Adds {@code player} to an existing group.
     *
     * @param rawName the target group's name
     * @param player  the joining player's cached profile
     * @param nowEpochMillis the current wall-clock time, recorded as the player's join time
     * @return success with the updated {@link Group}, or failure with
     * {@link GroupOperationError#INVALID_NAME}, {@link GroupOperationError#UNKNOWN_GROUP},
     * {@link GroupOperationError#ALREADY_MEMBER}, or {@link GroupOperationError#MEMBER_OF_OTHER_GROUP}
     */
    public GroupOperationResult<Group> joinGroup(String rawName, MemberProfile player, long nowEpochMillis) {
        Objects.requireNonNull(player, "player");

        Optional<GroupName> parsedName = GroupName.tryParse(rawName);
        if (parsedName.isEmpty()) {
            return GroupOperationResult.failure(GroupOperationError.INVALID_NAME,
                    "'" + rawName + "' must be 1-32 ASCII letters, digits, underscores, or hyphens");
        }
        GroupName name = parsedName.get();

        Group group = groupsByKey.get(name.key());
        if (group == null) {
            return GroupOperationResult.failure(GroupOperationError.UNKNOWN_GROUP,
                    "No group named '" + rawName + "' exists");
        }

        String existingGroupKey = groupKeyByPlayer.get(player.id());
        if (existingGroupKey != null) {
            if (existingGroupKey.equals(name.key())) {
                return GroupOperationResult.failure(GroupOperationError.ALREADY_MEMBER,
                        "Player " + player.id() + " is already a member of '" + group.name().raw() + "'");
            }
            return GroupOperationResult.failure(GroupOperationError.MEMBER_OF_OTHER_GROUP,
                    "Player " + player.id() + " must leave '" + groupsByKey.get(existingGroupKey).name().raw()
                            + "' before joining another group");
        }

        group.addMember(GroupMember.of(player, nowEpochMillis));
        groupKeyByPlayer.put(player.id(), name.key());
        return GroupOperationResult.success(group);
    }

    /**
     * Removes the given player from whichever group they currently belong to. The group itself is
     * never deleted as a side effect, even if this leaves it with zero members -- an empty group
     * remains a normal, addressable group until explicitly removed via {@link #deleteGroup(String)}.
     *
     * @param playerId the leaving player's UUID
     * @return success, or failure with {@link GroupOperationError#UNKNOWN_PLAYER} if the player
     * does not currently belong to any group
     */
    public GroupOperationResult<Void> leaveGroup(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");

        String groupKey = groupKeyByPlayer.remove(playerId);
        if (groupKey == null) {
            return GroupOperationResult.failure(GroupOperationError.UNKNOWN_PLAYER,
                    "Player " + playerId + " does not belong to any group");
        }

        Group group = groupsByKey.get(groupKey);
        group.removeMember(playerId);
        return GroupOperationResult.success();
    }

    /**
     * Forcibly removes a specific player from a specific, otherwise-known group (e.g. a
     * moderation "kick"). The group itself is never deleted as a side effect, even if this leaves
     * it with zero members -- an empty group remains a normal, addressable group until explicitly
     * removed via {@link #deleteGroup(String)}.
     *
     * @param rawName  the group's name
     * @param playerId the player to remove
     * @return success, or failure with {@link GroupOperationError#INVALID_NAME},
     * {@link GroupOperationError#UNKNOWN_GROUP}, or {@link GroupOperationError#UNKNOWN_MEMBERSHIP}
     * if the player is not a member of that particular group
     */
    public GroupOperationResult<Void> removeMember(String rawName, UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");

        Optional<GroupName> parsedName = GroupName.tryParse(rawName);
        if (parsedName.isEmpty()) {
            return GroupOperationResult.failure(GroupOperationError.INVALID_NAME,
                    "'" + rawName + "' must be 1-32 ASCII letters, digits, underscores, or hyphens");
        }

        Group group = groupsByKey.get(parsedName.get().key());
        if (group == null) {
            return GroupOperationResult.failure(GroupOperationError.UNKNOWN_GROUP,
                    "No group named '" + rawName + "' exists");
        }

        if (!group.hasMember(playerId)) {
            return GroupOperationResult.failure(GroupOperationError.UNKNOWN_MEMBERSHIP,
                    "Player " + playerId + " is not a member of '" + group.name().raw() + "'");
        }

        group.removeMember(playerId);
        groupKeyByPlayer.remove(playerId);
        return GroupOperationResult.success();
    }

    /**
     * Refreshes the cached display name and skin for a currently active member, wherever they
     * belong. Intended to be called opportunistically (e.g. on login or name change) so offline
     * lookups and the HUD show a reasonably current name and face.
     *
     * @param playerId    the player whose cached profile should be refreshed
     * @param displayName the newly observed display name
     * @param skinTextureValue     the newly observed base64 {@code textures} property value, or
     *                             {@code null}/blank if the platform could not supply one -- in
     *                             which case any previously cached skin is deliberately kept
     *                             rather than wiped, since a missing value means "unknown", not
     *                             "no skin"
     * @param skinTextureSignature the signature for {@code skinTextureValue}, or {@code null} if
     *                             unsigned (e.g. an offline-mode server); only consulted when
     *                             {@code skinTextureValue} is present
     * @param nowEpochMillis the current wall-clock time, recorded as the new cache timestamp
     * @return success with the updated {@link Group}, or failure with
     * {@link GroupOperationError#UNKNOWN_PLAYER} if the player does not currently belong to any
     * group
     */
    public GroupOperationResult<Group> updateMemberProfile(UUID playerId, String displayName,
            String skinTextureValue, String skinTextureSignature, long nowEpochMillis) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(displayName, "displayName");

        String groupKey = groupKeyByPlayer.get(playerId);
        if (groupKey == null) {
            return GroupOperationResult.failure(GroupOperationError.UNKNOWN_PLAYER,
                    "Player " + playerId + " does not belong to any group");
        }

        Group group = groupsByKey.get(groupKey);
        MemberProfile refreshed = group.member(playerId)
                .map(GroupMember::profile)
                .map(profile -> profile.withDisplayName(displayName, nowEpochMillis))
                .orElseThrow();
        if (skinTextureValue != null && !skinTextureValue.isBlank()) {
            refreshed = refreshed.withSkin(skinTextureValue, skinTextureSignature, nowEpochMillis);
        }
        group.replaceMemberProfile(playerId, refreshed);
        return GroupOperationResult.success(group);
    }

    /**
     * @param rawName the group name to look up
     * @return the matching group, if the name is validly formatted and a group with that
     * case-insensitive name currently exists
     */
    public Optional<Group> findGroup(String rawName) {
        return GroupName.tryParse(rawName).map(name -> groupsByKey.get(name.key()));
    }

    /**
     * @param playerId the player's UUID
     * @return the group the player currently belongs to, if any
     */
    public Optional<Group> findGroupOfPlayer(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        String groupKey = groupKeyByPlayer.get(playerId);
        return groupKey == null ? Optional.empty() : Optional.ofNullable(groupsByKey.get(groupKey));
    }

    /**
     * @return an unmodifiable, deterministically ordered (creation order) snapshot of every
     * currently existing group
     */
    public List<Group> listGroups() {
        return Collections.unmodifiableList(new ArrayList<>(groupsByKey.values()));
    }

    /**
     * @return the number of groups currently tracked by this service
     */
    public int groupCount() {
        return groupsByKey.size();
    }

    /**
     * Deterministically selects which members of {@code rawName} should receive one extra unit
     * of an indivisible experience remainder, then advances that group's rotation cursor so
     * subsequent splits continue fairly from where this one left off. See {@link RemainderRotation}
     * for the underlying algorithm.
     *
     * @param rawName        the group's name
     * @param remainderCount how many extra units must be handed out; may be zero
     * @return success with exactly {@code remainderCount} recipient UUIDs (in hand-out order), or
     * failure with {@link GroupOperationError#INVALID_NAME} or {@link GroupOperationError#UNKNOWN_GROUP}
     */
    public GroupOperationResult<List<UUID>> nextRemainderRecipients(String rawName, int remainderCount) {
        Optional<GroupName> parsedName = GroupName.tryParse(rawName);
        if (parsedName.isEmpty()) {
            return GroupOperationResult.failure(GroupOperationError.INVALID_NAME,
                    "'" + rawName + "' must be 1-32 ASCII letters, digits, underscores, or hyphens");
        }

        Group group = groupsByKey.get(parsedName.get().key());
        if (group == null) {
            return GroupOperationResult.failure(GroupOperationError.UNKNOWN_GROUP,
                    "No group named '" + rawName + "' exists");
        }

        if (remainderCount <= 0 || group.isEmpty()) {
            return GroupOperationResult.success(Collections.emptyList());
        }

        List<UUID> orderedMemberIds = group.memberIds();
        // The persisted/live cursor is not re-clamped whenever membership shrinks (a member
        // leaving, or a corrupted/hand-edited save restoring a cursor from when the group was
        // larger), so it can legitimately fall outside [0, memberCount) here; normalize it the
        // same defensive way the eligible-subset overload below does, rather than ever letting
        // RemainderRotation reject it.
        int normalizedCursor = Math.floorMod(group.remainderRotationCursor(), orderedMemberIds.size());
        List<UUID> recipients =
                RemainderRotation.selectRecipients(orderedMemberIds, normalizedCursor, remainderCount);
        group.advanceRotation(remainderCount);
        return GroupOperationResult.success(recipients);
    }

    // ---- restoration support: intended for use by persistence codecs rebuilding a fresh,
    // otherwise-empty GroupService from previously saved data. These mirror createGroup/joinGroup
    // but let the caller supply original timestamps and rotation state instead of "now", and reuse
    // the exact same one-group-per-player and duplicate-name invariant checks so restored data can
    // never violate them, even if the underlying save file was hand-edited or corrupted. ----

    /**
     * Recreates a group during persistence restoration, preserving its original creation time and
     * remainder rotation cursor instead of stamping "now" the way {@link #createGroup} does. The
     * group is restored empty; its members (zero or more, in join order) are restored afterward
     * via repeated calls to {@link #restoreMember(String, MemberProfile, long)} -- an empty group
     * is a normal, valid restored state, consistent with {@link #createGroup(String, long)}.
     *
     * @param rawName              the group's saved name
     * @param createdAtEpochMillis the group's original creation time
     * @param rotationCursor       the group's saved remainder rotation cursor
     * @return success with the recreated, empty {@link Group}, or failure with
     * {@link GroupOperationError#INVALID_NAME} or {@link GroupOperationError#DUPLICATE_GROUP} (a
     * group with this case-insensitive name was already restored)
     */
    public GroupOperationResult<Group> restoreGroup(String rawName, long createdAtEpochMillis, int rotationCursor) {
        Optional<GroupName> parsedName = GroupName.tryParse(rawName);
        if (parsedName.isEmpty()) {
            return GroupOperationResult.failure(GroupOperationError.INVALID_NAME,
                    "'" + rawName + "' must be 1-32 ASCII letters, digits, underscores, or hyphens");
        }
        GroupName name = parsedName.get();

        if (groupsByKey.containsKey(name.key())) {
            return GroupOperationResult.failure(GroupOperationError.DUPLICATE_GROUP,
                    "A group named '" + name.raw() + "' was already restored");
        }

        Group group = new Group(name, createdAtEpochMillis);
        group.restoreRotationCursor(rotationCursor);
        groupsByKey.put(name.key(), group);
        return GroupOperationResult.success(group);
    }

    /**
     * Adds an additional member to an already-restored group during persistence restoration,
     * preserving their original join time instead of stamping "now" the way {@link #joinGroup}
     * does. Must be called after {@link #restoreGroup} for the same group, in join order, so that
     * {@link Group#members()} comes back in the same deterministic order it was saved in.
     *
     * @param rawGroupName        the target group's saved name
     * @param profile             the joining member's saved profile
     * @param joinedAtEpochMillis the member's original join time
     * @return success with the updated {@link Group}, or failure with
     * {@link GroupOperationError#INVALID_NAME}, {@link GroupOperationError#UNKNOWN_GROUP} (no
     * matching group was restored first), {@link GroupOperationError#ALREADY_MEMBER} (this exact
     * player/group pairing was already restored, indicating a duplicate entry in the saved data),
     * or {@link GroupOperationError#MEMBER_OF_OTHER_GROUP} (this player was already restored into
     * a different group, indicating inconsistent saved data)
     */
    public GroupOperationResult<Group> restoreMember(String rawGroupName, MemberProfile profile, long joinedAtEpochMillis) {
        Objects.requireNonNull(profile, "profile");

        Optional<GroupName> parsedName = GroupName.tryParse(rawGroupName);
        if (parsedName.isEmpty()) {
            return GroupOperationResult.failure(GroupOperationError.INVALID_NAME,
                    "'" + rawGroupName + "' must be 1-32 ASCII letters, digits, underscores, or hyphens");
        }
        GroupName name = parsedName.get();

        Group group = groupsByKey.get(name.key());
        if (group == null) {
            return GroupOperationResult.failure(GroupOperationError.UNKNOWN_GROUP,
                    "No group named '" + rawGroupName + "' was restored");
        }

        String existingGroupKey = groupKeyByPlayer.get(profile.id());
        if (existingGroupKey != null) {
            if (existingGroupKey.equals(name.key())) {
                return GroupOperationResult.failure(GroupOperationError.ALREADY_MEMBER,
                        "Player " + profile.id() + " was already restored as a member of '" + group.name().raw()
                                + "'");
            }
            return GroupOperationResult.failure(GroupOperationError.MEMBER_OF_OTHER_GROUP,
                    "Player " + profile.id() + " was already restored into '"
                            + groupsByKey.get(existingGroupKey).name().raw() + "'");
        }

        group.addMember(GroupMember.of(profile, joinedAtEpochMillis));
        groupKeyByPlayer.put(profile.id(), name.key());
        return GroupOperationResult.success(group);
    }

    /**
     * Overload of {@link #nextRemainderRecipients(String, int)} that spreads the remainder over a
     * caller-supplied, ordered subset of the group's members instead of every current member.
     * <p>
     * This exists for callers (such as XP-splitting) that must first narrow a group down to only
     * its currently <em>eligible</em> members (e.g. online, alive, same dimension, in range)
     * before dividing indivisible remainder units among them -- handing a remainder unit to an
     * ineligible member would silently drop XP instead of conserving it. The group's persisted
     * {@linkplain Group#remainderRotationCursor() rotation cursor} is still the single source of
     * fairness state and is still advanced by this call; it is simply normalized (via
     * {@link Math#floorMod(int, int)}) into the range of the supplied subset before use, so the
     * rotation stays well-defined even as the eligible subset's size varies from one split to the
     * next.
     *
     * @param rawName                  the group's name
     * @param orderedEligibleMemberIds the eligible subset of the group's members, in a stable
     *                                 order; must not be {@code null} but may be empty
     * @param remainderCount           how many extra units must be handed out; may be zero
     * @return success with exactly {@code remainderCount} recipient UUIDs drawn from
     * {@code orderedEligibleMemberIds} (in hand-out order), or failure with
     * {@link GroupOperationError#INVALID_NAME} or {@link GroupOperationError#UNKNOWN_GROUP}
     */
    public GroupOperationResult<List<UUID>> nextRemainderRecipients(
            String rawName, List<UUID> orderedEligibleMemberIds, int remainderCount) {
        Objects.requireNonNull(orderedEligibleMemberIds, "orderedEligibleMemberIds");

        Optional<GroupName> parsedName = GroupName.tryParse(rawName);
        if (parsedName.isEmpty()) {
            return GroupOperationResult.failure(GroupOperationError.INVALID_NAME,
                    "'" + rawName + "' must be 1-32 ASCII letters, digits, underscores, or hyphens");
        }

        Group group = groupsByKey.get(parsedName.get().key());
        if (group == null) {
            return GroupOperationResult.failure(GroupOperationError.UNKNOWN_GROUP,
                    "No group named '" + rawName + "' exists");
        }

        if (remainderCount <= 0 || orderedEligibleMemberIds.isEmpty()) {
            return GroupOperationResult.success(Collections.emptyList());
        }

        int normalizedCursor = Math.floorMod(group.remainderRotationCursor(), orderedEligibleMemberIds.size());
        List<UUID> recipients = RemainderRotation.selectRecipients(
                orderedEligibleMemberIds, normalizedCursor, remainderCount);
        group.advanceRotation(remainderCount);
        return GroupOperationResult.success(recipients);
    }
}
