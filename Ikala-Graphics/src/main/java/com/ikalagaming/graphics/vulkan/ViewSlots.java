package com.ikalagaming.graphics.vulkan;

import java.util.Arrays;

/**
 * Which of a few slots each view uses, for state kept per view, like its sky lighting: a view keeps
 * its slot while it is drawn now and then, and a view without one takes the slot used longest ago.
 * Render thread only.
 */
final class ViewSlots {
    /** The view each slot belongs to, or -1 for none yet. */
    private final int[] views;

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
        views = new int[count];
        lastUse = new long[count];
        Arrays.fill(views, -1);
    }

    /**
     * The slot a view uses now: its own, else the one used longest ago, which becomes its.
     *
     * @param view The view.
     * @return The slot's index.
     */
    int select(int view) {
        ++uses;
        int oldest = 0;
        for (int i = 0; i < views.length; ++i) {
            if (views[i] == view) {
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
     * Whether the last {@link #select} gave its view a slot that held another view's state, or
     * none, so the state must be made again.
     *
     * @return True if it did.
     */
    boolean taken() {
        return taken;
    }
}
