package com.groupexp.client.command;

import com.groupexp.client.GroupExpClient;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.CommandNode;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end coverage of Fabric's registration of {@code /groupExpClient effects <on|off>}: the
 * tree really is registered through Fabric's own {@link ClientCommandRegistrationCallback} -- the
 * client-only dispatcher, which is what makes the command run locally instead of being sent to a
 * server -- it requires no permission, and executing it flips and immediately persists this
 * client's {@code showGroupEffects} preference.
 * <p>
 * These are deliberately loader tests rather than common ones: Fabric client commands run over
 * {@link FabricClientCommandSource}, an entirely different Brigadier source type from the
 * {@code CommandSourceStack} the operator-only {@code /groupExp} tree uses, and that difference is
 * exactly what keeps this command off any server dispatcher.
 */
class FabricGroupExpClientCommandsTest {

    private Path scratchDirectory;

    /**
     * {@link ClientCommandRegistrationCallback#EVENT} is a process-wide event, so the callback is
     * registered exactly once and every test then invokes it against its own fresh dispatcher.
     */
    @BeforeAll
    static void registerOnce() {
        FabricGroupExpClientCommands.initialize();
    }

    @BeforeEach
    void setUp() throws IOException {
        scratchDirectory = Files.createDirectories(
                Path.of("build", "test-scratch", "fabric-client-command", UUID.randomUUID().toString()));
        GroupExpClient.init(() -> scratchDirectory);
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
     * A {@link FabricClientCommandSource} that only supports what this command legitimately needs:
     * reporting feedback. Any other call -- the client, the player, the level, suggestions, the
     * permission set -- throws, which is itself the assertion that this command never reaches for
     * client or server state to decide what to do. Implemented as a proxy so it keeps compiling as
     * vanilla adds methods to {@code SharedSuggestionProvider}.
     */
    private static final class RecordingClientSource implements InvocationHandler {

        final List<Component> feedback = new ArrayList<>();
        final List<Component> errors = new ArrayList<>();

        FabricClientCommandSource asSource() {
            return (FabricClientCommandSource) Proxy.newProxyInstance(
                    FabricClientCommandSource.class.getClassLoader(),
                    new Class<?>[] {FabricClientCommandSource.class}, this);
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            return switch (method.getName()) {
                case "sendFeedback" -> {
                    feedback.add((Component) args[0]);
                    yield null;
                }
                case "sendError" -> {
                    errors.add((Component) args[0]);
                    yield null;
                }
                case "equals" -> proxy == args[0];
                case "hashCode" -> System.identityHashCode(proxy);
                case "toString" -> "RecordingClientSource";
                default -> throw new UnsupportedOperationException(
                        "/groupExpClient must not need FabricClientCommandSource." + method.getName() + "()");
            };
        }
    }

    private static CommandDispatcher<FabricClientCommandSource> freshlyRegisteredDispatcher() {
        CommandDispatcher<FabricClientCommandSource> dispatcher = new CommandDispatcher<>();
        ClientCommandRegistrationCallback.EVENT.invoker().register(dispatcher, null);
        return dispatcher;
    }

    private static CommandNode<FabricClientCommandSource> effectsNode(
            CommandDispatcher<FabricClientCommandSource> dispatcher) {
        CommandNode<FabricClientCommandSource> root =
                dispatcher.getRoot().getChild(GroupExpClientCommands.COMMAND_NAME);
        assertNotNull(root, "/groupExpClient must be registered on Fabric's client dispatcher");
        CommandNode<FabricClientCommandSource> effects =
                root.getChild(GroupExpClientCommands.EFFECTS_SUBCOMMAND);
        assertNotNull(effects, "the effects subcommand must be registered");
        return effects;
    }

    @Test
    void registersExactlyTheSharedLiteralPathOnFabricsClientOnlyDispatcher() {
        CommandNode<FabricClientCommandSource> effects = effectsNode(freshlyRegisteredDispatcher());

        assertEquals(Set.of(GroupExpClientCommands.ON_ARGUMENT, GroupExpClientCommands.OFF_ARGUMENT),
                effects.getChildren().stream().map(CommandNode::getName).collect(Collectors.toSet()),
                "exactly on|off, nothing else");
        assertNotNull(effects.getChild(GroupExpClientCommands.ON_ARGUMENT).getCommand());
        assertNotNull(effects.getChild(GroupExpClientCommands.OFF_ARGUMENT).getCommand());
    }

    @Test
    void needsNoPermissionAnywhereInTheTree() {
        CommandDispatcher<FabricClientCommandSource> dispatcher = freshlyRegisteredDispatcher();
        FabricClientCommandSource source = new RecordingClientSource().asSource();

        CommandNode<FabricClientCommandSource> root =
                dispatcher.getRoot().getChild(GroupExpClientCommands.COMMAND_NAME);
        CommandNode<FabricClientCommandSource> effects = effectsNode(dispatcher);

        assertTrue(root.canUse(source), "an ordinary, non-operator client must be able to use it");
        assertTrue(effects.canUse(source));
        assertTrue(effects.getChild(GroupExpClientCommands.ON_ARGUMENT).canUse(source));
        assertTrue(effects.getChild(GroupExpClientCommands.OFF_ARGUMENT).canUse(source));
    }

    @Test
    void executingOffThenOnFlipsAndPersistsThePreferenceImmediately() throws CommandSyntaxException {
        CommandDispatcher<FabricClientCommandSource> dispatcher = freshlyRegisteredDispatcher();
        RecordingClientSource recorder = new RecordingClientSource();
        FabricClientCommandSource source = recorder.asSource();
        Path preferencesFile = GroupExpClient.preferencesService().resolveConfigFile();

        assertTrue(GroupExpClient.showGroupEffects(), "enabled by default");

        assertEquals(1, dispatcher.execute("groupExpClient effects off", source));
        assertFalse(GroupExpClient.showGroupEffects());
        assertTrue(Files.exists(preferencesFile), "the change is written to disk immediately");
        assertFalse(GroupExpClient.preferencesService().reload().showGroupEffects(),
                "re-reading from disk sees the disabled preference, so it survives a restart");

        assertEquals(1, dispatcher.execute("groupExpClient effects on", source));
        assertTrue(GroupExpClient.showGroupEffects());
        assertTrue(GroupExpClient.preferencesService().reload().showGroupEffects());

        assertEquals(2, recorder.feedback.size(), "each run reports exactly one success");
        assertTrue(recorder.errors.isEmpty(), "nothing failed");
    }

    @Test
    void theRegisteredCommandReportsExactlyWhatTheSharedCoreReports() throws CommandSyntaxException {
        RecordingClientSource viaDispatcher = new RecordingClientSource();
        freshlyRegisteredDispatcher().execute("groupExpClient effects off", viaDispatcher.asSource());

        RecordingClientSource viaSharedCore = new RecordingClientSource();
        GroupExpClientCommands.effectsOff(new GroupExpClientCommands.Feedback() {
            @Override
            public void success(Component message) {
                viaSharedCore.feedback.add(message);
            }

            @Override
            public void failure(Component message) {
                viaSharedCore.errors.add(message);
            }
        });

        assertEquals(viaSharedCore.feedback, viaDispatcher.feedback,
                "the registered command must report exactly what the shared core reports");
        assertEquals(viaSharedCore.errors, viaDispatcher.errors);
    }

    @Test
    void anUnknownOrIncompleteSubcommandFailsLocallyAndChangesNothing() {
        CommandDispatcher<FabricClientCommandSource> dispatcher = freshlyRegisteredDispatcher();
        RecordingClientSource recorder = new RecordingClientSource();
        FabricClientCommandSource source = recorder.asSource();

        assertThrows(CommandSyntaxException.class,
                () -> dispatcher.execute("groupExpClient effects maybe", source));
        assertThrows(CommandSyntaxException.class,
                () -> dispatcher.execute("groupExpClient effects", source));

        assertTrue(GroupExpClient.showGroupEffects(), "nothing was changed");
        assertTrue(recorder.feedback.isEmpty(), "and nothing was reported as done");
    }
}
