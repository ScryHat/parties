package com.groupexp.group;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * A named group of players that share experience.
 * <p>
 * A {@code Group} is an entity, not a value: two instances are never equal even if their
 * contents currently match, and its identity is its {@link GroupName}. Member order is
 * deterministic (insertion / join order, see {@link GroupMember#JOIN_ORDER}), and all collection
 * views exposed to callers are unmodifiable snapshots or views -- the only way to mutate a group's
 * membership is through {@link GroupService}, which lives in this same package and is the sole
 * caller of the package-private mutators below. This keeps the mutation boundary explicit: code
 * outside {@code com.groupexp.group} can only read groups, never modify them directly.
 * <p>
 * Each group also carries a small piece of deterministic rotation state ({@link #remainderRotationCursor()})
 * used by {@link RemainderRotation} to fairly hand out indivisible experience remainders to
 * members in turn, without relying on randomness.
 */
public final class Group {

    private final GroupName name;
    private final long createdAtEpochMillis;
    private final Map<UUID, GroupMember> membersById = new LinkedHashMap<>();
    private int remainderRotationCursor;

    Group(GroupName name, long createdAtEpochMillis) {
        this.name = Objects.requireNonNull(name, "name");
        this.createdAtEpochMillis = createdAtEpochMillis;
        this.remainderRotationCursor = 0;
    }

    Group(GroupName name, long createdAtEpochMillis, GroupMember firstMember) {
        this(name, createdAtEpochMillis);
        this.membersById.put(firstMember.id(), firstMember);
    }

    /**
     * @return this group's case-insensitive identity
     */
    public GroupName name() {
        return name;
    }

    /**
     * @return epoch millis at which the group was created
     */
    public long createdAtEpochMillis() {
        return createdAtEpochMillis;
    }

    /**
     * @return the number of current members
     */
    public int size() {
        return membersById.size();
    }

    /**
     * @return {@code true} if this group currently has no members
     */
    public boolean isEmpty() {
        return membersById.isEmpty();
    }

    /**
     * @return {@code true} if the given player is currently a member of this group
     */
    public boolean hasMember(UUID playerId) {
        return membersById.containsKey(playerId);
    }

    /**
     * @return the membership record for the given player, if they are currently a member
     */
    public Optional<GroupMember> member(UUID playerId) {
        return Optional.ofNullable(membersById.get(playerId));
    }

    /**
     * @return an unmodifiable, deterministically ordered (join order) snapshot of current members
     */
    public List<GroupMember> members() {
        return Collections.unmodifiableList(new ArrayList<>(membersById.values()));
    }

    /**
     * @return an unmodifiable, deterministically ordered (join order) snapshot of current member
     * UUIDs
     */
    public List<UUID> memberIds() {
        return Collections.unmodifiableList(new ArrayList<>(membersById.keySet()));
    }

    /**
     * @return the current rotation cursor consulted by {@link RemainderRotation}; exposed
     * read-only so persistence code can save and later restore it
     */
    public int remainderRotationCursor() {
        return remainderRotationCursor;
    }

    // ---- package-private mutation boundary: only GroupService may call these ----

    void addMember(GroupMember member) {
        membersById.put(member.id(), member);
    }

    GroupMember removeMember(UUID playerId) {
        return membersById.remove(playerId);
    }

    void replaceMemberProfile(UUID playerId, MemberProfile newProfile) {
        membersById.computeIfPresent(playerId, (id, existing) -> existing.withProfile(newProfile));
    }

    void restoreRotationCursor(int cursor) {
        this.remainderRotationCursor = cursor;
    }

    void advanceRotation(int remainderCount) {
        int memberCount = membersById.size();
        this.remainderRotationCursor = RemainderRotation.advance(remainderRotationCursor, memberCount, remainderCount);
    }

    @Override
    public String toString() {
        return "Group[" + name.raw() + ", members=" + membersById.size() + "]";
    }
}
