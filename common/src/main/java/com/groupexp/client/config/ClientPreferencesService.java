package com.groupexp.client.config;

import com.groupexp.Constants;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Objects;
import java.util.Properties;

/**
 * Loads, validates, persists, and caches the client-only {@link ClientPreferences}.
 * <p>
 * The filesystem location is supplied via an injected {@link ClientConfigDirectoryProvider} so that
 * loader adapters (Fabric, NeoForge, ...) can point this service at their own platform-specific
 * client config directory without common code ever depending on loader APIs. This service is
 * entirely separate from {@code com.groupexp.config.GroupExpConfigService}: it is only ever
 * constructed from client-only entry points and must never be reached from a dedicated server.
 * <p>
 * Behavior contract:
 * <ul>
 *     <li>If the preferences file does not exist, one is created with {@link ClientPreferences#defaults()}
 *     and that default value is returned.</li>
 *     <li>If the file exists but any value is missing, unparsable, or uses an unsupported schema
 *     version, loading fails loudly: the problem is logged via {@link Constants#LOG} and a
 *     {@link ClientPreferencesException} is thrown. Invalid preferences are never silently replaced
 *     with defaults or otherwise "fixed up".</li>
 *     <li>Every change made through {@link #setShowGroupEffects(boolean)} is written to disk
 *     immediately and atomically: the new content is written to a temporary file in the same
 *     directory and then moved into place, so a crash or concurrent read can never observe a
 *     partially-written or truncated preferences file.</li>
 * </ul>
 * This class is not thread-safe by design; callers are expected to load and mutate preferences from
 * the client (render) thread, consistent with how the rest of the client bootstraps and runs.
 */
public final class ClientPreferencesService {

    /** Default file name for client preferences, relative to the injected config directory. */
    public static final String DEFAULT_FILE_NAME = "groupexp-client.properties";

    private final ClientConfigDirectoryProvider directoryProvider;
    private final String fileName;

    private ClientPreferences cachedPreferences;

    public ClientPreferencesService(ClientConfigDirectoryProvider directoryProvider) {
        this(directoryProvider, DEFAULT_FILE_NAME);
    }

    public ClientPreferencesService(ClientConfigDirectoryProvider directoryProvider, String fileName) {
        this.directoryProvider = Objects.requireNonNull(directoryProvider, "directoryProvider");
        this.fileName = Objects.requireNonNull(fileName, "fileName");
    }

    /**
     * Returns the previously loaded preferences, loading (or creating) them first if this is the
     * first call.
     *
     * @throws ClientPreferencesException if the on-disk preferences exist but are invalid
     * @throws UncheckedIOException       if the preferences file could not be read from or written to disk
     */
    public ClientPreferences get() {
        if (cachedPreferences == null) {
            cachedPreferences = loadOrCreate();
        }
        return cachedPreferences;
    }

    /**
     * Forces preferences to be re-read from disk, replacing any cached value.
     *
     * @throws ClientPreferencesException if the on-disk preferences exist but are invalid
     * @throws UncheckedIOException       if the preferences file could not be read from or written to disk
     */
    public ClientPreferences reload() {
        cachedPreferences = loadOrCreate();
        return cachedPreferences;
    }

    /**
     * Updates whether group effects should be shown and persists the change to disk immediately and
     * atomically before returning.
     *
     * @return the updated, now-cached and now-persisted preferences
     * @throws UncheckedIOException if the preferences file could not be written to disk
     */
    public ClientPreferences setShowGroupEffects(boolean showGroupEffects) {
        ClientPreferences updated = get().withShowGroupEffects(showGroupEffects);
        Path preferencesFile = resolveConfigFile();
        try {
            writeToDiskAtomically(preferencesFile, updated);
        } catch (IOException e) {
            Constants.LOG.error(
                    "Failed to write client preferences file {}: {}", preferencesFile, e.getMessage());
            throw new UncheckedIOException("Failed to write client preferences file " + preferencesFile, e);
        }
        cachedPreferences = updated;
        return updated;
    }

    /** Resolves the full path to the preferences file using the injected directory provider. */
    public Path resolveConfigFile() {
        return directoryProvider.getClientConfigDirectory().resolve(fileName);
    }

    private ClientPreferences loadOrCreate() {
        Path preferencesFile = resolveConfigFile();
        try {
            if (Files.notExists(preferencesFile)) {
                ClientPreferences defaults = ClientPreferences.defaults();
                writeToDiskAtomically(preferencesFile, defaults);
                Constants.LOG.info(
                        "No client preferences file found at {}; created one with defaults "
                                + "(showGroupEffects={})",
                        preferencesFile, defaults.showGroupEffects());
                return defaults;
            }

            Properties properties = readFromDisk(preferencesFile);
            try {
                ClientPreferences preferences = ClientPreferencesCodec.decode(properties);
                Constants.LOG.info("Loaded client preferences from {}", preferencesFile);
                return preferences;
            } catch (ClientPreferencesException e) {
                Constants.LOG.error("Invalid client preferences in {}: {}", preferencesFile, e.getMessage());
                throw e;
            }
        } catch (IOException e) {
            Constants.LOG.error(
                    "Failed to read or write client preferences file {}: {}", preferencesFile, e.getMessage());
            throw new UncheckedIOException(
                    "Failed to read or write client preferences file " + preferencesFile, e);
        }
    }

    private static Properties readFromDisk(Path preferencesFile) throws IOException {
        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(preferencesFile)) {
            properties.load(in);
        }
        return properties;
    }

    /**
     * Writes {@code preferences} to {@code preferencesFile} atomically: the encoded content is first
     * written in full to a sibling temporary file, which is then moved into place with
     * {@link StandardCopyOption#ATOMIC_MOVE} so readers never observe a partially-written file. Falls
     * back to a non-atomic replace only if the underlying filesystem cannot support an atomic move
     * (for example, some network filesystems); the write is still all-or-nothing from the temp file's
     * perspective either way.
     */
    private static void writeToDiskAtomically(Path preferencesFile, ClientPreferences preferences)
            throws IOException {
        Path parent = preferencesFile.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }

        Path tempFile = Files.createTempFile(parent, preferencesFile.getFileName().toString(), ".tmp");
        try {
            Properties properties = ClientPreferencesCodec.encode(preferences);
            try (OutputStream out = Files.newOutputStream(tempFile)) {
                properties.store(out, ClientPreferencesCodec.fileHeader());
            }
            try {
                Files.move(tempFile, preferencesFile,
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tempFile, preferencesFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            // If the move succeeded, the temp file no longer exists at this path and this is a no-op.
            // If any step above failed, this cleans up the partial temp file instead of leaking it.
            Files.deleteIfExists(tempFile);
        }
    }
}
