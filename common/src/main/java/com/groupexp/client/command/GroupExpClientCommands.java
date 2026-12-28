package com.groupexp.client.command;

import com.groupexp.client.GroupExpClient;
import net.minecraft.network.chat.Component;

import java.io.UncheckedIOException;
import java.util.Objects;

/**
 * The shared, loader-neutral core of {@code /groupExpClient effects <on|off>}: toggles whether
 * group-driven visual effects are rendered on this client, persisting the change immediately via
 * {@link GroupExpClient#setShowGroupEffects(boolean)}.
 * <p>
 * Unlike the operator-only {@code /groupExp} tree in {@code com.groupexp.command.GroupCommands},
 * this command requires no permission, never touches {@code GroupExpServers} or any
 * {@code GroupRepository}, and never dispatches a network packet: it only ever changes this
 * client's own, local, cosmetic preference. Because of that, this class is deliberately kept out
 * of {@code com.groupexp.command} and lives beside {@link GroupExpClient} instead.
 * <p>
 * Fabric's client commands run over {@code FabricClientCommandSource} while NeoForge's client
 * commands still run over vanilla {@code CommandSourceStack} -- two incompatible Brigadier source
 * types -- so this class is kept source-type-agnostic: each loader adapter registers its own
 * Brigadier literal(s) and supplies a tiny {@link Feedback} implementation over its own source
 * type, and this class does the rest, so the actual behavior (what changes, what is reported, and
 * how failures are surfaced) is identical on both loaders.
 * <p>
 * Every method here must run on the client, exactly like {@link GroupExpClient} itself; a
 * dedicated server never loads this class because neither loader ever registers these commands
 * there (Fabric's {@code ClientCommandRegistrationCallback} only ever fires on the physical
 * client, and NeoForge's client command registration is itself gated on the client distribution).
 */
public final class GroupExpClientCommands {

    /**
     * The exact literal path {@code /groupExpClient effects <on|off>}, shared by both loader
     * adapters so the two registration trees can never drift apart on casing or spelling.
     */
    public static final String COMMAND_NAME = "groupExpClient";

    /** See {@link #COMMAND_NAME}. */
    public static final String EFFECTS_SUBCOMMAND = "effects";

    /** See {@link #COMMAND_NAME}. */
    public static final String ON_ARGUMENT = "on";

    /** See {@link #COMMAND_NAME}. */
    public static final String OFF_ARGUMENT = "off";

    /** The minimal client-command feedback each loader adapter supplies over its own source type. */
    public interface Feedback {

        /** Reports a successful outcome to whoever ran the command. */
        void success(Component message);

        /** Reports a failed outcome to whoever ran the command. */
        void failure(Component message);
    }

    private GroupExpClientCommands() {
    }

    /**
     * Runs {@code /groupExpClient effects on}: enables group-driven visual effects and persists
     * that choice immediately.
     *
     * @return 1 on success (Brigadier convention), or 0 if persistence failed
     */
    public static int effectsOn(Feedback feedback) {
        return setShowGroupEffects(feedback, true, "commands.groupexp.groupexpclient.effects.enabled");
    }

    /**
     * Runs {@code /groupExpClient effects off}: disables group-driven visual effects and persists
     * that choice immediately.
     *
     * @return 1 on success (Brigadier convention), or 0 if persistence failed
     */
    public static int effectsOff(Feedback feedback) {
        return setShowGroupEffects(feedback, false, "commands.groupexp.groupexpclient.effects.disabled");
    }

    private static int setShowGroupEffects(Feedback feedback, boolean showGroupEffects, String successKey) {
        Objects.requireNonNull(feedback, "feedback");
        try {
            GroupExpClient.setShowGroupEffects(showGroupEffects);
        } catch (UncheckedIOException | IllegalStateException e) {
            // Persistence genuinely failed (disk I/O) or preferences were never initialized; either
            // way the in-memory preference this command is about to report may not match what is
            // (or is not) on disk, so this must never be reported as success.
            feedback.failure(Component.translatable(
                    "commands.groupexp.groupexpclient.effects.error", String.valueOf(e.getMessage())));
            return 0;
        }
        feedback.success(Component.translatable(successKey));
        return 1;
    }
}
