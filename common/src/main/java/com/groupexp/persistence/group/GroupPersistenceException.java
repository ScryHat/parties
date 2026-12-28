package com.groupexp.persistence.group;

/**
 * Thrown when previously persisted group data cannot be loaded at all, as opposed to a single
 * malformed group/member entry (which {@link GroupPersistenceCodec} logs and skips instead of
 * throwing). Currently only raised when the saved schema {@code version} is newer than the
 * highest version this build understands, mirroring how
 * {@code com.groupexp.config.GroupExpConfigCodec} refuses to load a config from the future rather
 * than risk silently misinterpreting a schema it does not recognize.
 */
public final class GroupPersistenceException extends RuntimeException {

    public GroupPersistenceException(String message) {
        super(message);
    }

    public GroupPersistenceException(String message, Throwable cause) {
        super(message, cause);
    }
}
