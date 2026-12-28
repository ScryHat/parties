package com.groupexp.persistence.group;

import com.groupexp.Constants;
import com.groupexp.group.Group;
import com.groupexp.group.GroupMember;
import com.groupexp.group.GroupOperationError;
import com.groupexp.group.GroupOperationResult;
import com.groupexp.group.GroupService;
import com.groupexp.group.MemberProfile;
import com.groupexp.persistence.PersistentDataException;
import com.groupexp.persistence.PersistentValue;
import com.groupexp.persistence.PersistentValue.Compound;
import com.groupexp.persistence.PersistentValue.ListValue;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Encodes and decodes the full state of a {@link GroupService} (every group, its members, join
 * order, remainder rotation cursor, and cached member profiles) to and from a loader-neutral
 * {@link PersistentValue} tree.
 * <p>
 * The on-disk shape is versioned via {@link #CURRENT_VERSION} so the layout can evolve without
 * breaking older saves; a saved {@code version} newer than this build understands causes decoding
 * to fail loudly with a {@link GroupPersistenceException} rather than risk misinterpreting an
 * unknown schema (mirroring {@code com.groupexp.config.GroupExpConfigCodec}). Individual malformed
 * or semantically inconsistent entries -- an unparsable UUID, a duplicate group name, a player who
 * appears to belong to two groups at once -- are handled more leniently: each is logged clearly via
 * {@link Constants#LOG} and skipped, so a single corrupt entry cannot prevent every other group
 * from loading. {@link GroupService}'s existing one-group-per-player and duplicate-name invariants
 * (enforced by {@link GroupService#restoreGroup} and {@link GroupService#restoreMember}) are what
 * actually detect and reject the semantic inconsistencies; this codec only handles the
 * structural/format side (missing fields, wrong types, unparsable values).
 */
public final class GroupPersistenceCodec {

    /** Current schema version written by this build; bump when the on-disk layout changes incompatibly. */
    public static final int CURRENT_VERSION = 1;

    static final String KEY_VERSION = "version";
    static final String KEY_GROUPS = "groups";
    static final String KEY_NAME = "name";
    static final String KEY_CREATED_AT = "createdAt";
    static final String KEY_ROTATION_CURSOR = "rotationCursor";
    static final String KEY_MEMBERS = "members";
    static final String KEY_ID = "id";
    static final String KEY_DISPLAY_NAME = "displayName";
    static final String KEY_CACHED_AT = "cachedAt";
    static final String KEY_JOINED_AT = "joinedAt";
    static final String KEY_SKIN_VALUE = "skinValue";
    static final String KEY_SKIN_SIGNATURE = "skinSignature";

    private GroupPersistenceCodec() {
    }

    /**
     * Exports every group currently tracked by {@code service} into a loader-neutral persistent
     * value tree, in a shape that {@link #decode(Compound)} can later reconstruct exactly
     * (including creation order, join order, and remainder rotation state).
     */
    public static Compound encode(GroupService service) {
        List<PersistentValue> groupValues = new ArrayList<>();
        for (Group group : service.listGroups()) {
            List<PersistentValue> memberValues = new ArrayList<>();
            for (GroupMember member : group.members()) {
                MemberProfile profile = member.profile();
                Compound.Builder memberBuilder = Compound.builder()
                        .putString(KEY_ID, profile.id().toString())
                        .putString(KEY_DISPLAY_NAME, profile.displayName())
                        .putLong(KEY_CACHED_AT, profile.cachedAtEpochMillis())
                        .putLong(KEY_JOINED_AT, member.joinedAtEpochMillis());
                profile.skinTextureValue().ifPresent(value -> memberBuilder.putString(KEY_SKIN_VALUE, value));
                profile.skinTextureSignature().ifPresent(sig -> memberBuilder.putString(KEY_SKIN_SIGNATURE, sig));
                memberValues.add(memberBuilder.build());
            }

            Compound groupValue = Compound.builder()
                    .putString(KEY_NAME, group.name().raw())
                    .putLong(KEY_CREATED_AT, group.createdAtEpochMillis())
                    .putInt(KEY_ROTATION_CURSOR, group.remainderRotationCursor())
                    .putList(KEY_MEMBERS, memberValues)
                    .build();
            groupValues.add(groupValue);
        }

        return Compound.builder()
                .putInt(KEY_VERSION, CURRENT_VERSION)
                .putList(KEY_GROUPS, groupValues)
                .build();
    }

    /**
     * Rebuilds a fresh {@link GroupService} from a persistent value tree previously produced by
     * {@link #encode(GroupService)} (or loaded from disk by a loader adapter).
     *
     * @throws GroupPersistenceException if {@code root}'s saved version is newer than
     *                                    {@link #CURRENT_VERSION}
     */
    public static DecodeResult decode(Compound root) {
        int version;
        try {
            version = root.getInt(KEY_VERSION);
        } catch (PersistentDataException e) {
            throw new GroupPersistenceException("Saved group data is missing a valid '" + KEY_VERSION + "' field", e);
        }
        if (version > CURRENT_VERSION) {
            throw new GroupPersistenceException(
                    "Saved group data version " + version + " is newer than the highest version " + CURRENT_VERSION
                            + " supported by this build of the mod. Refusing to load data that may use a schema"
                            + " this build does not understand.");
        }

        GroupService service = new GroupService();
        boolean hadCorrections = false;

        ListValue groups;
        try {
            groups = root.getList(KEY_GROUPS);
        } catch (PersistentDataException e) {
            Constants.LOG.error("Saved group data is missing a valid '{}' list; restoring zero groups: {}",
                    KEY_GROUPS, e.getMessage());
            return new DecodeResult(service, true);
        }

        for (int i = 0; i < groups.size(); i++) {
            if (!decodeGroup(service, groups, i)) {
                hadCorrections = true;
            }
        }

        return new DecodeResult(service, hadCorrections);
    }

    /** @return {@code true} if the group at {@code index} was fully restored without issue */
    private static boolean decodeGroup(GroupService service, ListValue groups, int index) {
        Compound groupValue;
        try {
            groupValue = groups.getCompound(index);
        } catch (PersistentDataException e) {
            Constants.LOG.error("Skipping malformed group entry at index {}: {}", index, e.getMessage());
            return false;
        }

        String rawName;
        long createdAt;
        int rotationCursor;
        ListValue members;
        try {
            rawName = groupValue.getString(KEY_NAME);
            createdAt = groupValue.getLong(KEY_CREATED_AT);
            rotationCursor = groupValue.getInt(KEY_ROTATION_CURSOR);
            members = groupValue.getList(KEY_MEMBERS);
        } catch (PersistentDataException e) {
            Constants.LOG.error("Skipping malformed group entry at index {}: {}", index, e.getMessage());
            return false;
        }

        boolean ok = true;
        GroupOperationResult<Group> created = service.restoreGroup(rawName, createdAt, rotationCursor);
        if (created.isFailure()) {
            logRestoreFailure("group '" + rawName + "'", created.error(), created.message());
            return false;
        }

        // Members, in the same join order they were saved in. A group with zero members is a
        // normal, valid restored state (see GroupService#createGroup(String, long)).
        for (int i = 0; i < members.size(); i++) {
            DecodedMember decoded = decodeMember(members, i, rawName);
            if (decoded == null) {
                ok = false;
                continue;
            }
            GroupOperationResult<Group> added =
                    service.restoreMember(rawName, decoded.profile(), decoded.joinedAtEpochMillis());
            if (added.isFailure()) {
                logRestoreFailure("member " + decoded.profile().id() + " of group '" + rawName + "'",
                        added.error(), added.message());
                ok = false;
            }
        }
        return ok;
    }

    private static DecodedMember decodeMember(ListValue members, int index, String rawGroupName) {
        Compound memberValue;
        try {
            memberValue = members.getCompound(index);
        } catch (PersistentDataException e) {
            Constants.LOG.error("Skipping malformed member entry {} of group '{}': {}", index, rawGroupName,
                    e.getMessage());
            return null;
        }

        UUID id;
        String displayName;
        long cachedAt;
        long joinedAt;
        try {
            id = UUID.fromString(memberValue.getString(KEY_ID));
            displayName = memberValue.getString(KEY_DISPLAY_NAME);
            cachedAt = memberValue.getLong(KEY_CACHED_AT);
            joinedAt = memberValue.getLong(KEY_JOINED_AT);
        } catch (PersistentDataException | IllegalArgumentException e) {
            Constants.LOG.error("Skipping malformed member entry {} of group '{}': {}", index, rawGroupName,
                    e.getMessage());
            return null;
        }

        String skinValue = memberValue.getStringOptional(KEY_SKIN_VALUE).orElse(null);
        String skinSignature = memberValue.getStringOptional(KEY_SKIN_SIGNATURE).orElse(null);

        MemberProfile profile;
        try {
            profile = MemberProfile.of(id, displayName, cachedAt, skinValue, skinSignature);
        } catch (IllegalArgumentException e) {
            Constants.LOG.error("Skipping malformed member entry {} of group '{}': {}", index, rawGroupName,
                    e.getMessage());
            return null;
        }
        return new DecodedMember(profile, joinedAt);
    }

    private static void logRestoreFailure(String subject, GroupOperationError error, String message) {
        Constants.LOG.error("Skipping {} during restore ({}): {}", subject, error, message);
    }

    private record DecodedMember(MemberProfile profile, long joinedAtEpochMillis) {
    }

    /**
     * The outcome of {@link #decode(Compound)}: the rebuilt service plus whether any entry had to
     * be skipped or otherwise corrected during restoration.
     *
     * @param service       the freshly rebuilt group service
     * @param hadCorrections {@code true} if one or more malformed or semantically inconsistent
     *                       entries were dropped while restoring; callers (typically
     *                       {@code GroupRepository}) can use this to force an immediate re-save of
     *                       the now-cleaned-up state rather than silently drifting further from
     *                       what is on disk
     */
    public record DecodeResult(GroupService service, boolean hadCorrections) {
    }
}
