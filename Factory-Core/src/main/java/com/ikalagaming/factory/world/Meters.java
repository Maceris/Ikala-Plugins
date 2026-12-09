package com.ikalagaming.factory.world;

import com.ikalagaming.factory.sim.Body;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.Frames;

/**
 * Sizes and speeds from content, in meters, as the simulation's fixed-point units. Outside {@code
 * sim}, since the simulation itself never uses floating point.
 */
public final class Meters {

    /** Milliseconds in a second. */
    private static final double MILLIS = 1000;

    /** Not made. */
    private Meters() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /**
     * A length as units, rounded to the nearest.
     *
     * @param meters The length.
     * @return The units.
     */
    public static long units(double meters) {
        return Math.round(meters * Fixed.ONE);
    }

    /**
     * A speed as units per frame, rounded to the nearest.
     *
     * @param metersPerSecond The speed.
     * @return The speed in units per frame.
     */
    public static long perFrame(double metersPerSecond) {
        return Math.round(metersPerSecond * Fixed.ONE * Frames.FRAME_MILLIS / MILLIS);
    }

    /**
     * A body from sizes in meters, rounded to the nearest unit.
     *
     * @param width Its width along x and z.
     * @param height Its height.
     * @param eyeHeight Its eyes' height above its feet.
     * @return The body.
     * @throws IllegalArgumentException If a size is out of range or not a finite number.
     */
    public static Body body(double width, double height, double eyeHeight) {
        if (!Double.isFinite(width) || !Double.isFinite(height) || !Double.isFinite(eyeHeight)) {
            throw new IllegalArgumentException("A body's sizes must be finite numbers");
        }
        return new Body(Math.round(width * Fixed.ONE / 2), units(height), units(eyeHeight));
    }
}
