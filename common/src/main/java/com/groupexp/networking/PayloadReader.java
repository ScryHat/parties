package com.groupexp.networking;

import java.util.UUID;

/**
 * The read-side counterpart of {@link PayloadWriter}. See that interface for the rationale behind
 * this loader-neutral abstraction; {@link ByteArrayPayloadReader} is the dependency-free default
 * implementation used by {@link com.groupexp.networking.codec.GroupSyncPayloadCodecs} and by
 * tests.
 */
public interface PayloadReader {

    /**
     * @return the next value written by {@link PayloadWriter#writeVarInt(int)}
     * @throws PayloadDecodeException if the underlying data is truncated or malformed
     */
    int readVarInt();

    /**
     * @return the next value written by {@link PayloadWriter#writeVarLong(long)}
     * @throws PayloadDecodeException if the underlying data is truncated or malformed
     */
    long readVarLong();

    /**
     * @return the next value written by {@link PayloadWriter#writeBoolean(boolean)}
     * @throws PayloadDecodeException if the underlying data is truncated
     */
    boolean readBoolean();

    /**
     * @return the next value written by {@link PayloadWriter#writeFloat(float)}
     * @throws PayloadDecodeException if the underlying data is truncated
     */
    float readFloat();

    /**
     * @return the next value written by {@link PayloadWriter#writeDouble(double)}
     * @throws PayloadDecodeException if the underlying data is truncated
     */
    double readDouble();

    /**
     * @return the next value written by {@link PayloadWriter#writeUtf(String)}
     * @throws PayloadDecodeException if the underlying data is truncated, malformed, or the
     * declared length exceeds the remaining bytes
     */
    String readUtf();

    /**
     * @return the next value written by {@link PayloadWriter#writeUuid(UUID)}
     * @throws PayloadDecodeException if the underlying data is truncated
     */
    UUID readUuid();
}
