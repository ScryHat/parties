package com.groupexp.client.config;

/**
 * Client-only, per-installation preferences for the Group Experience mod.
 * <p>
 * This is entirely separate from {@code com.groupexp.config.GroupExpConfig}: it holds cosmetic,
 * per-player display choices rather than server-authoritative gameplay settings, is only ever read
 * or written on the physical client, and is persisted next to (never inside) the server config.
 * <p>
 * Instances are immutable and can only be constructed via {@link #of(int, boolean)} or
 * {@link #defaults()}, both of which validate the schema version, so any {@link ClientPreferences}
 * reachable by the rest of the client is already known-good.
 *
 * @param version           schema version of the persisted preferences, used to support future
 *                          migrations without breaking existing preference files
 * @param showGroupEffects  whether particle/visual effects driven by group membership should be
 *                          rendered on this client; defaults to {@code true}
 */
public record ClientPreferences(int version, boolean showGroupEffects) {

    /** Current schema version written by this build; bump when the on-disk layout changes incompatibly. */
    public static final int CURRENT_VERSION = 1;

    /** Named default: group effects are shown unless the player opts out. */
    public static final boolean DEFAULT_SHOW_GROUP_EFFECTS = true;

    /**
     * Canonical constructor; validates the schema version so no invalid {@link ClientPreferences}
     * can ever exist.
     *
     * @throws ClientPreferencesException if the version is not positive
     */
    public ClientPreferences {
        if (version < 1) {
            throw new ClientPreferencesException(
                    "Client preferences version must be a positive integer, but was " + version);
        }
    }

    /**
     * Builds a validated set of preferences.
     *
     * @throws ClientPreferencesException if the version is not positive
     */
    public static ClientPreferences of(int version, boolean showGroupEffects) {
        return new ClientPreferences(version, showGroupEffects);
    }

    /** The named default preferences: group effects enabled, at the current schema version. */
    public static ClientPreferences defaults() {
        return new ClientPreferences(CURRENT_VERSION, DEFAULT_SHOW_GROUP_EFFECTS);
    }

    /** Returns a copy of this preference set with {@code showGroupEffects} replaced. */
    public ClientPreferences withShowGroupEffects(boolean showGroupEffects) {
        return new ClientPreferences(CURRENT_VERSION, showGroupEffects);
    }
}
