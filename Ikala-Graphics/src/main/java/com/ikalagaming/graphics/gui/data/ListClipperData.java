package com.ikalagaming.graphics.gui.data;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;

/** Temporary list clipper data, shared and reused between clippers. */
public class ListClipperData {
    public ListClipper listClipper;
    public float lossynessOffset;
    public int stepNumber;
    public int itemsFrozen;
    public final List<ListClipperRange> ranges;

    /** Ranges made for clippers, handed out again from the start each {@link #reset}. */
    private final List<ListClipperRange> rangePool = new ArrayList<>();

    /** How many of {@link #rangePool} were handed out since the last reset. */
    private int rangesTaken;

    public ListClipperData() {
        ranges = new ArrayList<>();
    }

    /**
     * Reset for use by a clipper.
     *
     * @param clipper The clipper using this data.
     */
    public void reset(@NonNull ListClipper clipper) {
        listClipper = clipper;
        stepNumber = 0;
        itemsFrozen = 0;
        ranges.clear();
        rangesTaken = 0;
    }

    /**
     * The next range from the pool, as clippers make a few every frame.
     *
     * @return The range, its fields to be set.
     */
    private ListClipperRange takeRange() {
        if (rangesTaken == rangePool.size()) {
            rangePool.add(new ListClipperRange());
        }
        return rangePool.get(rangesTaken++);
    }

    /**
     * A range of item indices, as {@link ListClipperRange#fromIndices} makes, from the pool.
     *
     * @param min The first index, inclusive.
     * @param max The last index, exclusive.
     * @return The range.
     */
    public ListClipperRange rangeFromIndices(int min, int max) {
        final ListClipperRange range = takeRange();
        range.min = min;
        range.max = max;
        range.positionToIndexConvert = false;
        range.positionToIndexOffsetMin = 0;
        range.positionToIndexOffsetMax = 0;
        return range;
    }

    /**
     * A range of y positions, as {@link ListClipperRange#fromPositions} makes, from the pool.
     *
     * @param y1 The top of the range.
     * @param y2 The bottom of the range.
     * @param offsetMin Added to the min index after converting.
     * @param offsetMax Added to the max index after converting.
     * @return The range.
     */
    public ListClipperRange rangeFromPositions(float y1, float y2, int offsetMin, int offsetMax) {
        final ListClipperRange range = takeRange();
        range.min = (int) y1;
        range.max = (int) y2;
        range.positionToIndexConvert = true;
        range.positionToIndexOffsetMin = offsetMin;
        range.positionToIndexOffsetMax = offsetMax;
        return range;
    }
}
