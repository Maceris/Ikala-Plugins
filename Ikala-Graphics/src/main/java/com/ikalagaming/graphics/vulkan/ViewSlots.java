package com.ikalagaming.graphics.vulkan;

import java.util.Objects;

/**
 * Which of a few slots holds what, for state made from a key and kept while it is used now and
 * then, like the sky lighting made from a sky: a key keeps its slot, and a key without one takes
 * the slot used longest ago. Render thread only.
 *
 * @param <K> The keys, compared by equals.
 */
final class ViewSlots<K> {
    /** The key each slot holds, or null for none yet. */
    private final Object[] views;

    /** When each slot was last used. */
    private final long[] lastUse;

    /** Counts uses. */
    private long uses;

    /** Whether the last {@link #select} gave the view a slot it didn't have. */
    private boolean taken;

    /**
     * Make the slots, all free.
     *
     * @param count How many.
     */
    ViewSlots(int count) {
        views = new Object[count];
        lastUse = new long[count];
    }

    /** Forget what every slot holds, so each key makes its state again. */
    void clear() {
        java.util.Arrays.fill(views, null);
    }

    /**
     * The slot a key uses now: its own, else the one used longest ago, which becomes its.
     *
     * @param view The key.
     * @return The slot's index.
     */
    int select(K view) {
        ++uses;
        int oldest = 0;
        for (int i = 0; i < views.length; ++i) {
            if (Objects.equals(views[i], view)) {
                lastUse[i] = uses;
                taken = false;
                return i;
            }
            if (lastUse[i] < lastUse[oldest]) {
                oldest = i;
            }
        }
        views[oldest] = view;
        lastUse[oldest] = uses;
        taken = true;
        return oldest;
    }

    /**
     * Whether the last {@link #select} gave its key a slot that held another key's state, or none,
     * so the state must be made again.
     *
     * @return True if it did.
     */
    boolean taken() {
        return taken;
    }
}
