package com.groupexp;

import com.groupexp.config.ConfigDirectoryProvider;
import com.groupexp.config.GroupExpConfig;
import com.groupexp.config.GroupExpConfigService;
import com.groupexp.platform.Services;

import java.util.Objects;

/**
 * Shared bootstrap entry point invoked by both loader-specific mod initializers.
 * <p>
 * This class only contains loader-agnostic startup logic. Common code may import and use the
 * vanilla codebase and libraries bundled with it, but must not reference loader-specific APIs
 * (e.g. Fabric or NeoForge events) directly -- those are reached indirectly via {@link Services} or
 * by having each loader hand this class the pieces it needs, such as the platform's config
 * directory.
 * <p>
 * Configuration is read here, during mod initialization, and deliberately not made fault-tolerant:
 * an invalid {@code groupexp-server.properties} throws out of {@link #init(ConfigDirectoryProvider)}
 * and aborts startup with the exact problem logged, rather than letting a misconfigured server run
 * on silently substituted defaults.
 */
public final class GroupExperienceMod {

    private static GroupExpConfigService configService;

    private GroupExperienceMod() {
    }

    /**
     * Called once by each loader's thin entry point as soon as the mod loader is ready.
     *
     * @param configDirectoryProvider the platform's configuration directory
     * @throws com.groupexp.config.ConfigValidationException if the on-disk configuration is invalid
     * @throws java.io.UncheckedIOException                  if the configuration cannot be read or created
     */
    public static void init(ConfigDirectoryProvider configDirectoryProvider) {
        Objects.requireNonNull(configDirectoryProvider, "configDirectoryProvider");
        Constants.LOG.info(
                "{} is starting on {} ({})",
                Constants.MOD_NAME,
                Services.PLATFORM.getPlatformName(),
                Services.PLATFORM.getEnvironmentName()
        );
        configService = new GroupExpConfigService(configDirectoryProvider);
        configService.get();
    }

    /**
     * Returns the shared configuration service created during initialization.
     *
     * @return the shared configuration service created during {@link #init(ConfigDirectoryProvider)}
     * @throws IllegalStateException if called before initialization
     */
    public static GroupExpConfigService configService() {
        if (configService == null) {
            throw new IllegalStateException("GroupExperienceMod.init(...) has not run yet");
        }
        return configService;
    }

    /**
     * @return the validated, server-authoritative configuration
     * @throws IllegalStateException if called before initialization
     */
    public static GroupExpConfig config() {
        return configService().get();
    }
}
