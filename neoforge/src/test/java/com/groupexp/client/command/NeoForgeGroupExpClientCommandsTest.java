package com.groupexp.client.command;

import com.groupexp.GroupExperienceNeoForge;
import com.groupexp.GroupExperienceNeoForgeClient;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * API-signature and wiring guards for NeoForge's half of {@code /groupExpClient effects <on|off>}.
 * <p>
 * NeoForge's patched vanilla classes cannot be bootstrapped outside a running FML environment, so
 * unlike the Fabric side this cannot execute the registered tree. What it can -- and does -- pin
 * down is everything that would silently break the command without any compile error:
 * <ul>
 *     <li>{@link RegisterClientCommandsEvent} is still a plain game-bus {@link Event}, not a mod-bus
 *     event, so {@code GroupExperienceNeoForgeClient} registering it on {@code NeoForge.EVENT_BUS}
 *     is correct; a mod-bus event registered there would simply never fire.</li>
 *     <li>The exact vanilla/NeoForge methods the registration and the feedback adapter call still
 *     exist with the signatures this mod compiles against.</li>
 *     <li>The compiled registration really does build the shared literal path and really does not
 *     attach any permission requirement, so the command stays usable without operator rights.</li>
 *     <li>The dedicated-server entry point still gates the client entry point behind
 *     {@code FMLEnvironment}, and no server-reachable class in this module references a client
 *     class.</li>
 * </ul>
 */
class NeoForgeGroupExpClientCommandsTest {

    private static byte[] compiledBytesOf(Class<?> type) {
        String path = type.getName().replace('.', '/') + ".class";
        try (var in = type.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new AssertionError("Could not read the compiled form of " + type.getName());
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static boolean containsUtf8(byte[] classBytes, String text) {
        byte[] needle = text.getBytes(StandardCharsets.UTF_8);
        outer:
        for (int i = 0; i + needle.length <= classBytes.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (classBytes[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    @Test
    void theClientCommandEventIsStillAGameBusEventSoTheListenerActuallyFires() throws ClassNotFoundException {
        assertTrue(Event.class.isAssignableFrom(RegisterClientCommandsEvent.class));

        Class<?> modBusEvent = Class.forName("net.neoforged.fml.event.IModBusEvent");
        assertFalse(modBusEvent.isAssignableFrom(RegisterClientCommandsEvent.class),
                "RegisterClientCommandsEvent must stay a game-bus event; GroupExperienceNeoForgeClient "
                        + "registers it on NeoForge.EVENT_BUS, and a mod-bus event there would never fire");
    }

    @Test
    void theEventStillHandsOutAVanillaSourcedDispatcher() throws NoSuchMethodException {
        Method getDispatcher = RegisterClientCommandsEvent.class.getMethod("getDispatcher");
        assertSame(CommandDispatcher.class, getDispatcher.getReturnType());

        // The (dispatcher, buildContext) constructor is what lets a client command tree be attached
        // at all; losing it would break registration entirely.
        assertDoesNotThrow(() -> RegisterClientCommandsEvent.class
                .getConstructor(CommandDispatcher.class, net.minecraft.commands.CommandBuildContext.class));
    }

    @Test
    void theVanillaCommandAndFeedbackApisTheRegistrationUsesStillExist() throws NoSuchMethodException {
        Method literal = Commands.class.getMethod("literal", String.class);
        assertTrue(Modifier.isStatic(literal.getModifiers()));
        assertSame(LiteralArgumentBuilder.class, literal.getReturnType());

        assertDoesNotThrow(() -> CommandSourceStack.class.getMethod("sendSuccess", Supplier.class, boolean.class));
        assertDoesNotThrow(() -> CommandSourceStack.class.getMethod("sendFailure", Component.class));
    }

    @Test
    void theRegistrationEntryPointKeepsItsEventHandlerShape() throws NoSuchMethodException {
        Method handler = NeoForgeGroupExpClientCommands.class
                .getMethod("onRegisterClientCommands", RegisterClientCommandsEvent.class);
        assertTrue(Modifier.isStatic(handler.getModifiers()));
        assertSame(void.class, handler.getReturnType());

        assertDoesNotThrow(() -> GroupExperienceNeoForgeClient.class.getMethod("register", IEventBus.class));
    }

    @Test
    void theCompiledTreeIsTheSharedLiteralPathWithNoPermissionGate() {
        byte[] compiled = compiledBytesOf(NeoForgeGroupExpClientCommands.class);

        for (String literal : List.of(GroupExpClientCommands.COMMAND_NAME,
                GroupExpClientCommands.EFFECTS_SUBCOMMAND, GroupExpClientCommands.ON_ARGUMENT,
                GroupExpClientCommands.OFF_ARGUMENT)) {
            assertTrue(containsUtf8(compiled, literal),
                    "the NeoForge tree must be built from the shared literal '" + literal + "'");
        }

        assertFalse(containsUtf8(compiled, "requires"),
                "the client command must never attach a permission requirement");
        assertFalse(containsUtf8(compiled, "net/minecraft/server/permissions/"),
                "the client command must never consult a permission set");
        assertFalse(containsUtf8(compiled, "com/groupexp/server/"),
                "the client command must never touch server-side state");
    }

    @Test
    void theDedicatedServerEntryPointStillGatesTheClientEntryPoint() {
        byte[] serverEntryPoint = compiledBytesOf(GroupExperienceNeoForge.class);

        assertTrue(containsUtf8(serverEntryPoint, "net/neoforged/fml/loading/FMLEnvironment"),
                "client wiring must stay behind an FMLEnvironment dist check");
        assertTrue(containsUtf8(serverEntryPoint, "com/groupexp/GroupExperienceNeoForgeClient"),
                "the gated branch is the only place the client entry point may be referenced");
        assertFalse(containsUtf8(serverEntryPoint, "net/minecraft/client/"),
                "the dedicated-server entry point must never reference a client class directly");
        assertFalse(containsUtf8(serverEntryPoint, "com/groupexp/client/"),
                "the dedicated-server entry point must never reference this mod's client classes directly");
    }

    @Test
    void noServerReachableClassInThisLoaderModuleReferencesAClientClass() {
        Path root = classOutputRoot();
        List<String> offenders;
        try (var paths = Files.walk(root)) {
            offenders = paths.filter(path -> path.toString().endsWith(".class"))
                    .map(path -> root.relativize(path).toString().replace(java.io.File.separatorChar, '/'))
                    .filter(relative -> relative.startsWith("com/groupexp/"))
                    .filter(relative -> !relative.startsWith("com/groupexp/client/"))
                    .filter(relative -> !relative.startsWith("com/groupexp/GroupExperienceNeoForgeClient"))
                    .filter(relative -> !relative.equals("com/groupexp/GroupExperienceNeoForge.class"))
                    .filter(relative -> {
                        try {
                            byte[] bytes = Files.readAllBytes(root.resolve(relative));
                            return containsUtf8(bytes, "net/minecraft/client/")
                                    || containsUtf8(bytes, "com/groupexp/client/");
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        }
                    })
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }

        assertEquals(List.of(), offenders,
                "these NeoForge-side classes load on a dedicated server but reference client-only classes");
    }

    private static Path classOutputRoot() {
        try {
            return Path.of(GroupExperienceNeoForge.class.getProtectionDomain().getCodeSource()
                    .getLocation().toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("Could not locate this module's compiled classes", e);
        }
    }
}
