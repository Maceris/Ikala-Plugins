package com.ikalagaming.graphics.graph;

import lombok.NonNull;

/**
 * Boxes in the world whose surfaces changed in the last few frames, so what was worked out over
 * frames through them can start over: the visibility filter's history for rays that cross one, see
 * {@code VisibilityFilter}. A fixed number are kept; past that, a new box joins the kept box it
 * grows least. Making and reading them allocates nothing. Render thread.
 */
public final class ChangedBoxes {

    /** The numbers that make up a box: its minimum x, y and z, then its maximum. */
    public static final int CORNERS = 6;

    /** Coordinates in a position. */
    private static final int AXES = 3;

    /** How many boxes are kept at most. */
    private final int capacity;

    /** How many frames a box is kept, counting the one it changed in. */
    private final int frames;

    /** The boxes, {@link #CORNERS} numbers each. */
    private final double[] boxes;

    /** How many more frames each box is kept for, counting this one. */
    private final int[] framesLeft;

    /** How many boxes are kept. */
    private int count;

    /**
     * Keep changed boxes.
     *
     * @param capacity How many boxes are kept at most, at least 1.
     * @param frames How many frames a box is kept, counting the one it changed in, at least 1.
     */
    public ChangedBoxes(int capacity, int frames) {
        if (capacity < 1 || frames < 1) {
            throw new IllegalArgumentException("Changed boxes need room for one box and one frame");
        }
        this.capacity = capacity;
        this.frames = frames;
        boxes = new double[capacity * CORNERS];
        framesLeft = new int[capacity];
    }

    /**
     * Note that a box changed this frame.
     *
     * @param min The box's minimum corner, in the world.
     * @param max The box's maximum corner.
     */
    public void add(double @NonNull [] min, double @NonNull [] max) {
        int at = count;
        if (count == capacity) {
            at = leastGrowth(min, max);
            for (int axis = 0; axis < AXES; ++axis) {
                boxes[at * CORNERS + axis] = Math.min(boxes[at * CORNERS + axis], min[axis]);
                boxes[at * CORNERS + AXES + axis] =
                        Math.max(boxes[at * CORNERS + AXES + axis], max[axis]);
            }
        } else {
            for (int axis = 0; axis < AXES; ++axis) {
                boxes[at * CORNERS + axis] = min[axis];
                boxes[at * CORNERS + AXES + axis] = max[axis];
            }
            ++count;
        }
        framesLeft[at] = frames;
    }

    /**
     * The kept box that grows the least in volume to take in another.
     *
     * @param min The other box's minimum corner.
     * @param max Its maximum corner.
     * @return The kept box's index.
     */
    private int leastGrowth(double[] min, double[] max) {
        int best = 0;
        double bestGrowth = Double.POSITIVE_INFINITY;
        for (int i = 0; i < count; ++i) {
            double before = 1;
            double after = 1;
            for (int axis = 0; axis < AXES; ++axis) {
                final double low = boxes[i * CORNERS + axis];
                final double high = boxes[i * CORNERS + AXES + axis];
                before *= high - low;
                after *= Math.max(high, max[axis]) - Math.min(low, min[axis]);
            }
            if (after - before < bestGrowth) {
                bestGrowth = after - before;
                best = i;
            }
        }
        return best;
    }

    /** End a frame: boxes kept for as many frames as they are kept for are dropped. */
    public void age() {
        int kept = 0;
        for (int i = 0; i < count; ++i) {
            if (--framesLeft[i] <= 0) {
                continue;
            }
            if (kept != i) {
                System.arraycopy(boxes, i * CORNERS, boxes, kept * CORNERS, CORNERS);
                framesLeft[kept] = framesLeft[i];
            }
            ++kept;
        }
        count = kept;
    }

    /** Drop every box. */
    public void clear() {
        count = 0;
    }

    /**
     * How many boxes are kept.
     *
     * @return The count.
     */
    public int count() {
        return count;
    }

    /**
     * One number of a kept box.
     *
     * @param box The box's index, below {@link #count()}.
     * @param corner Which number: 0 to 2 the minimum x, y and z, 3 to 5 the maximum.
     * @return The number, in the world.
     */
    public double get(int box, int corner) {
        if (box < 0 || box >= count || corner < 0 || corner >= CORNERS) {
            throw new IndexOutOfBoundsException("No changed box number " + box + ", " + corner);
        }
        return boxes[box * CORNERS + corner];
    }
}
