package com.groupexp.networking.codec;

import com.groupexp.networking.GroupSyncPayload;
import com.groupexp.networking.PayloadReader;
import com.groupexp.networking.PayloadWriter;

/**
 * Encodes and decodes exactly one concrete {@link GroupSyncPayload} type against the loader-neutral
 * {@link PayloadWriter}/{@link PayloadReader} abstractions. Implementations must not write or read
 * the leading {@link com.groupexp.networking.GroupSyncPayloadType} discriminator byte -- that is
 * handled once by {@link GroupSyncPayloadCodecs}, which dispatches to the matching codec.
 *
 * @param <T> the concrete payload type this codec handles
 */
public interface PayloadCodec<T extends GroupSyncPayload> {

    /**
     * Writes {@code payload}'s fields (excluding the type discriminator) to {@code writer}.
     */
    void encode(T payload, PayloadWriter writer);

    /**
     * Reads back a payload previously written by {@link #encode(GroupSyncPayload, PayloadWriter)}.
     *
     * @throws com.groupexp.networking.PayloadDecodeException if the input is truncated, malformed,
     * or otherwise cannot be decoded
     */
    T decode(PayloadReader reader);
}
