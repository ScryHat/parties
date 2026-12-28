package com.groupexp.client.command;

import com.groupexp.client.GroupExpClient;
import com.groupexp.client.config.ClientConfigDirectoryProvider;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the shared, loader-neutral core of {@code /groupExpClient effects <on|off>}: the exact
 * literal path both loaders register against, enabling/disabling group effects and persisting the
 * change immediately, idempotent repeat invocations, and clear failure feedback -- never a false
 * "success" -- when persistence itself fails.
 * <p>
 * {@link GroupExpClient} is a static singleton, so every test re-{@link GroupExpClient#init}s it
 * against a fresh scratch directory instead of relying on state left over from another test.
 */
class GroupExpClientCommandsTest {

    private Path scratchDirectory;

    @BeforeEach
    void setUp() throws IOException {
        scratchDirectory = Files.createDirectories(
                Path.of("build", "test-scratch", "client-command", UUID.randomUUID().toString()));
        GroupExpClient.init(() -> scratchDirectory);
    }

    @AfterEach
    void tearDown() throws IOException {
        // Best-effort: some failure tests intentionally leave the scratch directory in an unusual
        // state (e.g. a file where a directory was expected), which deleteRecursively tolerates.
        deleteRecursively(scratchDirectory);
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

    /** Records every message reported through {@link GroupExpClientCommands.Feedback}. */
    private static final class RecordingFeedback implements GroupExpClientCommands.Feedback {
        final List<Component> successes = new ArrayList<>();
        final List<Component> failures = new ArrayList<>();

        @Override
        public void success(Component message) {
            successes.add(message);
        }

        @Override
        public void failure(Component message) {
            failures.add(message);
        }
    }

    @Test
    void exactCommandLiteralsAreUnchanged() {
        assertEquals("groupExpClient", GroupExpClientCommands.COMMAND_NAME);
        assertEquals("effects", GroupExpClientCommands.EFFECTS_SUBCOMMAND);
        assertEquals("on", GroupExpClientCommands.ON_ARGUMENT);
        assertEquals("off", GroupExpClientCommands.OFF_ARGUMENT);
    }

    @Test
    void effectsOnEnablesAndPersistsImmediately() {
        GroupExpClient.setShowGroupEffects(false);
        RecordingFeedback feedback = new RecordingFeedback();

        int result = GroupExpClientCommands.effectsOn(feedback);

        assertEquals(1, result);
        assertTrue(GroupExpClient.showGroupEffects());
        assertTrue(GroupExpClient.preferencesService().reload().showGroupEffects(),
                "the change must already be on disk, not just cached in memory");
        assertEquals(1, feedback.successes.size());
        assertTrue(feedback.failures.isEmpty());
        assertEquals(
                Component.translatable("commands.groupexp.groupexpclient.effects.enabled"),
                feedback.successes.get(0));
    }

    @Test
    void effectsOffDisablesAndPersistsImmediately() {
        RecordingFeedback feedback = new RecordingFeedback();

        int result = GroupExpClientCommands.effectsOff(feedback);

        assertEquals(1, result);
        assertFalse(GroupExpClient.showGroupEffects());
        assertFalse(GroupExpClient.preferencesService().reload().showGroupEffects());
        assertEquals(1, feedback.successes.size());
        assertTrue(feedback.failures.isEmpty());
        assertEquals(
                Component.translatable("commands.groupexp.groupexpclient.effects.disabled"),
                feedback.successes.get(0));
    }

    @Test
    void repeatingTheSameCommandStaysSuccessfulAndIdempotent() {
        RecordingFeedback feedback = new RecordingFeedback();

        assertEquals(1, GroupExpClientCommands.effectsOn(feedback));
        assertEquals(1, GroupExpClientCommands.effectsOn(feedback));

        assertTrue(GroupExpClient.showGroupEffects());
        assertEquals(2, feedback.successes.size());
        assertTrue(feedback.failures.isEmpty());
        // Every repeat reports the same "enabled" outcome rather than, say, drifting to a toggle.
        assertEquals(feedback.successes.get(0), feedback.successes.get(1));
    }

    @Test
    void togglingBackAndForthReportsTheMatchingOutcomeEachTime() {
        RecordingFeedback feedback = new RecordingFeedback();

        GroupExpClientCommands.effectsOff(feedback);
        GroupExpClientCommands.effectsOn(feedback);
        GroupExpClientCommands.effectsOff(feedback);

        assertEquals(3, feedback.successes.size());
        assertEquals(
                Component.translatable("commands.groupexp.groupexpclient.effects.disabled"),
                feedback.successes.get(0));
        assertEquals(
                Component.translatable("commands.groupexp.groupexpclient.effects.enabled"),
                feedback.successes.get(1));
        assertEquals(
                Component.translatable("commands.groupexp.groupexpclient.effects.disabled"),
                feedback.successes.get(2));
        assertFalse(GroupExpClient.showGroupEffects());
    }

    /**
     * A directory provider that answers with a writable directory the first time (so
     * {@link GroupExpClient#init} succeeds and creates a default preferences file there), then
     * answers with the path to a plain file thereafter -- deterministically breaking any later
     * write without depending on OS file permissions, which can behave inconsistently (e.g. under
     * a root user) across test environments.
     */
    private static final class OnceThenBrokenDirectoryProvider implements ClientConfigDirectoryProvider {
        private final Path goodDirectory;
        private final Path brokenDirectory;
        private boolean firstCall = true;

        OnceThenBrokenDirectoryProvider(Path goodDirectory, Path brokenDirectory) {
            this.goodDirectory = goodDirectory;
            this.brokenDirectory = brokenDirectory;
        }

        @Override
        public Path getClientConfigDirectory() {
            if (firstCall) {
                firstCall = false;
                return goodDirectory;
            }
            return brokenDirectory;
        }
    }

    @Test
    void aPersistenceFailureIsReportedAsFailureAndNeverAsSuccess() throws IOException {
        Path goodDirectory = scratchDirectory.resolve("good");
        Files.createDirectories(goodDirectory);
        Path brokenDirectory = scratchDirectory.resolve("blocked-file");
        Files.createFile(brokenDirectory);

        GroupExpClient.init(new OnceThenBrokenDirectoryProvider(goodDirectory, brokenDirectory));
        assertTrue(GroupExpClient.showGroupEffects(), "defaults were created against the good directory");

        RecordingFeedback feedback = new RecordingFeedback();
        int result = GroupExpClientCommands.effectsOff(feedback);

        assertEquals(0, result, "a persistence failure must never report Brigadier success");
        assertTrue(feedback.successes.isEmpty());
        assertEquals(1, feedback.failures.size());
        // The underlying preference must not have silently changed in memory either.
        assertTrue(GroupExpClient.showGroupEffects());
    }
}
