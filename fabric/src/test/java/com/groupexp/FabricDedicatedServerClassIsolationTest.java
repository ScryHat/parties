package com.groupexp;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Dedicated-server safety guard for the Fabric build. Fabric splits entry points in
 * {@code fabric.mod.json}: {@code GroupExperienceFabric} is the {@code main} entry point a
 * dedicated server loads, and {@code GroupExperienceFabricClient} (which installs the group HUD,
 * the client-only {@code showGroupEffects} preference, and the {@code /groupExpClient} tree) is a
 * {@code client} entry point that a dedicated server never loads. That separation only holds if the
 * server-side entry point -- and everything reachable from it -- genuinely never touches a client
 * class, which is what this asserts against the compiled output.
 */
class FabricDedicatedServerClassIsolationTest {

    private static final String MOD_CLIENT_PREFIX = "com/groupexp/client/";
    private static final String MINECRAFT_CLIENT_PREFIX = "net/minecraft/client/";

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

    private static Path classOutputRoot() {
        try {
            return Path.of(GroupExperienceFabric.class.getProtectionDomain().getCodeSource()
                    .getLocation().toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("Could not locate this module's compiled classes", e);
        }
    }

    private static byte[] bytesOf(String relativePath) {
        try {
            return Files.readAllBytes(classOutputRoot().resolve(relativePath));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void theServerEntryPointNeverReachesTheClientEntryPointOrAnyClientClass() {
        byte[] serverEntryPoint = bytesOf("com/groupexp/GroupExperienceFabric.class");

        assertFalse(containsUtf8(serverEntryPoint, "com/groupexp/GroupExperienceFabricClient"),
                "Fabric's main entry point must not reference the client entry point; the two are "
                        + "separated by fabric.mod.json entrypoints instead");
        assertFalse(containsUtf8(serverEntryPoint, MINECRAFT_CLIENT_PREFIX));
        assertFalse(containsUtf8(serverEntryPoint, MOD_CLIENT_PREFIX));
    }

    @Test
    void theClientCommandRegistrationOnlyEverLoadsOnTheClient() {
        byte[] clientEntryPoint = bytesOf("com/groupexp/GroupExperienceFabricClient.class");
        assertTrue(containsUtf8(clientEntryPoint, "com/groupexp/client/command/FabricGroupExpClientCommands"),
                "the /groupExpClient tree must be registered from the client entry point only");

        byte[] registration = bytesOf("com/groupexp/client/command/FabricGroupExpClientCommands.class");
        assertTrue(containsUtf8(registration,
                        "net/fabricmc/fabric/api/client/command/v2/ClientCommandRegistrationCallback"),
                "registration must go through Fabric's client-only command callback, so the command is "
                        + "consumed locally instead of being sent to a server");
        assertFalse(containsUtf8(registration, "com/groupexp/server/"),
                "the client command must never touch server-side state");
        assertFalse(containsUtf8(registration, "net/minecraft/server/permissions/"),
                "the client command must never consult a permission set");
    }

    @Test
    void noServerReachableClassInThisLoaderModuleReferencesAClientClass() {
        Path root = classOutputRoot();
        List<String> offenders;
        try (Stream<Path> paths = Files.walk(root)) {
            offenders = paths.filter(path -> path.toString().endsWith(".class"))
                    .map(path -> root.relativize(path).toString().replace(java.io.File.separatorChar, '/'))
                    .filter(relative -> relative.startsWith("com/groupexp/"))
                    .filter(relative -> !relative.startsWith(MOD_CLIENT_PREFIX))
                    .filter(relative -> !relative.startsWith("com/groupexp/GroupExperienceFabricClient"))
                    .filter(relative -> {
                        byte[] bytes = bytesOf(relative);
                        return containsUtf8(bytes, MINECRAFT_CLIENT_PREFIX)
                                || containsUtf8(bytes, MOD_CLIENT_PREFIX);
                    })
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }

        assertEquals(List.of(), offenders,
                "these Fabric-side classes load on a dedicated server but reference client-only classes");
    }
}
