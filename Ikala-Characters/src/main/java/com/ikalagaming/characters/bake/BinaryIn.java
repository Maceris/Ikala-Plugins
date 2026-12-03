package com.ikalagaming.characters.bake;

import lombok.NonNull;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * Reads a little-endian section payload, checking every count against what is left so a damaged
 * file fails with a message rather than a huge allocation.
 *
 * @author Ches Burks
 */
final class BinaryIn {
    /** The payload. */
    private final ByteBuffer buffer;

    /** What the payload is, for messages. */
    private final String what;

    /**
     * Read a payload.
     *
     * @param data The payload.
     * @param what What it is, for messages, like "parts".
     */
    BinaryIn(@NonNull ByteBuffer data, @NonNull String what) {
        buffer = data.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        this.what = what;
    }

    /**
     * Fail unless enough bytes are left.
     *
     * @param bytes How many are needed.
     * @throws IllegalArgumentException If fewer are left.
     */
    private void need(long bytes) {
        if (bytes < 0 || bytes > buffer.remaining()) {
            throw new IllegalArgumentException(
                    "The " + what + " section ends early, at byte " + buffer.position());
        }
    }

    /**
     * Read an int.
     *
     * @return The value.
     */
    int getInt() {
        need(Integer.BYTES);
        return buffer.getInt();
    }

    /**
     * Read a float.
     *
     * @return The value.
     */
    float getFloat() {
        need(Float.BYTES);
        return buffer.getFloat();
    }

    /**
     * Read a count of items that each take at least some bytes.
     *
     * @param itemBytes The fewest bytes each item takes.
     * @return The count.
     * @throws IllegalArgumentException If it is negative or more than could fit in what is left.
     */
    int getCount(int itemBytes) {
        int count = getInt();
        need((long) count * Math.max(1, itemBytes));
        return count;
    }

    /**
     * Read a count, then the floats.
     *
     * @return The values.
     */
    float[] getFloats() {
        int count = getCount(Float.BYTES);
        float[] values = new float[count];
        buffer.asFloatBuffer().get(values);
        buffer.position(buffer.position() + count * Float.BYTES);
        return values;
    }

    /**
     * Read a count, then the ints.
     *
     * @return The values.
     */
    int[] getInts() {
        int count = getCount(Integer.BYTES);
        int[] values = new int[count];
        buffer.asIntBuffer().get(values);
        buffer.position(buffer.position() + count * Integer.BYTES);
        return values;
    }

    /**
     * Read a count, then the bytes.
     *
     * @return The bytes.
     */
    byte[] getBytes() {
        int count = getCount(1);
        byte[] values = new byte[count];
        buffer.get(values);
        return values;
    }

    /**
     * Read a string written by {@link BinaryOut#putString}.
     *
     * @return The string, or null.
     */
    String getString() {
        int count = getInt();
        if (count == -1) {
            return null;
        }
        need(count);
        byte[] bytes = new byte[count];
        buffer.get(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    /**
     * Where the next byte is read from.
     *
     * @return The position.
     */
    int position() {
        return buffer.position();
    }

    /**
     * Move to a byte, as past the fields of a record this code doesn't know.
     *
     * @param at The position.
     */
    void seek(int at) {
        if (at < buffer.position() || at > buffer.limit()) {
            throw new IllegalArgumentException(
                    "A record in the " + what + " section has a bad size, at " + at);
        }
        buffer.position(at);
    }
}
