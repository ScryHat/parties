package com.groupexp.config;

/**
 * Thrown when a {@link GroupExpConfig} fails validation, either while constructing a value in memory or
 * while decoding one from disk. This is an unchecked exception because invalid configuration is a
 * programmer/deployment error that should surface immediately and loudly rather than be silently
 * swallowed or coerced into a "valid-looking" fallback value.
 */
public final class ConfigValidationException extends RuntimeException {

    public ConfigValidationException(String message) {
        super(message);
    }

    public ConfigValidationException(String message, Throwable cause) {
        super(message, cause);
    }
}
