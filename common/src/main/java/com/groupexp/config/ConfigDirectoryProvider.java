package com.groupexp.config;

import java.nio.file.Path;

/**
 * Supplies the directory in which the mod's server-side configuration file should live.
 * <p>
 * This is deliberately a thin, loader-agnostic seam: each loader module (Fabric, NeoForge, ...) implements
 * this interface using its own platform APIs (e.g. {@code FabricLoader.getInstance().getConfigDir()} or
 * NeoForge's equivalent) and hands the implementation to {@link GroupExpConfigService}. Common code never
 * touches loader-specific filesystem APIs directly.
 */
@FunctionalInterface
public interface ConfigDirectoryProvider {

    /**
     * Gets the directory in which mod configuration files should be read from and written to. The directory
     * is not required to exist yet; callers are responsible for creating it if needed.
     *
     * @return the platform's configuration directory
     */
    Path getConfigDirectory();
}
