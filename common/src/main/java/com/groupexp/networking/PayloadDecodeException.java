package com.groupexp.networking;

/**
 * Thrown when decoding a {@link GroupSyncPayload} (or a value nested within one) fails because
 * the input bytes are truncated, malformed, or reference a schema/type this build does not
 * understand. Callers (typically a loader's packet-receive handler) should treat this as a
 * protocol-level failure -- e.g. disconnect the offending connection or drop the packet -- rather
 * than let a raw {@link RuntimeException} propagate.
 */
public final class PayloadDecodeException extends RuntimeException {

    public PayloadDecodeException(String message) {
        super(message);
    }

    public PayloadDecodeException(String message, Throwable cause) {
        super(message, cause);
    }
}
