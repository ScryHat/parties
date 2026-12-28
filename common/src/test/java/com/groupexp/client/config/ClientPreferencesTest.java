package com.groupexp.client.config;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Properties;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the named default ({@code showGroupEffects=true}), creation of a missing preferences file,
 * codec round-tripping, reload semantics, atomic persistence (including failure behavior), and
 * strict rejection of malformed or unsupported-version preference files.
 */
class ClientPreferencesTest {

    /** Kept inside the module's build directory so tests never write outside the project. */
    private static Path scratchDirectory() throws IOException {
        return Files.createDirectories(
                Path.of("build", "test-scratch", "client-config", UUID.randomUUID().toString()));
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    @Test
    void defaultsShowGroupEffectsAtTheCurrentVersion() {
        ClientPreferences defaults = ClientPreferences.defaults();

        assertEquals(ClientPreferences.CURRENT_VERSION, defaults.version());
        assertTrue(defaults.showGroupEffects());
        assertTrue(ClientPreferences.DEFAULT_SHOW_GROUP_EFFECTS);
    }

    @Test
    void rejectsANonPositiveVersion() {
        assertThrows(ClientPreferencesException.class, () -> ClientPreferences.of(0, true));
        assertThrows(ClientPreferencesException.class, () -> ClientPreferences.of(-1, true));
    }

    @Test
    void withShowGroupEffectsReturnsAnUpdatedCopyAtTheCurrentVersion() {
        ClientPreferences original = ClientPreferences.of(1, true);

        ClientPreferences updated = original.withShowGroupEffects(false);

        assertFalse(updated.showGroupEffects());
        assertEquals(ClientPreferences.CURRENT_VERSION, updated.version());
        // Original is untouched: this type is immutable.
        assertTrue(original.showGroupEffects());
    }

    @Test
    void codecRoundTripsEveryFieldExactly() {
        ClientPreferences original = ClientPreferences.of(1, false);

        ClientPreferences decoded = ClientPreferencesCodec.decode(ClientPreferencesCodec.encode(original));

        assertEquals(original, decoded);
    }

    @Test
    void codecRejectsMissingUnparsableAndTooNewEntries() {
        Properties valid = ClientPreferencesCodec.encode(ClientPreferences.defaults());

        Properties missing = new Properties();
        missing.putAll(valid);
        missing.remove(ClientPreferencesCodec.KEY_SHOW_GROUP_EFFECTS);
        assertThrows(ClientPreferencesException.class, () -> ClientPreferencesCodec.decode(missing));

        Properties missingVersion = new Properties();
        missingVersion.putAll(valid);
        missingVersion.remove(ClientPreferencesCodec.KEY_VERSION);
        assertThrows(ClientPreferencesException.class, () -> ClientPreferencesCodec.decode(missingVersion));

        Properties unparsableVersion = new Properties();
        unparsableVersion.putAll(valid);
        unparsableVersion.setProperty(ClientPreferencesCodec.KEY_VERSION, "not-a-number");
        assertThrows(ClientPreferencesException.class, () -> ClientPreferencesCodec.decode(unparsableVersion));

        Properties malformedBoolean = new Properties();
        malformedBoolean.putAll(valid);
        malformedBoolean.setProperty(ClientPreferencesCodec.KEY_SHOW_GROUP_EFFECTS, "yes");
        assertThrows(ClientPreferencesException.class, () -> ClientPreferencesCodec.decode(malformedBoolean));

        // Boolean.parseBoolean would silently treat "1" as false; this codec must reject it instead.
        Properties numericBoolean = new Properties();
        numericBoolean.putAll(valid);
        numericBoolean.setProperty(ClientPreferencesCodec.KEY_SHOW_GROUP_EFFECTS, "1");
        assertThrows(ClientPreferencesException.class, () -> ClientPreferencesCodec.decode(numericBoolean));

        Properties fromTheFuture = new Properties();
        fromTheFuture.putAll(valid);
        fromTheFuture.setProperty(
                ClientPreferencesCodec.KEY_VERSION, Integer.toString(ClientPreferences.CURRENT_VERSION + 1));
        assertThrows(ClientPreferencesException.class, () -> ClientPreferencesCodec.decode(fromTheFuture));
    }

    @Test
    void codecAcceptsCaseInsensitiveBooleans() {
        Properties properties = ClientPreferencesCodec.encode(ClientPreferences.defaults());
        properties.setProperty(ClientPreferencesCodec.KEY_SHOW_GROUP_EFFECTS, "FALSE");

        assertFalse(ClientPreferencesCodec.decode(properties).showGroupEffects());
    }

    @Test
    void aMissingFileIsCreatedWithDefaultsAndReloadedIdentically() throws IOException {
        Path directory = scratchDirectory();
        try {
            ClientPreferencesService service = new ClientPreferencesService(() -> directory);

            ClientPreferences created = service.get();
            assertEquals(ClientPreferences.defaults(), created);
            assertTrue(Files.exists(service.resolveConfigFile()));
            // Cached on subsequent calls, and identical when re-read from the file just written.
            assertEquals(created, service.get());
            assertEquals(created, new ClientPreferencesService(() -> directory).get());
            assertEquals(created, service.reload());
        } finally {
            deleteRecursively(directory);
        }
    }

    @Test
    void setShowGroupEffectsPersistsImmediatelyAndIsVisibleToAFreshServiceInstance() throws IOException {
        Path directory = scratchDirectory();
        try {
            ClientPreferencesService service = new ClientPreferencesService(() -> directory);
            service.get();

            ClientPreferences updated = service.setShowGroupEffects(false);

            assertFalse(updated.showGroupEffects());
            assertFalse(service.get().showGroupEffects());
            // A brand-new service instance reads the same file, proving the write actually landed on disk.
            assertFalse(new ClientPreferencesService(() -> directory).get().showGroupEffects());
            assertFalse(service.reload().showGroupEffects());

            ClientPreferences reverted = service.setShowGroupEffects(true);
            assertTrue(reverted.showGroupEffects());
            assertTrue(new ClientPreferencesService(() -> directory).get().showGroupEffects());
        } finally {
            deleteRecursively(directory);
        }
    }

    @Test
    void persistenceLeavesNoTemporaryFilesBehindAfterASuccessfulSave() throws IOException {
        Path directory = scratchDirectory();
        try {
            ClientPreferencesService service = new ClientPreferencesService(() -> directory);
            service.get();
            service.setShowGroupEffects(false);

            try (Stream<Path> entries = Files.list(directory)) {
                java.util.List<Path> remaining = entries.toList();
                assertEquals(1, remaining.size(), "expected only the preferences file, found: " + remaining);
                assertEquals(service.resolveConfigFile(), remaining.get(0));
            }
        } finally {
            deleteRecursively(directory);
        }
    }

    @Test
    void anInvalidFileFailsLoudlyInsteadOfSilentlyFallingBackToDefaults() throws IOException {
        Path directory = scratchDirectory();
        try {
            ClientPreferencesService service = new ClientPreferencesService(() -> directory);
            Properties broken = ClientPreferencesCodec.encode(ClientPreferences.defaults());
            broken.setProperty(ClientPreferencesCodec.KEY_SHOW_GROUP_EFFECTS, "maybe");
            Files.createDirectories(directory);
            try (OutputStream out = Files.newOutputStream(service.resolveConfigFile())) {
                broken.store(out, "test");
            }

            assertThrows(ClientPreferencesException.class, service::get);
        } finally {
            deleteRecursively(directory);
        }
    }

    @Test
    void anUnsupportedFutureVersionFailsLoudlyInsteadOfSilentlyFallingBackToDefaults() throws IOException {
        Path directory = scratchDirectory();
        try {
            ClientPreferencesService service = new ClientPreferencesService(() -> directory);
            Properties fromTheFuture = ClientPreferencesCodec.encode(ClientPreferences.defaults());
            fromTheFuture.setProperty(
                    ClientPreferencesCodec.KEY_VERSION, Integer.toString(ClientPreferences.CURRENT_VERSION + 1));
            Files.createDirectories(directory);
            try (OutputStream out = Files.newOutputStream(service.resolveConfigFile())) {
                fromTheFuture.store(out, "test");
            }

            assertThrows(ClientPreferencesException.class, service::get);
            // Repeated access must keep failing rather than falling back to defaults after the first try.
            assertThrows(ClientPreferencesException.class, service::get);
        } finally {
            deleteRecursively(directory);
        }
    }

    @Test
    void anUnreadableConfigDirectoryIsReportedRatherThanIgnored() throws IOException {
        Path directory = scratchDirectory();
        try {
            // A directory where the preferences file itself should live makes reading impossible.
            Path collision = directory.resolve(ClientPreferencesService.DEFAULT_FILE_NAME);
            Files.createDirectories(collision);

            ClientPreferencesService service = new ClientPreferencesService(() -> directory);
            assertThrows(UncheckedIOException.class, service::get);
        } finally {
            deleteRecursively(directory);
        }
    }
}
