package com.ikalagaming.factory.client;

import com.ikalagaming.factory.sim.Fixed;

/**
 * The last few places the server said something was, and which way it faced, to draw it between
 * them.
 */
final class PositionSamples {

    /** How many are kept. */
    private static final int CAPACITY = 4;

    /** The frames of the places, oldest first. */
    private final long[] frames = new long[CAPACITY];

    /** The places in fixed point, three numbers each. */
    private final long[] positions = new long[CAPACITY * 3];

    /** Which way it faced at each place. */
    private final int[] yaws = new int[CAPACITY];

    /** How many places there are. */
    private int count;

    /**
     * Keep a place, dropping the oldest when full.
     *
     * @param frame Its frame, after those already kept.
     * @param x Its x.
     * @param y Its y.
     * @param z Its z.
     * @param yaw Which way it faced, a 16-bit angle.
     */
    void add(long frame, long x, long y, long z, int yaw) {
        if (count == CAPACITY) {
            System.arraycopy(frames, 1, frames, 0, CAPACITY - 1);
            System.arraycopy(positions, 3, positions, 0, (CAPACITY - 1) * 3);
            System.arraycopy(yaws, 1, yaws, 0, CAPACITY - 1);
            --count;
        }
        frames[count] = frame;
        positions[count * 3] = x;
        positions[count * 3 + 1] = y;
        positions[count * 3 + 2] = z;
        yaws[count] = yaw;
        ++count;
    }

    /**
     * Where it was at a time, between the places around it.
     *
     * @param at The time, in frames.
     * @param axis Which axis.
     * @return The coordinate, in meters.
     */
    double at(double at, int axis) {
        if (at <= frames[0]) {
            return (double) positions[axis] / Fixed.ONE;
        }
        for (int i = 1; i < count; ++i) {
            if (at <= frames[i]) {
                final double t = (at - frames[i - 1]) / (frames[i] - frames[i - 1]);
                final double a = (double) positions[(i - 1) * 3 + axis] / Fixed.ONE;
                final double b = (double) positions[i * 3 + axis] / Fixed.ONE;
                return a + (b - a) * t;
            }
        }
        return (double) positions[(count - 1) * 3 + axis] / Fixed.ONE;
    }

    /**
     * Which way it faced at a time: as at the last place at or before it.
     *
     * @param at The time, in frames.
     * @return The yaw.
     */
    int yawAt(double at) {
        int yaw = yaws[0];
        for (int i = 1; i < count && frames[i] <= at; ++i) {
            yaw = yaws[i];
        }
        return yaw;
    }
}
