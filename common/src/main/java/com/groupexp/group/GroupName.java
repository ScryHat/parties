package com.groupexp.group;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A validated, case-insensitive group identity.
 * <p>
 * Two names refer to the same group if and only if their normalized {@linkplain #key() keys}
 * are equal, regardless of the letter case used when the name was first typed. The original
 * casing supplied by the creator is preserved separately as the {@linkplain #raw() display form}
 * so it can be shown back to players unchanged.
 * <p>
 * Valid names consist of 1 to 32 ASCII letters, digits, underscores, or hyphens. No other
 * characters (including whitespace) are permitted. Use {@link #tryParse(String)} to obtain an
 * instance; it never throws for malformed input.
 */
public final class GroupName {

    private static final int MAX_LENGTH = 32;
    private static final Pattern VALID_PATTERN = Pattern.compile("[A-Za-z0-9_-]{1," + MAX_LENGTH + "}");

    private final String raw;
    private final String key;

    private GroupName(String raw) {
        this.raw = raw;
        this.key = raw.toLowerCase(Locale.ROOT);
    }

    /**
     * Validates and wraps the given candidate name.
     *
     * @param candidate the raw, user-supplied name; may be {@code null}
     * @return a populated {@link Optional} if {@code candidate} is 1-32 ASCII letters, digits,
     * underscores, or hyphens; {@link Optional#empty()} otherwise
     */
    public static Optional<GroupName> tryParse(String candidate) {
        if (candidate == null || !VALID_PATTERN.matcher(candidate).matches()) {
            return Optional.empty();
        }
        return Optional.of(new GroupName(candidate));
    }

    /**
     * @return {@code true} if {@code candidate} would be accepted by {@link #tryParse(String)}
     */
    public static boolean isValid(String candidate) {
        return candidate != null && VALID_PATTERN.matcher(candidate).matches();
    }

    /**
     * @return the original, unmodified display form of this name (the casing first used to
     * create the group)
     */
    public String raw() {
        return raw;
    }

    /**
     * @return the normalized, lower-cased form of this name used for case-insensitive identity
     * comparisons and as the canonical lookup key
     */
    public String key() {
        return key;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof GroupName groupName)) {
            return false;
        }
        return key.equals(groupName.key);
    }

    @Override
    public int hashCode() {
        return Objects.hash(key);
    }

    @Override
    public String toString() {
        return raw;
    }
}
