package com.groupexp.group;

import java.util.Comparator;
import java.util.Objects;
import java.util.UUID;

/**
 * A single player's membership in a {@link Group}: their cached {@link MemberProfile} plus the
 * moment they joined. Join time (and, as a tie-break, UUID) defines the deterministic member
 * ordering exposed by {@link Group#members()}.
 * <p>
 * Immutable; refreshing the cached profile produces a new instance via
 * {@link #withProfile(MemberProfile)} that keeps the original join time.
 */
public final class GroupMember {

    /**
     * Deterministic ordering: earliest join time first, then UUID as a stable tie-break for
     * members that joined at the exact same millisecond.
     */
    public static final Comparator<GroupMember> JOIN_ORDER =
            Comparator.comparingLong(GroupMember::joinedAtEpochMillis)
                    .thenComparing(member -> member.profile().id());

    private final MemberProfile profile;
    private final long joinedAtEpochMillis;

    private GroupMember(MemberProfile profile, long joinedAtEpochMillis) {
        this.profile = profile;
        this.joinedAtEpochMillis = joinedAtEpochMillis;
    }

    /**
     * Creates a new membership record.
     *
     * @param profile             the member's cached profile; must not be {@code null}
     * @param joinedAtEpochMillis wall-clock time (epoch millis) the player joined the group
     */
    public static GroupMember of(MemberProfile profile, long joinedAtEpochMillis) {
        Objects.requireNonNull(profile, "profile");
        return new GroupMember(profile, joinedAtEpochMillis);
    }

    /**
     * @return a copy of this membership with an updated cached profile, preserving the original
     * {@link #joinedAtEpochMillis()}
     */
    public GroupMember withProfile(MemberProfile newProfile) {
        return GroupMember.of(newProfile, joinedAtEpochMillis);
    }

    /**
     * @return the member's authoritative UUID; a convenience shortcut for
     * {@code profile().id()}
     */
    public UUID id() {
        return profile.id();
    }

    /**
     * @return the member's cached profile
     */
    public MemberProfile profile() {
        return profile;
    }

    /**
     * @return epoch millis at which the player joined the group
     */
    public long joinedAtEpochMillis() {
        return joinedAtEpochMillis;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof GroupMember that)) {
            return false;
        }
        return joinedAtEpochMillis == that.joinedAtEpochMillis && profile.equals(that.profile);
    }

    @Override
    public int hashCode() {
        return Objects.hash(profile, joinedAtEpochMillis);
    }

    @Override
    public String toString() {
        return profile.toString();
    }
}
