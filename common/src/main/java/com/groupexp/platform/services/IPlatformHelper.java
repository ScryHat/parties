package com.groupexp.platform.services;

/**
 * Abstraction over loader-specific capabilities that common code needs but cannot access directly,
 * such as checking whether another mod is loaded or detecting the current runtime environment.
 * <p>
 * Each loader module provides its own implementation and registers it via
 * {@code META-INF/services/com.groupexp.platform.services.IPlatformHelper}.
 */
public interface IPlatformHelper {

    /**
     * Gets the name of the current platform.
     *
     * @return The name of the current platform.
     */
    String getPlatformName();

    /**
     * Checks if a mod with the given id is loaded.
     *
     * @param modId The mod to check if it is loaded.
     * @return True if the mod is loaded, false otherwise.
     */
    boolean isModLoaded(String modId);

    /**
     * Check if the game is currently in a development environment.
     *
     * @return True if in a development environment, false otherwise.
     */
    boolean isDevelopmentEnvironment();

    /**
     * Gets the name of the environment type as a string.
     *
     * @return The name of the environment type.
     */
    default String getEnvironmentName() {
        return isDevelopmentEnvironment() ? "development" : "production";
    }
}
