package com.groupexp.config;

import com.groupexp.Constants;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Properties;

/**
 * Loads, validates, persists, and caches the server-authoritative {@link GroupExpConfig}.
 * <p>
 * The filesystem location is supplied via an injected {@link ConfigDirectoryProvider} so that loader
 * adapters (Fabric, NeoForge, ...) can point this service at their own platform-specific config directory
 * without common code ever depending on loader APIs.
 * <p>
 * Behavior contract:
 * <ul>
 *     <li>If the config file does not exist, one is created next to the default values described in
 *     {@link GroupExpConfig#defaults()} and that default configuration is returned.</li>
 *     <li>If the config file exists but any value is missing, unparsable, or fails validation, loading
 *     fails loudly: the problem is logged via {@link Constants#LOG} and a {@link ConfigValidationException}
 *     is thrown. Invalid configuration is never silently replaced with defaults or otherwise "fixed up",
 *     since that could mask a real misconfiguration on a live server.</li>
 * </ul>
 * This class is not thread-safe by design; callers are expected to load configuration once during startup
 * on a single thread, consistent with how the rest of the mod bootstraps.
 */
public final class GroupExpConfigService {

    /** Default file name for the server configuration, relative to the injected config directory. */
    public static final String DEFAULT_FILE_NAME = "groupexp-server.properties";

    private final ConfigDirectoryProvider directoryProvider;
    private final String fileName;

    private GroupExpConfig cachedConfig;

    public GroupExpConfigService(ConfigDirectoryProvider directoryProvider) {
        this(directoryProvider, DEFAULT_FILE_NAME);
    }

    public GroupExpConfigService(ConfigDirectoryProvider directoryProvider, String fileName) {
        this.directoryProvider = Objects.requireNonNull(directoryProvider, "directoryProvider");
        this.fileName = Objects.requireNonNull(fileName, "fileName");
    }

    /**
     * Returns the previously loaded configuration, loading (or creating) it first if this is the first
     * call.
     *
     * @throws ConfigValidationException if the on-disk configuration exists but is invalid
     * @throws UncheckedIOException      if the configuration file could not be read from or written to disk
     */
    public GroupExpConfig get() {
        if (cachedConfig == null) {
            cachedConfig = loadOrCreate();
        }
        return cachedConfig;
    }

    /**
     * Forces the configuration to be re-read from disk, replacing any cached value.
     *
     * @throws ConfigValidationException if the on-disk configuration exists but is invalid
     * @throws UncheckedIOException      if the configuration file could not be read from or written to disk
     */
    public GroupExpConfig reload() {
        cachedConfig = loadOrCreate();
        return cachedConfig;
    }

    /** Resolves the full path to the configuration file using the injected directory provider. */
    public Path resolveConfigFile() {
        return directoryProvider.getConfigDirectory().resolve(fileName);
    }

    private GroupExpConfig loadOrCreate() {
        Path configFile = resolveConfigFile();
        try {
            if (Files.notExists(configFile)) {
                GroupExpConfig defaults = GroupExpConfig.defaults();
                writeToDisk(configFile, defaults);
                Constants.LOG.info(
                        "No configuration file found at {}; created one with defaults (sharing radius={} "
                                + "blocks, xp magnet speed multiplier={}x, reservation lifetime={}s)",
                        configFile, defaults.sharingRadiusBlocks(), defaults.xpMagnetSpeedMultiplier(),
                        defaults.reservationLifetimeSeconds());
                return defaults;
            }

            Properties properties = readFromDisk(configFile);
            try {
                GroupExpConfig config = GroupExpConfigCodec.decode(properties);
                Constants.LOG.info("Loaded configuration from {}", configFile);
                return config;
            } catch (ConfigValidationException e) {
                Constants.LOG.error("Invalid configuration in {}: {}", configFile, e.getMessage());
                throw e;
            }
        } catch (IOException e) {
            Constants.LOG.error("Failed to read or write configuration file {}: {}", configFile, e.getMessage());
            throw new UncheckedIOException("Failed to read or write configuration file " + configFile, e);
        }
    }

    private static Properties readFromDisk(Path configFile) throws IOException {
        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(configFile)) {
            properties.load(in);
        }
        return properties;
    }

    private static void writeToDisk(Path configFile, GroupExpConfig config) throws IOException {
        Path parent = configFile.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Properties properties = GroupExpConfigCodec.encode(config);
        try (OutputStream out = Files.newOutputStream(configFile)) {
            properties.store(out, GroupExpConfigCodec.fileHeader());
        }
    }
}
