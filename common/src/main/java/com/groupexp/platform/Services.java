package com.groupexp.platform;

import com.groupexp.Constants;
import com.groupexp.platform.services.IPlatformHelper;

import java.util.ServiceLoader;

/**
 * Loads the loader-specific implementation of platform services via Java's {@link ServiceLoader}.
 * This is the seam that lets the common module stay loader-agnostic while each of the Fabric and
 * NeoForge modules supply their own implementation.
 */
public final class Services {

    public static final IPlatformHelper PLATFORM = load(IPlatformHelper.class);

    private Services() {
    }

    public static <T> T load(Class<T> clazz) {
        final T loadedService = ServiceLoader.load(clazz, Services.class.getClassLoader())
                .findFirst()
                .orElseThrow(() -> new NullPointerException("Failed to load service for " + clazz.getName()));
        Constants.LOG.debug("Loaded {} for service {}", loadedService, clazz);
        return loadedService;
    }
}
