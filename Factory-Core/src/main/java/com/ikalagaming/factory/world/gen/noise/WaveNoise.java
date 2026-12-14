package com.ikalagaming.factory.world.gen.noise;

import lombok.NonNull;

import java.util.List;

/**
 * Periodic bands along a direction: waves, strata, ripples. Its value is from -1 to 1. The same
 * everywhere for a given direction, wavelength and phase; it takes no seed.
 */
public final class WaveNoise implements Noise {

    /** The shape of one period. */
    public enum Shape {
        /** A sine curve. */
        SINE,
        /** Straight up and down, peaking at mid period. */
        TRIANGLE,
        /** Rising from -1 to 1, then dropping back. */
        SAW,
        /** 1 for the first half of each period, -1 for the second. */
        SQUARE
    }

    /** A full turn, in radians. */
    private static final double TURN = 2 * Math.PI;

    /** The middle of a period. */
    private static final double HALF = 0.5;

    /** The shape of one period. */
    private final Shape shape;

    /** The direction across the bands, scaled by one over the wavelength, per axis. */
    private final double[] step;

    /** Where in the period the origin is, in periods. */
    private final double phase;

    /**
     * Set up a wave.
     *
     * @param shape The shape of one period.
     * @param direction The direction across the bands, x, y and z; not all 0.
     * @param wavelength The length of one period, in blocks, above 0.
     * @param phase Where in the period the origin is, in periods.
     */
    public WaveNoise(
            @NonNull Shape shape, double @NonNull [] direction, double wavelength, double phase) {
        this.shape = shape;
        final double length =
                Math.sqrt(
                        direction[0] * direction[0]
                                + direction[1] * direction[1]
                                + direction[2] * direction[2]);
        if (length <= 0 || wavelength <= 0) {
            throw new IllegalArgumentException("A wave needs a direction and a wavelength");
        }
        step =
                new double[] {
                    direction[0] / length / wavelength,
                    direction[1] / length / wavelength,
                    direction[2] / length / wavelength
                };
        this.phase = phase;
    }

    @Override
    public double sample(int channel, double x, double y, double z) {
        final double t = x * step[0] + y * step[1] + z * step[2] + phase;
        final double frac = t - Math.floor(t);
        return switch (shape) {
            case SINE -> StrictMath.sin(TURN * frac);
            case TRIANGLE -> 1 - 4 * Math.abs(frac - HALF);
            case SAW -> 2 * frac - 1;
            case SQUARE -> frac < HALF ? 1 : -1;
        };
    }

    @Override
    public boolean is2D() {
        return step[1] == 0;
    }

    @Override
    public List<String> channels() {
        return List.of(VALUE_CHANNEL);
    }
}
