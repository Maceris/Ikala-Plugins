package com.ikalagaming.graphics.ui.graph;

import java.util.Arrays;

/**
 * Points in a row, in pixels, joined by straight lines. Keeps its room when cleared, so working out
 * a path again makes nothing.
 */
public final class Polyline {

    /** The points, x then y of each. */
    private float[] coordinates = new float[16];

    /** How many points there are. */
    private int size;

    /**
     * Make a polyline from points.
     *
     * @param coordinates The points, x then y of each.
     * @return The polyline.
     */
    public static Polyline of(float... coordinates) {
        final Polyline line = new Polyline();
        for (int i = 0; i < coordinates.length; i += 2) {
            line.add(coordinates[i], coordinates[i + 1]);
        }
        return line;
    }

    /** Take every point out. */
    public void clear() {
        size = 0;
    }

    /**
     * Add a point to the end.
     *
     * @param x Its x.
     * @param y Its y.
     */
    public void add(float x, float y) {
        if (2 * size == coordinates.length) {
            coordinates = Arrays.copyOf(coordinates, 2 * coordinates.length);
        }
        coordinates[2 * size] = x;
        coordinates[2 * size + 1] = y;
        ++size;
    }

    /**
     * How many points there are.
     *
     * @return The count.
     */
    public int size() {
        return size;
    }

    /**
     * A point's x.
     *
     * @param index The point.
     * @return Its x.
     */
    public float x(int index) {
        return coordinates[2 * index];
    }

    /**
     * A point's y.
     *
     * @param index The point.
     * @return Its y.
     */
    public float y(int index) {
        return coordinates[2 * index + 1];
    }

    /**
     * How long the line from a point to the next is.
     *
     * @param index The point, not the last.
     * @return The length.
     */
    float length(int index) {
        final float dx = x(index + 1) - x(index);
        final float dy = y(index + 1) - y(index);
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    /** Drop points that repeat the one before, except that a path that goes nowhere keeps two. */
    void removeRepeats() {
        if (size == 0) {
            return;
        }
        int kept = 1;
        for (int i = 1; i < size; ++i) {
            final float dx = x(i) - x(kept - 1);
            final float dy = y(i) - y(kept - 1);
            if (dx * dx + dy * dy > 1e-6f) {
                coordinates[2 * kept] = x(i);
                coordinates[2 * kept + 1] = y(i);
                ++kept;
            }
        }
        size = kept;
        if (size == 1) {
            add(x(0), y(0));
        }
    }
}
