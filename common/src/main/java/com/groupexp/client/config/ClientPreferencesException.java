package com.groupexp.client.config;

/**
 * Thrown when a persisted {@link ClientPreferences} file fails validation -- either because it uses
 * a schema version this build does not understand, or because a value is missing or unparsable. This
 * is an unchecked exception, deliberately kept separate from
 * {@code com.groupexp.config.ConfigValidationException}: client preferences are cosmetic, per-install
 * settings and must fail independently of, and never be conflated with, server gameplay
 * configuration.
 * <p>
 * Invalid preference files are never silently rewritten with defaults; the problem is logged and
 * this exception is thrown so the cause is obvious instead of quietly discarding a user's choice.
 */
public final class ClientPreferencesException extends RuntimeException {

    public ClientPreferencesException(String message) {
        super(message);
    }

    public ClientPreferencesException(String message, Throwable cause) {
        super(message, cause);
    }
}
