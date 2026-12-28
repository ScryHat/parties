package com.groupexp.group;

/**
 * The reasons a {@link GroupService} operation can fail. Every failing operation returns exactly
 * one of these via {@link GroupOperationResult#error()}, so callers (commands, networking, HUD)
 * can react programmatically instead of parsing human-readable messages.
 */
public enum GroupOperationError {

    /**
     * The supplied group name is not 1-32 ASCII letters, digits, underscores, or hyphens.
     */
    INVALID_NAME,

    /**
     * A group with the same case-insensitive name already exists.
     */
    DUPLICATE_GROUP,

    /**
     * No group exists with the given (validly formatted) name.
     */
    UNKNOWN_GROUP,

    /**
     * The operation expected the player to currently belong to some group, but they do not
     * belong to any.
     */
    UNKNOWN_PLAYER,

    /**
     * The operation expected the player to be a member of a specific, otherwise-known group, but
     * they are not a member of that particular group.
     */
    UNKNOWN_MEMBERSHIP,

    /**
     * The player is already a member of the group they attempted to join.
     */
    ALREADY_MEMBER,

    /**
     * The player already belongs to a different group; the one-group-per-player invariant
     * forbids joining or creating another one until they leave it.
     */
    MEMBER_OF_OTHER_GROUP
}
