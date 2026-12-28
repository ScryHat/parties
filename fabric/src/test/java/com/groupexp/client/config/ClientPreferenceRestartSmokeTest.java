package com.groupexp.client.config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Cross-process smoke test for the client-only {@code showGroupEffects} preference: each "client
 * session" is a genuinely separate JVM ({@link ClientPreferenceRestartProcess}) that initializes
 * the mod's client entry point against the same config directory, so what is asserted is that the
 * preference survives a real client restart rather than a value cached in one test JVM.
 * <p>
 * Two isolated clients cannot be launched headlessly (a Minecraft client needs a window and a
 * rendering context), so this covers the part of that scenario that does not need one: the command
 * is applied entirely locally, its effect is written to that installation's own config file, and a
 * freshly started client reads it back. Two config directories additionally stand in for two
 * separate client installations, proving one client's choice never leaks into the other's.
 */
class ClientPreferenceRestartSmokeTest {

    private static final long PROCESS_TIMEOUT_SECONDS = 120L;

    private Path scratchDirectory;

    @BeforeEach
    void setUp() throws IOException {
        scratchDirectory = Files.createDirectories(
                Path.of("build", "test-scratch", "client-restart", UUID.randomUUID().toString()));
    }

    @AfterEach
    void tearDown() throws IOException {
        if (!Files.exists(scratchDirectory)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(scratchDirectory)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    /**
     * Starts one client session in a fresh JVM on this test's exact classpath and waits for it.
     *
     * @param expected what that session must load {@code showGroupEffects} as at startup
     * @param command  {@code "on"}/{@code "off"} to also run {@code /groupExpClient effects ...},
     *                 or {@code null} to only start up and read
     */
    private String runClientSession(Path configDirectory, boolean expected, String command)
            throws IOException, InterruptedException {
        List<String> argv = new ArrayList<>(List.of(
                ProcessHandle.current().info().command().orElse(
                        Path.of(System.getProperty("java.home"), "bin", "java").toString()),
                "-cp", System.getProperty("java.class.path"),
                ClientPreferenceRestartProcess.class.getName(),
                configDirectory.toAbsolutePath().toString(),
                Boolean.toString(expected)));
        if (command != null) {
            argv.add(command);
        }

        Process process = new ProcessBuilder(argv).redirectErrorStream(true).start();
        String output;
        try (var in = process.getInputStream()) {
            output = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertTrue(process.waitFor(PROCESS_TIMEOUT_SECONDS, TimeUnit.SECONDS),
                "the client session did not finish in time; output was:\n" + output);
        assertEquals(0, process.exitValue(), "client session failed; output was:\n" + output);
        assertTrue(output.contains(ClientPreferenceRestartProcess.OK_PREFIX),
                "the client session must have actually run; output was:\n" + output);
        return output;
    }

    private static boolean persistedShowGroupEffects(Path configDirectory) throws IOException {
        Properties properties = new Properties();
        try (var in = Files.newInputStream(
                configDirectory.resolve(ClientPreferencesService.DEFAULT_FILE_NAME))) {
            properties.load(in);
        }
        return Boolean.parseBoolean(properties.getProperty(ClientPreferencesCodec.KEY_SHOW_GROUP_EFFECTS));
    }

    @Test
    void thePreferenceSurvivesAClientRestart() throws IOException, InterruptedException {
        Path configDirectory = scratchDirectory.resolve("client-one-config");
        Path preferencesFile = configDirectory.resolve(ClientPreferencesService.DEFAULT_FILE_NAME);

        // First launch: nothing on disk yet, so the default (enabled) is created, then turned off.
        runClientSession(configDirectory, true, "off");
        assertTrue(Files.exists(preferencesFile), "the preference file is created in the config directory");
        assertFalse(persistedShowGroupEffects(configDirectory));

        // Restart: a brand new JVM must load the disabled preference, not the default.
        runClientSession(configDirectory, false, null);

        // Restart, turn it back on, and restart once more to confirm both directions persist.
        runClientSession(configDirectory, false, "on");
        assertTrue(persistedShowGroupEffects(configDirectory));
        runClientSession(configDirectory, true, null);
    }

    @Test
    void twoSeparateClientInstallationsKeepEntirelySeparatePreferences()
            throws IOException, InterruptedException {
        Path clientOne = scratchDirectory.resolve("client-one-config");
        Path clientTwo = scratchDirectory.resolve("client-two-config");

        runClientSession(clientOne, true, "off");
        runClientSession(clientTwo, true, null);

        assertFalse(persistedShowGroupEffects(clientOne));
        assertTrue(persistedShowGroupEffects(clientTwo),
                "one client turning effects off must never change another client's setting");

        runClientSession(clientOne, false, null);
        runClientSession(clientTwo, true, null);
    }

    @Test
    void aCorruptedPreferenceFileStopsTheClientSessionLoudlyInsteadOfSilentlyResetting()
            throws IOException, InterruptedException {
        Path configDirectory = Files.createDirectories(scratchDirectory.resolve("client-broken-config"));
        Files.writeString(configDirectory.resolve(ClientPreferencesService.DEFAULT_FILE_NAME),
                ClientPreferencesCodec.KEY_VERSION + "=1\n"
                        + ClientPreferencesCodec.KEY_SHOW_GROUP_EFFECTS + "=perhaps\n");

        List<String> argv = List.of(
                ProcessHandle.current().info().command().orElse(
                        Path.of(System.getProperty("java.home"), "bin", "java").toString()),
                "-cp", System.getProperty("java.class.path"),
                ClientPreferenceRestartProcess.class.getName(),
                configDirectory.toAbsolutePath().toString(), "true");
        Process process = new ProcessBuilder(argv).redirectErrorStream(true).start();
        String output;
        try (var in = process.getInputStream()) {
            output = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertTrue(process.waitFor(PROCESS_TIMEOUT_SECONDS, TimeUnit.SECONDS));

        assertTrue(process.exitValue() != 0, "a malformed preference file must not start up silently");
        assertTrue(output.contains("perhaps"), "the exact bad value must be reported; output was:\n" + output);
        assertEquals("perhaps",
                Files.readAllLines(configDirectory.resolve(ClientPreferencesService.DEFAULT_FILE_NAME)).stream()
                        .filter(line -> line.startsWith(ClientPreferencesCodec.KEY_SHOW_GROUP_EFFECTS))
                        .map(line -> line.substring(line.indexOf('=') + 1))
                        .findFirst()
                        .orElseThrow(),
                "and the file must be left exactly as the player wrote it, not rewritten with defaults");
    }
}
