package com.groupexp.client.config;

import java.util.Locale;
import java.util.Properties;

/**
 * Encodes and decodes {@link ClientPreferences} using the JDK's built-in {@link Properties} format,
 * so no additional runtime dependency is required to persist client preferences. This mirrors
 * {@code com.groupexp.config.GroupExpConfigCodec} but is kept entirely independent so client
 * preferences can evolve (or fail) without any coupling to server configuration.
 */
public final class ClientPreferencesCodec {

    /** Property key for {@link ClientPreferences#version()}. */
    public static final String KEY_VERSION = "config-version";

    /** Property key for {@link ClientPreferences#showGroupEffects()}. */
    public static final String KEY_SHOW_GROUP_EFFECTS = "show-group-effects";

    private static final String HEADER =
            "Group Experience client preferences. This file is local to this client installation only "
                    + "and is never read by, or synced to, a server. Values are validated on load; invalid "
                    + "or unrecognized entries will cause loading to fail with a descriptive error instead "
                    + "of silently discarding your settings.";

    private ClientPreferencesCodec() {
    }

    /** Converts validated {@link ClientPreferences} into a {@link Properties} ready to be written to disk. */
    public static Properties encode(ClientPreferences preferences) {
        Properties properties = new Properties();
        properties.setProperty(KEY_VERSION, Integer.toString(preferences.version()));
        properties.setProperty(KEY_SHOW_GROUP_EFFECTS, Boolean.toString(preferences.showGroupEffects()));
        return properties;
    }

    /** Descriptive comment written at the top of newly-created preference files. */
    public static String fileHeader() {
        return HEADER;
    }

    /**
     * Decodes and validates {@link ClientPreferences} from previously-loaded {@link Properties}.
     *
     * @throws ClientPreferencesException if the version is unsupported, or any required key is
     *                                     missing or does not hold a recognizable value
     */
    public static ClientPreferences decode(Properties properties) {
        int version = readInt(properties, KEY_VERSION);
        if (version > ClientPreferences.CURRENT_VERSION) {
            throw new ClientPreferencesException(
                    "Client preferences " + KEY_VERSION + "=" + version + " is newer than the highest "
                            + "version " + ClientPreferences.CURRENT_VERSION + " supported by this build of "
                            + "the mod. Refusing to load a preferences file that may use a schema this build "
                            + "does not understand.");
        }

        boolean showGroupEffects = readBoolean(properties, KEY_SHOW_GROUP_EFFECTS);

        // ClientPreferences' canonical constructor validates the version is positive; this call
        // cannot fail given version is already known to be in [1, CURRENT_VERSION].
        return ClientPreferences.of(version, showGroupEffects);
    }

    private static String readRequired(Properties properties, String key) {
        String value = properties.getProperty(key);
        if (value == null || value.isBlank()) {
            throw new ClientPreferencesException("Missing required client preference key '" + key + "'");
        }
        return value.trim();
    }

    private static int readInt(Properties properties, String key) {
        String value = readRequired(properties, key);
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new ClientPreferencesException(
                    "Client preference key '" + key + "' must be an integer, but was '" + value + "'", e);
        }
    }

    /**
     * Parses a strict boolean: only the exact (case-insensitive) tokens {@code "true"} and
     * {@code "false"} are accepted. Unlike {@link Boolean#parseBoolean(String)}, any other value
     * (typos, numeric flags, empty strings) is rejected instead of silently treated as {@code false},
     * so a corrupted file fails loudly rather than quietly disabling the preference.
     */
    private static boolean readBoolean(Properties properties, String key) {
        String value = readRequired(properties, key);
        String normalized = value.toLowerCase(Locale.ROOT);
        if (normalized.equals("true")) {
            return true;
        }
        if (normalized.equals("false")) {
            return false;
        }
        throw new ClientPreferencesException(
                "Client preference key '" + key + "' must be 'true' or 'false', but was '" + value + "'");
    }
}
