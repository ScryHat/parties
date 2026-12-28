package com.groupexp;

import com.groupexp.server.GroupExpRuntime;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Dedicated-server safety guard: only client packages and loader client entrypoints may reference a
 * client-only class, so a dedicated server can never load {@code net.minecraft.client} (which does
 * not exist there) while ticking groups, splitting XP, or synchronizing status effects.
 * <p>
 * The check is a deliberately blunt scan of each compiled class file for the raw
 * {@code net/minecraft/client/} and {@code com/groupexp/client/} descriptors that a reference would
 * put in its constant pool. It over-approximates -- a matching string literal would also trip it --
 * which is the right direction for a safety net: it can produce a false alarm, never a false pass.
 * <p>
 * The effect feature made this worth locking down: the HUD, the effect sprite lookup, and the
 * client-only {@code showGroupEffects} preference all live under {@code com.groupexp.client}, while
 * the code that reads and broadcasts effects ({@code ServerPlayerEffects}, {@code GroupExpRuntime},
 * {@code GroupSyncCoordinator}) and the shared DTOs/codecs/state store must stay loadable on a
 * server with no client classes at all.
 */
class DedicatedServerClassIsolationTest {

    private static final String CLIENT_PACKAGE_PREFIX = "com/groupexp/client/";
    private static final String MINECRAFT_CLIENT_PREFIX = "net/minecraft/client/";

    /** Every compiled class of this module, as {@code com/groupexp/...} paths plus their bytes. */
    private static List<CompiledClass> compiledClasses() {
        Path root = classOutputRoot();
        try (Stream<Path> paths = Files.walk(root)) {
            List<CompiledClass> classes = new ArrayList<>();
            for (Path path : paths.filter(p -> p.toString().endsWith(".class")).toList()) {
                String relative = root.relativize(path).toString().replace(java.io.File.separatorChar, '/');
                if (!relative.startsWith("com/groupexp/") && !relative.startsWith("com/scryhat/parties/")) {
                    continue;
                }
                classes.add(new CompiledClass(relative, Files.readAllBytes(path)));
            }
            return classes;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Path classOutputRoot() {
        try {
            return Path.of(GroupExpRuntime.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("Could not locate the compiled classes of this module", e);
        }
    }

    private static boolean references(byte[] classBytes, String descriptorPrefix) {
        byte[] needle = descriptorPrefix.getBytes(java.nio.charset.StandardCharsets.UTF_8);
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

    private record CompiledClass(String path, byte[] bytes) {
    }

    @Test
    void noServerReachableClassEverReferencesAClientOnlyClass() {
        List<CompiledClass> classes = compiledClasses();
        assertTrue(classes.size() > 50,
                "the scan must actually see this module's classes, but found only " + classes.size());

        List<String> offenders = new ArrayList<>();
        for (CompiledClass compiled : classes) {
            // The shared and loader sources compile into the same output directory.
            if (compiled.path().startsWith(CLIENT_PACKAGE_PREFIX)
                    || compiled.path().equals("com/groupexp/GroupExperienceFabricClient.class")
                    || compiled.path().equals("com/groupexp/GroupExperienceNeoForgeClient.class")) {
                continue;
            }
            if (references(compiled.bytes(), MINECRAFT_CLIENT_PREFIX)
                    || references(compiled.bytes(), CLIENT_PACKAGE_PREFIX)) {
                offenders.add(compiled.path());
            }
        }

        assertTrue(offenders.isEmpty(),
                "these classes are reachable on a dedicated server but reference client-only classes: "
                        + offenders);
    }

    @Test
    void theEffectSynchronizationPathSpecificallyStaysServerSafe() {
        List<String> mustStayServerSafe = List.of(
                "com/groupexp/server/ServerPlayerEffects.class",
                "com/groupexp/server/ServerMemberStateLookup.class",
                "com/groupexp/server/GroupExpRuntime.class",
                "com/groupexp/networking/sync/GroupSyncCoordinator.class",
                "com/groupexp/networking/sync/ClientGroupStateStore.class",
                "com/groupexp/networking/MemberEffect.class",
                "com/groupexp/networking/MemberEffects.class",
                "com/groupexp/networking/MemberEffectsUpdate.class",
                "com/groupexp/networking/codec/MemberEffectIo.class",
                "com/groupexp/networking/codec/MemberEffectsUpdateCodec.class");

        List<CompiledClass> classes = compiledClasses();
        for (String path : mustStayServerSafe) {
            CompiledClass compiled = classes.stream()
                    .filter(candidate -> candidate.path().equals(path))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("expected " + path + " to have been compiled"));
            assertFalse(references(compiled.bytes(), MINECRAFT_CLIENT_PREFIX), path + " must not need a client");
            assertFalse(references(compiled.bytes(), CLIENT_PACKAGE_PREFIX), path + " must not need a client");
        }
    }

    @Test
    void theScanWouldActuallyNoticeAClientReference() {
        // Guards the detector itself: the HUD renderer obviously does reference client classes, so
        // a scan that reports nothing there would be silently vacuous.
        CompiledClass hud = compiledClasses().stream()
                .filter(compiled -> compiled.path().equals("com/groupexp/client/hud/GroupHudRenderer.class"))
                .findFirst()
                .orElseThrow();
        assertTrue(references(hud.bytes(), MINECRAFT_CLIENT_PREFIX));
    }
}
