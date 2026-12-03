package com.ikalagaming.characters.bake;

import lombok.NonNull;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * A growing little-endian buffer that section payloads are written into.
 *
 * @author Ches Burks
 */
final class BinaryOut {
    /** How big a new buffer starts. */
    private static final int START_SIZE = 1024;

    /** What is written so far, up to its position. */
    private ByteBuffer buffer = ByteBuffer.allocate(START_SIZE).order(ByteOrder.LITTLE_ENDIAN);

    /**
     * Make room for more bytes.
     *
     * @param bytes How many will be written next.
     */
    private void room(int bytes) {
        if (buffer.remaining() >= bytes) {
            return;
        }
        long wanted = (long) buffer.position() + bytes;
        int size = buffer.capacity();
        while (size < wanted) {
            if (size > Integer.MAX_VALUE / 2) {
                if (wanted > Integer.MAX_VALUE - 8) {
                    throw new IllegalArgumentException("A section can't be over 2 GiB");
                }
                size = (int) wanted;
                break;
            }
            size *= 2;
        }
        ByteBuffer bigger = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
        buffer.flip();
        bigger.put(buffer);
        buffer = bigger;
    }

    /**
     * Write an int.
     *
     * @param value The value.
     */
    void putInt(int value) {
        room(Integer.BYTES);
        buffer.putInt(value);
    }

    /**
     * Write a float.
     *
     * @param value The value.
     */
    void putFloat(float value) {
        room(Float.BYTES);
        buffer.putFloat(value);
    }

    /**
     * Write a count, then the floats.
     *
     * @param values The values.
     */
    void putFloats(float @NonNull [] values) {
        putInt(values.length);
        room(values.length * Float.BYTES);
        buffer.asFloatBuffer().put(values);
        buffer.position(buffer.position() + values.length * Float.BYTES);
    }

    /**
     * Write a count, then the ints.
     *
     * @param values The values.
     */
    void putInts(int @NonNull [] values) {
        putInt(values.length);
        room(values.length * Integer.BYTES);
        buffer.asIntBuffer().put(values);
        buffer.position(buffer.position() + values.length * Integer.BYTES);
    }

    /**
     * Write a count, then the bytes.
     *
     * @param values The bytes.
     */
    void putBytes(byte @NonNull [] values) {
        putInt(values.length);
        room(values.length);
        buffer.put(values);
    }

    /**
     * Write a string as its UTF-8 byte count and bytes, or -1 for null.
     *
     * @param value The string, or null.
     */
    void putString(String value) {
        if (value == null) {
            putInt(-1);
            return;
        }
        putBytes(value.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Where the next byte goes, to come back to with {@link #putIntAt}.
     *
     * @return The position.
     */
    int position() {
        return buffer.position();
    }

    /**
     * Write an int over one written before, like a record's size once it is known.
     *
     * @param at Where it goes.
     * @param value The value.
     */
    void putIntAt(int at, int value) {
        buffer.putInt(at, value);
    }

    /**
     * What was written.
     *
     * @return A little-endian buffer of exactly the bytes written, ready to read.
     */
    ByteBuffer toBuffer() {
        ByteBuffer out = ByteBuffer.allocate(buffer.position()).order(ByteOrder.LITTLE_ENDIAN);
        out.put(buffer.duplicate().flip());
        return out.flip().order(ByteOrder.LITTLE_ENDIAN);
    }
}
