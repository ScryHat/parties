package com.groupexp.persistence;

/**
 * Thrown when a {@link PersistentValue} tree is malformed: a required field is missing, or a
 * field's value is not of the expected type. This is an unchecked exception because malformed
 * persisted data indicates either on-disk corruption or a codec bug -- either way the caller
 * (typically a {@code GroupPersistenceCodec}) is expected to catch it, log a clear diagnostic, and
 * decide how to degrade (e.g. skip the offending entry) rather than let it propagate silently.
 */
public final class PersistentDataException extends RuntimeException {

    public PersistentDataException(String message) {
        super(message);
    }

    public PersistentDataException(String message, Throwable cause) {
        super(message, cause);
    }
}
