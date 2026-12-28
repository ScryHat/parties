package com.groupexp.networking;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * A full, self-contained view of the receiving player's own group: whether they currently belong
 * to one, its name, and every current member's snapshot (see {@link MemberSnapshot}), including the
 * status effects active on each of them.
 * <p>
 * This is the only payload type that fully replaces client-side state -- see
 * {@code ClientGroupStateStore#apply(GroupSyncPayload)} -- so it is what the server-side
 * coordinator sends whenever a client's view could otherwise have drifted out of sync (login,
 * respawn, dimension change, or a membership/group change). All other payload types are cheap,
 * incremental deltas against the last applied snapshot.
 * <p>
 * A snapshot is built exclusively from the recipient's own group; it is never shared across
 * players belonging to different groups.
 *
 * @param schemaVersion wire layout version; see {@link #SCHEMA_VERSION}
 * @param stateVersion  the recipient-scoped sequence number; see {@link GroupSyncPayload#stateVersion()}
 * @param hasGroup      {@code true} if the recipient currently belongs to a group
 * @param groupName     the group's display name, or {@code ""} if {@code !hasGroup}
 * @param members       an unmodifiable, deterministically ordered snapshot of every current
 *                       member, or an empty list if {@code !hasGroup}
 */
public record GroupSnapshotPayload(
        int schemaVersion,
        long stateVersion,
        boolean hasGroup,
        String groupName,
        List<MemberSnapshot> members
) implements GroupSyncPayload {

    /** Current wire layout version for this payload type. */
    public static final int SCHEMA_VERSION = 2;

    /**
     * The first schema version whose members carry {@link MemberEffect}s. A snapshot encoded at an
     * older version simply omits that block, and decoding one yields members with no effects, so a
     * client or server from before effect synchronization stays readable.
     */
    public static final int SCHEMA_VERSION_WITH_EFFECTS = 2;

    public GroupSnapshotPayload {
        Objects.requireNonNull(groupName, "groupName");
        Objects.requireNonNull(members, "members");
        if (schemaVersion < 1) {
            throw new IllegalArgumentException("schemaVersion must be positive, but was " + schemaVersion);
        }
        if (stateVersion < 1) {
            throw new IllegalArgumentException("stateVersion must be positive, but was " + stateVersion);
        }
        if (!hasGroup && (!groupName.isEmpty() || !members.isEmpty())) {
            throw new IllegalArgumentException("a snapshot without a group must have an empty name and no members");
        }
        if (schemaVersion < SCHEMA_VERSION_WITH_EFFECTS
                && members.stream().anyMatch(member -> !member.effects().isEmpty())) {
            throw new IllegalArgumentException(
                    "schema version " + schemaVersion + " cannot carry member effects; use version "
                            + SCHEMA_VERSION_WITH_EFFECTS + " or newer");
        }
        members = Collections.unmodifiableList(new ArrayList<>(members));
    }

    /**
     * @return a snapshot signaling that the recipient does not currently belong to any group
     */
    public static GroupSnapshotPayload noGroup(long stateVersion) {
        return new GroupSnapshotPayload(SCHEMA_VERSION, stateVersion, false, "", List.of());
    }

    /**
     * @return a snapshot of a group the recipient currently belongs to
     */
    public static GroupSnapshotPayload of(long stateVersion, String groupName, List<MemberSnapshot> members) {
        return new GroupSnapshotPayload(SCHEMA_VERSION, stateVersion, true, groupName, members);
    }

    @Override
    public GroupSyncPayloadType type() {
        return GroupSyncPayloadType.SNAPSHOT;
    }
}
