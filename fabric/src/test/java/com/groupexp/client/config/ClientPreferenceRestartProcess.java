package com.groupexp.client.config;

import com.groupexp.client.GroupExpClient;
import com.groupexp.client.command.GroupExpClientCommands;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;

/**
 * One simulated client session, run in its own JVM by {@link ClientPreferenceRestartSmokeTest} so
 * "the preference survives a client restart" is proven across a real process boundary rather than
 * from a cache inside a single test JVM.
 * <p>
 * Every session goes through exactly the production path: {@link GroupExpClient#init} against the
 * given config directory (what {@code GroupExperienceFabricClient} does with
 * {@code FabricLoader.getConfigDir()}), then, optionally, the very same
 * {@link GroupExpClientCommands} entry point {@code /groupExpClient effects <on|off>} invokes.
 * <p>
 * Usage: {@code <configDir> <expectedShowGroupEffects:true|false> [on|off]}. Exits non-zero, with a
 * reason on stderr, if the loaded preference is not the expected one or the command reports failure.
 */
public final class ClientPreferenceRestartProcess {

    /** Printed on success so the parent can tell a real run from a silent no-op. */
    public static final String OK_PREFIX = "SESSION-OK ";

    private ClientPreferenceRestartProcess() {
    }

    public static void main(String[] args) {
        if (args.length < 2) {
            System.err.println("usage: <configDir> <expectedShowGroupEffects> [on|off]");
            System.exit(2);
            return;
        }

        Path configDirectory = Path.of(args[0]);
        boolean expected = Boolean.parseBoolean(args[1]);

        GroupExpClient.init(() -> configDirectory);

        boolean loaded = GroupExpClient.showGroupEffects();
        if (loaded != expected) {
            System.err.println("expected showGroupEffects=" + expected + " on startup but loaded " + loaded);
            System.exit(1);
            return;
        }

        if (args.length >= 3) {
            Failures failures = new Failures();
            int result = args[2].equals("on")
                    ? GroupExpClientCommands.effectsOn(failures)
                    : GroupExpClientCommands.effectsOff(failures);
            if (result != 1 || failures.failed) {
                System.err.println("the command did not succeed: " + failures.message);
                System.exit(1);
                return;
            }
        }

        System.out.println(OK_PREFIX + "startup=" + loaded + " final=" + GroupExpClient.showGroupEffects()
                + " file=" + GroupExpClient.preferencesService().resolveConfigFile());
    }

    private static final class Failures implements GroupExpClientCommands.Feedback {

        boolean failed;
        String message = "";

        @Override
        public void success(Component message) {
            this.message = message.toString();
        }

        @Override
        public void failure(Component message) {
            failed = true;
            this.message = message.toString();
        }
    }
}
