package com.groupexp.persistence.privatexp;

/**
 * Thrown when previously persisted private XP data cannot be loaded at all, as opposed to a single
 * malformed allocation entry (which {@link PrivateXpPersistenceCodec} logs and skips instead of
 * throwing). Currently only raised when the saved schema {@code version} is newer than the highest
 * version this build understands, mirroring
 * {@code com.groupexp.persistence.group.GroupPersistenceException}.
 */
public final class PrivateXpPersistenceException extends RuntimeException {

    public PrivateXpPersistenceException(String message) {
        super(message);
    }

    public PrivateXpPersistenceException(String message, Throwable cause) {
        super(message, cause);
    }
}
