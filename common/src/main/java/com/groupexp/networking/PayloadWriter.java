package com.groupexp.networking;

import java.util.UUID;

/**
 * A minimal, loader-neutral sink for the primitive values {@link com.groupexp.networking.codec}
 * codecs need to encode a {@link GroupSyncPayload}.
 * <p>
 * This abstraction exists so codec classes never need to depend on Minecraft/Netty networking
 * types (e.g. {@code FriendlyByteBuf}): the default {@link ByteArrayPayloadWriter} implementation
 * is entirely dependency-free (plain JDK arrays), and a later Fabric/NeoForge adapter can either
 * reuse it and copy the resulting bytes into a loader packet, or implement this interface directly
 * against its own buffer type for zero-copy encoding.
 */
public interface PayloadWriter {

    /**
     * Writes a non-negative int using a compact variable-length encoding (7 bits per byte, most
     * significant byte last). Values are never negative in this protocol.
     */
    void writeVarInt(int value);

    /**
     * Writes a non-negative long using the same variable-length encoding as {@link #writeVarInt(int)}.
     */
    void writeVarLong(long value);

    /**
     * Writes a single boolean as one byte.
     */
    void writeBoolean(boolean value);

    /**
     * Writes an IEEE-754 float as 4 raw bytes.
     */
    void writeFloat(float value);

    /**
     * Writes an IEEE-754 double as 8 raw bytes. Unlike {@link #writeFloat(float)}, this preserves
     * full precision for values such as world coordinates, which can exceed the ~7 significant
     * decimal digits a {@code float} can represent without loss.
     */
    void writeDouble(double value);

    /**
     * Writes a length-prefixed (see {@link #writeVarInt(int)}) UTF-8 string. Must not be
     * {@code null}; callers use {@code ""} for "absent".
     */
    void writeUtf(String value);

    /**
     * Writes a UUID as its two constituent 64-bit halves.
     */
    void writeUuid(UUID value);
}
