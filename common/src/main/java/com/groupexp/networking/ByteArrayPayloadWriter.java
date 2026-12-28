package com.groupexp.networking;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;

/**
 * A dependency-free {@link PayloadWriter} backed by a plain, growable {@code byte[]} buffer. This
 * is the default transport-agnostic encoding target used by
 * {@link com.groupexp.networking.codec.GroupSyncPayloadCodecs#encodeToBytes(GroupSyncPayload)};
 * loader adapters may either reuse the resulting bytes as-is (e.g. as the body of a Fabric/NeoForge
 * custom payload) or implement {@link PayloadWriter} themselves against a native buffer type.
 * <p>
 * Not thread-safe; a single instance is meant to be used to encode one payload and then discarded.
 */
public final class ByteArrayPayloadWriter implements PayloadWriter {

    private byte[] buffer;
    private int size;

    public ByteArrayPayloadWriter() {
        this(64);
    }

    public ByteArrayPayloadWriter(int initialCapacity) {
        this.buffer = new byte[Math.max(initialCapacity, 8)];
        this.size = 0;
    }

    @Override
    public void writeVarInt(int value) {
        if (value < 0) {
            throw new IllegalArgumentException("value must not be negative, but was " + value);
        }
        int remaining = value;
        while (true) {
            if ((remaining & ~0x7F) == 0) {
                writeByte(remaining);
                return;
            }
            writeByte((remaining & 0x7F) | 0x80);
            remaining >>>= 7;
        }
    }

    @Override
    public void writeVarLong(long value) {
        if (value < 0) {
            throw new IllegalArgumentException("value must not be negative, but was " + value);
        }
        long remaining = value;
        while (true) {
            if ((remaining & ~0x7FL) == 0) {
                writeByte((int) remaining);
                return;
            }
            writeByte((int) ((remaining & 0x7F) | 0x80));
            remaining >>>= 7;
        }
    }

    @Override
    public void writeBoolean(boolean value) {
        writeByte(value ? 1 : 0);
    }

    @Override
    public void writeFloat(float value) {
        int bits = Float.floatToIntBits(value);
        writeByte((bits >>> 24) & 0xFF);
        writeByte((bits >>> 16) & 0xFF);
        writeByte((bits >>> 8) & 0xFF);
        writeByte(bits & 0xFF);
    }

    @Override
    public void writeDouble(double value) {
        writeLongRaw(Double.doubleToLongBits(value));
    }

    @Override
    public void writeUtf(String value) {
        Objects.requireNonNull(value, "value");
        byte[] utf8 = value.getBytes(StandardCharsets.UTF_8);
        writeVarInt(utf8.length);
        ensureCapacity(size + utf8.length);
        System.arraycopy(utf8, 0, buffer, size, utf8.length);
        size += utf8.length;
    }

    @Override
    public void writeUuid(UUID value) {
        Objects.requireNonNull(value, "value");
        writeLongRaw(value.getMostSignificantBits());
        writeLongRaw(value.getLeastSignificantBits());
    }

    /**
     * @return a defensive copy of the bytes written so far
     */
    public byte[] toByteArray() {
        return Arrays.copyOf(buffer, size);
    }

    private void writeLongRaw(long value) {
        for (int shift = 56; shift >= 0; shift -= 8) {
            writeByte((int) (value >>> shift) & 0xFF);
        }
    }

    private void writeByte(int value) {
        ensureCapacity(size + 1);
        buffer[size++] = (byte) value;
    }

    private void ensureCapacity(int required) {
        if (required <= buffer.length) {
            return;
        }
        int newCapacity = buffer.length * 2;
        while (newCapacity < required) {
            newCapacity *= 2;
        }
        buffer = Arrays.copyOf(buffer, newCapacity);
    }
}
