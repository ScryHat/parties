package com.groupexp.config;

import java.util.Properties;

/**
 * Encodes and decodes a {@link GroupExpConfig} using the JDK's built-in {@link Properties} format, so no
 * additional runtime dependency is required to persist server configuration.
 */
public final class GroupExpConfigCodec {

    /** Property key for {@link GroupExpConfig#version()}. */
    public static final String KEY_VERSION = "config-version";

    /** Property key for {@link GroupExpConfig#sharingRadiusBlocks()}. */
    public static final String KEY_SHARING_RADIUS_BLOCKS = "sharing-radius-blocks";

    /** Property key for {@link GroupExpConfig#xpMagnetSpeedMultiplier()}. */
    public static final String KEY_XP_MAGNET_SPEED_MULTIPLIER = "xp-magnet-speed-multiplier";

    /** Property key for {@link GroupExpConfig#reservationLifetimeSeconds()}. */
    public static final String KEY_RESERVATION_LIFETIME_SECONDS = "reservation-lifetime-seconds";

    private static final String HEADER =
            "Group Experience server configuration. Values are validated on load; invalid or out-of-range"
                    + " entries will cause the server to fail to start with a descriptive error instead of"
                    + " silently falling back to defaults.";

    private GroupExpConfigCodec() {
    }

    /**
     * Converts a validated {@link GroupExpConfig} into a {@link Properties} instance ready to be written to
     * disk.
     */
    public static Properties encode(GroupExpConfig config) {
        Properties properties = new Properties();
        properties.setProperty(KEY_VERSION, Integer.toString(config.version()));
        properties.setProperty(KEY_SHARING_RADIUS_BLOCKS, Double.toString(config.sharingRadiusBlocks()));
        properties.setProperty(KEY_XP_MAGNET_SPEED_MULTIPLIER, Double.toString(config.xpMagnetSpeedMultiplier()));
        properties.setProperty(
                KEY_RESERVATION_LIFETIME_SECONDS, Long.toString(config.reservationLifetimeSeconds()));
        return properties;
    }

    /** Descriptive comment written at the top of newly-created configuration files. */
    public static String fileHeader() {
        return HEADER;
    }

    /**
     * Decodes and validates a {@link GroupExpConfig} from previously-loaded {@link Properties}.
     *
     * @throws ConfigValidationException if any required key is missing, unparsable, or fails validation
     */
    public static GroupExpConfig decode(Properties properties) {
        int version = readInt(properties, KEY_VERSION);
        double sharingRadiusBlocks = readDouble(properties, KEY_SHARING_RADIUS_BLOCKS);
        double xpMagnetSpeedMultiplier = readDouble(properties, KEY_XP_MAGNET_SPEED_MULTIPLIER);
        long reservationLifetimeSeconds = readLong(properties, KEY_RESERVATION_LIFETIME_SECONDS);

        if (version > GroupExpConfig.CURRENT_VERSION) {
            throw new ConfigValidationException(
                    "Configuration " + KEY_VERSION + "=" + version + " is newer than the highest version "
                            + GroupExpConfig.CURRENT_VERSION + " supported by this build of the mod. Refusing"
                            + " to load a config file that may use a schema this build does not understand.");
        }

        // GroupExpConfig's canonical constructor performs full range/finiteness validation and throws
        // ConfigValidationException with a precise message if any field is out of bounds.
        return GroupExpConfig.of(version, sharingRadiusBlocks, xpMagnetSpeedMultiplier, reservationLifetimeSeconds);
    }

    private static String readRequired(Properties properties, String key) {
        String value = properties.getProperty(key);
        if (value == null || value.isBlank()) {
            throw new ConfigValidationException("Missing required configuration key '" + key + "'");
        }
        return value.trim();
    }

    private static int readInt(Properties properties, String key) {
        String value = readRequired(properties, key);
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new ConfigValidationException(
                    "Configuration key '" + key + "' must be an integer, but was '" + value + "'", e);
        }
    }

    private static double readDouble(Properties properties, String key) {
        String value = readRequired(properties, key);
        try {
            double parsed = Double.parseDouble(value);
            if (!Double.isFinite(parsed)) {
                throw new ConfigValidationException(
                        "Configuration key '" + key + "' must be a finite number, but was '" + value + "'");
            }
            return parsed;
        } catch (NumberFormatException e) {
            throw new ConfigValidationException(
                    "Configuration key '" + key + "' must be a number, but was '" + value + "'", e);
        }
    }

    private static long readLong(Properties properties, String key) {
        String value = readRequired(properties, key);
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw new ConfigValidationException(
                    "Configuration key '" + key + "' must be an integer, but was '" + value + "'", e);
        }
    }
}
