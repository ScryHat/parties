package com.groupexp.networking.privatexp.codec;

import com.groupexp.networking.PayloadReader;
import com.groupexp.networking.PayloadWriter;
import com.groupexp.networking.privatexp.PrivateXpPayload;

/**
 * Encodes and decodes exactly one concrete {@link PrivateXpPayload} type against the loader-neutral
 * {@link PayloadWriter}/{@link PayloadReader} abstractions. Implementations must not write or read
 * the leading {@code com.groupexp.networking.privatexp.PrivateXpPayloadType} discriminator byte --
 * that is handled once by {@link PrivateXpPayloadCodecs}, which dispatches to the matching codec.
 * Mirrors {@code com.groupexp.networking.codec.PayloadCodec}, kept as a separate interface because
 * that one is bound to {@code GroupSyncPayload}.
 *
 * @param <T> the concrete payload type this codec handles
 */
public interface PrivateXpPayloadCodec<T extends PrivateXpPayload> {

    /**
     * Writes {@code payload}'s fields (excluding the type discriminator) to {@code writer}.
     */
    void encode(T payload, PayloadWriter writer);

    /**
     * Reads back a payload previously written by {@link #encode(PrivateXpPayload, PayloadWriter)}.
     *
     * @throws com.groupexp.networking.PayloadDecodeException if the input is truncated, malformed,
     * or otherwise cannot be decoded
     */
    T decode(PayloadReader reader);
}
