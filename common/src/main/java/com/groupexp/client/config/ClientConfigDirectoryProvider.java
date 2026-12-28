package com.groupexp.client.config;

import java.nio.file.Path;

/**
 * Supplies the directory in which the mod's client-only preference file should live.
 * <p>
 * This mirrors {@code com.groupexp.config.ConfigDirectoryProvider} but is deliberately a distinct
 * type: client preferences (e.g. {@code showGroupEffects}) are per-client-installation and must
 * never be confused with, or accidentally wired to, the server-authoritative gameplay configuration.
 * Each loader module (Fabric, NeoForge, ...) implements this using its own platform APIs and hands
 * the implementation to {@link ClientPreferencesService} from its <em>client-only</em> entry point,
 * so common code never touches loader-specific filesystem APIs directly, and dedicated servers never
 * construct an instance of this interface at all.
 */
@FunctionalInterface
public interface ClientConfigDirectoryProvider {

    /**
     * Gets the directory in which client preference files should be read from and written to. The
     * directory is not required to exist yet; callers are responsible for creating it if needed.
     *
     * @return the platform's client configuration directory
     */
    Path getClientConfigDirectory();
}
