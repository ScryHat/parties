package com.groupexp.networking;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

/**
 * A dependency-free {@link PayloadReader} backed by a plain {@code byte[]}. See
 * {@link ByteArrayPayloadWriter} for the matching writer and the rationale for this abstraction.
 * <p>
 * Every read method throws {@link PayloadDecodeException} (never an unchecked JDK exception such
 * as {@link ArrayIndexOutOfBoundsException}) when the input is truncated or malformed, so callers
 * can uniformly treat any decode failure as a protocol error. Not thread-safe.
 */
public final class ByteArrayPayloadReader implements PayloadReader {

    private static final int MAX_UTF_LENGTH = 1 << 20;

    private final byte[] buffer;
    private int position;

    public ByteArrayPayloadReader(byte[] bytes) {
        this.buffer = Objects.requireNonNull(bytes, "bytes");
        this.position = 0;
    }

    @Override
    public int readVarInt() {
        int result = 0;
        int shift = 0;
        while (true) {
            int b = readByte();
            result |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return result;
            }
            shift += 7;
            if (shift >= 35) {
                throw new PayloadDecodeException("Malformed varint: too many continuation bytes");
            }
        }
    }

    @Override
    public long readVarLong() {
        long result = 0;
        int shift = 0;
        while (true) {
            int b = readByte();
            result |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return result;
            }
            shift += 7;
            if (shift >= 70) {
                throw new PayloadDecodeException("Malformed varlong: too many continuation bytes");
            }
        }
    }

    @Override
    public boolean readBoolean() {
        return readByte() != 0;
    }

    @Override
    public float readFloat() {
        int bits = ((readByte() & 0xFF) << 24)
                | ((readByte() & 0xFF) << 16)
                | ((readByte() & 0xFF) << 8)
                | (readByte() & 0xFF);
        return Float.intBitsToFloat(bits);
    }

    @Override
    public double readDouble() {
        return Double.longBitsToDouble(readLongRaw());
    }

    @Override
    public String readUtf() {
        int length = readVarInt();
        if (length < 0 || length > MAX_UTF_LENGTH) {
            throw new PayloadDecodeException("Malformed UTF-8 length " + length);
        }
        requireRemaining(length);
        String value = new String(buffer, position, length, StandardCharsets.UTF_8);
        position += length;
        return value;
    }

    @Override
    public UUID readUuid() {
        long mostSignificant = readLongRaw();
        long leastSignificant = readLongRaw();
        return new UUID(mostSignificant, leastSignificant);
    }

    /**
     * @return {@code true} if every byte in the buffer has been consumed; codecs use this to
     * reject payloads with unexpected trailing bytes
     */
    public boolean isExhausted() {
        return position >= buffer.length;
    }

    private long readLongRaw() {
        long value = 0;
        for (int i = 0; i < 8; i++) {
            value = (value << 8) | (readByte() & 0xFFL);
        }
        return value;
    }

    private int readByte() {
        requireRemaining(1);
        return buffer[position++];
    }

    private void requireRemaining(int count) {
        if (position + count > buffer.length) {
            throw new PayloadDecodeException(
                    "Truncated payload: expected " + count + " more byte(s) at position " + position
                            + " but only " + (buffer.length - position) + " remain");
        }
    }
}
