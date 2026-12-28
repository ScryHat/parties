package com.groupexp.config;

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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the named configuration defaults (128-block radius, 2.0x magnet, five-minute reservation),
 * strict validation of every field, and the load/create behavior a server start depends on:
 * a missing file is created with defaults, an invalid one fails loudly instead of being replaced.
 */
class GroupExpConfigTest {

    /** Kept inside the module's build directory so tests never write outside the project. */
    private static Path scratchDirectory() throws IOException {
        return Files.createDirectories(Path.of("build", "test-scratch", "config", UUID.randomUUID().toString()));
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
    void defaultsMatchTheDocumentedNamedValues() {
        GroupExpConfig defaults = GroupExpConfig.defaults();

        assertEquals(GroupExpConfig.CURRENT_VERSION, defaults.version());
        assertEquals(128.0, defaults.sharingRadiusBlocks());
        assertEquals(2.0, defaults.xpMagnetSpeedMultiplier());
        assertEquals(300L, defaults.reservationLifetimeSeconds());
    }

    @Test
    void rejectsEveryOutOfRangeOrNonFiniteValue() {
        assertThrows(ConfigValidationException.class, () -> GroupExpConfig.of(1, -1.0, 2.0, 300L));
        assertThrows(ConfigValidationException.class,
                () -> GroupExpConfig.of(1, GroupExpConfig.MAX_SHARING_RADIUS_BLOCKS + 1, 2.0, 300L));
        assertThrows(ConfigValidationException.class, () -> GroupExpConfig.of(1, Double.NaN, 2.0, 300L));
        assertThrows(ConfigValidationException.class,
                () -> GroupExpConfig.of(1, Double.POSITIVE_INFINITY, 2.0, 300L));
        assertThrows(ConfigValidationException.class, () -> GroupExpConfig.of(1, 128.0, 0.0, 300L));
        assertThrows(ConfigValidationException.class, () -> GroupExpConfig.of(1, 128.0, -2.0, 300L));
        assertThrows(ConfigValidationException.class,
                () -> GroupExpConfig.of(1, 128.0, Double.POSITIVE_INFINITY, 300L));
        assertThrows(ConfigValidationException.class,
                () -> GroupExpConfig.of(1, 128.0, 2.0, GroupExpConfig.MIN_RESERVATION_LIFETIME_SECONDS - 1));
        assertThrows(ConfigValidationException.class,
                () -> GroupExpConfig.of(1, 128.0, 2.0, GroupExpConfig.MAX_RESERVATION_LIFETIME_SECONDS + 1));
    }

    @Test
    void acceptsTheInclusiveBoundsIncludingAZeroRadius() {
        assertEquals(0.0, GroupExpConfig.of(1, GroupExpConfig.MIN_SHARING_RADIUS_BLOCKS, 2.0, 300L)
                .sharingRadiusBlocks());
        assertEquals(GroupExpConfig.MAX_SHARING_RADIUS_BLOCKS,
                GroupExpConfig.of(1, GroupExpConfig.MAX_SHARING_RADIUS_BLOCKS, 2.0, 300L).sharingRadiusBlocks());
        assertEquals(GroupExpConfig.MIN_RESERVATION_LIFETIME_SECONDS,
                GroupExpConfig.of(1, 128.0, 2.0, GroupExpConfig.MIN_RESERVATION_LIFETIME_SECONDS)
                        .reservationLifetimeSeconds());
        assertEquals(GroupExpConfig.MAX_RESERVATION_LIFETIME_SECONDS,
                GroupExpConfig.of(1, 128.0, 2.0, GroupExpConfig.MAX_RESERVATION_LIFETIME_SECONDS)
                        .reservationLifetimeSeconds());
    }

    @Test
    void codecRoundTripsEveryFieldExactly() {
        GroupExpConfig original = GroupExpConfig.of(1, 64.5, 3.25, 42L);

        GroupExpConfig decoded = GroupExpConfigCodec.decode(GroupExpConfigCodec.encode(original));

        assertEquals(original, decoded);
    }

    @Test
    void codecRejectsMissingUnparsableAndTooNewEntries() {
        Properties valid = GroupExpConfigCodec.encode(GroupExpConfig.defaults());

        Properties missing = new Properties();
        missing.putAll(valid);
        missing.remove(GroupExpConfigCodec.KEY_SHARING_RADIUS_BLOCKS);
        assertThrows(ConfigValidationException.class, () -> GroupExpConfigCodec.decode(missing));

        Properties unparsable = new Properties();
        unparsable.putAll(valid);
        unparsable.setProperty(GroupExpConfigCodec.KEY_XP_MAGNET_SPEED_MULTIPLIER, "fast");
        assertThrows(ConfigValidationException.class, () -> GroupExpConfigCodec.decode(unparsable));

        Properties nonFinite = new Properties();
        nonFinite.putAll(valid);
        nonFinite.setProperty(GroupExpConfigCodec.KEY_SHARING_RADIUS_BLOCKS, "NaN");
        assertThrows(ConfigValidationException.class, () -> GroupExpConfigCodec.decode(nonFinite));

        Properties fromTheFuture = new Properties();
        fromTheFuture.putAll(valid);
        fromTheFuture.setProperty(GroupExpConfigCodec.KEY_VERSION,
                Integer.toString(GroupExpConfig.CURRENT_VERSION + 1));
        assertThrows(ConfigValidationException.class, () -> GroupExpConfigCodec.decode(fromTheFuture));

        Properties outOfRange = new Properties();
        outOfRange.putAll(valid);
        outOfRange.setProperty(GroupExpConfigCodec.KEY_RESERVATION_LIFETIME_SECONDS, "0");
        assertThrows(ConfigValidationException.class, () -> GroupExpConfigCodec.decode(outOfRange));
    }

    @Test
    void aMissingFileIsCreatedWithDefaultsAndReloadedIdentically() throws IOException {
        Path directory = scratchDirectory();
        try {
            GroupExpConfigService service = new GroupExpConfigService(() -> directory);

            GroupExpConfig created = service.get();
            assertEquals(GroupExpConfig.defaults(), created);
            assertTrue(Files.exists(service.resolveConfigFile()));
            // Cached on subsequent calls, and identical when re-read from the file just written.
            assertEquals(created, service.get());
            assertEquals(created, new GroupExpConfigService(() -> directory).get());
            assertEquals(created, service.reload());
        } finally {
            deleteRecursively(directory);
        }
    }

    @Test
    void anInvalidFileFailsLoudlyInsteadOfSilentlyFallingBackToDefaults() throws IOException {
        Path directory = scratchDirectory();
        try {
            GroupExpConfigService service = new GroupExpConfigService(() -> directory);
            Properties broken = GroupExpConfigCodec.encode(GroupExpConfig.defaults());
            broken.setProperty(GroupExpConfigCodec.KEY_SHARING_RADIUS_BLOCKS, "-5");
            Files.createDirectories(directory);
            try (OutputStream out = Files.newOutputStream(service.resolveConfigFile())) {
                broken.store(out, "test");
            }

            assertThrows(ConfigValidationException.class, service::get);
        } finally {
            deleteRecursively(directory);
        }
    }

    @Test
    void anUnreadableConfigDirectoryIsReportedRatherThanIgnored() throws IOException {
        Path directory = scratchDirectory();
        try {
            // A regular file where the config file itself should live makes reading impossible.
            Path collision = directory.resolve(GroupExpConfigService.DEFAULT_FILE_NAME);
            Files.createDirectories(collision);

            GroupExpConfigService service = new GroupExpConfigService(() -> directory);
            assertThrows(UncheckedIOException.class, service::get);
        } finally {
            deleteRecursively(directory);
        }
    }
}
