package com.ikalagaming.graphics.vulkan;

import lombok.NonNull;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.BitSet;

/**
 * The CPU's copy of a table of ints the level of detail culling reads, which knows what changed
 * since it was last uploaded. Render thread only.
 */
final class LodWords {

    /** The size of an entry, in bytes. */
    static final int WORD_SIZE = Integer.BYTES;

    /** The values, zeros past what was ever set. */
    private int[] values;

    /** Which changed since the last upload. */
    private final BitSet dirty = new BitSet();

    /** What is uploaded, filled by {@link #putChanges}. */
    private DeviceTable.Entries entries = new DeviceTable.Entries(WORD_SIZE);

    /**
     * A table of zeros.
     *
     * @param size How many there is room for before it grows.
     */
    LodWords(int size) {
        values = new int[size];
    }

    /**
     * Set a word, noting the change.
     *
     * @param word The word.
     * @param value Its value.
     * @return True if it changed.
     */
    boolean set(int word, int value) {
        if (word >= values.length) {
            if (value == 0) {
                return false;
            }
            values = Arrays.copyOf(values, Math.max(word + 1, values.length * 2));
        }
        if (values[word] == value) {
            return false;
        }
        values[word] = value;
        dirty.set(word);
        return true;
    }

    /**
     * Set or clear a slot's bit, for a table with a bit per slot, noting the change.
     *
     * @param slot The slot.
     * @param on Whether to set it.
     * @return True if it changed.
     */
    boolean setBit(int slot, boolean on) {
        final int word = slot / LodCullMath.BITS_PER_WORD;
        final int bit = 1 << (slot % LodCullMath.BITS_PER_WORD);
        final int old = word < values.length ? values[word] : 0;
        return set(word, on ? old | bit : old & ~bit);
    }

    /**
     * The values, by word. Replaced when it grows.
     *
     * @return The values. Don't modify them.
     */
    int[] values() {
        return values;
    }

    /**
     * How many words the table on the GPU needs, so culling never reads past the end.
     *
     * @param used How many words slots were handed out for.
     * @return The size, at least 1.
     */
    int capacity(int used) {
        return Math.max(1, Math.max(values.length, used));
    }

    /** Put what changed since last time in {@link #entries}, to upload. */
    void putChanges() {
        for (int word = dirty.nextSetBit(0); word >= 0; word = dirty.nextSetBit(word + 1)) {
            final ByteBuffer out = entries.next(word);
            out.putInt(out.position(), values[word]);
        }
        dirty.clear();
    }

    /**
     * What to upload.
     *
     * @return The changed entries; clear them once they are.
     */
    @NonNull DeviceTable.Entries entries() {
        return entries;
    }

    /** Free the native memory. */
    void free() {
        entries.free();
        entries = new DeviceTable.Entries(WORD_SIZE);
    }
}
