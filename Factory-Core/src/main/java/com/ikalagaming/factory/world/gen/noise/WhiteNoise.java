package com.ikalagaming.factory.world.gen.noise;

import com.ikalagaming.factory.world.gen.WorldgenHash;

import lombok.NonNull;

import java.util.List;

/**
 * An independent random value per cell of a grid, with no smoothing: speckle, scatter, or a value
 * per band when the cells are thin along one axis and huge along the others.
 */
public final class WhiteNoise implements Noise {

    /** Bits of a hash used for the value. */
    private static final int VALUE_BITS = 53;

    /** Turns the value's bits into [0, 1). */
    private static final double VALUE_SCALE = 1.0 / (1L << VALUE_BITS);

    /** The field's seed. */
    private final long seed;

    /** Whether y is ignored. */
    private final boolean flat;

    /** The cell size along x, y and z, in blocks. */
    private final double[] cell;

    /**
     * Set up a white noise field.
     *
     * @param seed The field's seed.
     * @param flat True for 2D noise, which ignores y.
     * @param cell The cell size along x, y and z, in blocks, each above 0.
     */
    public WhiteNoise(long seed, boolean flat, double @NonNull [] cell) {
        this.seed = seed;
        this.flat = flat;
        this.cell = cell.clone();
    }

    @Override
    public double sample(int channel, double x, double y, double z) {
        final long cx = (long) Math.floor(x / cell[0]);
        final long cy = flat ? 0 : (long) Math.floor(y / cell[1]);
        final long cz = (long) Math.floor(z / cell[2]);
        final long h =
                WorldgenHash.combine(WorldgenHash.combine(WorldgenHash.combine(seed, cx), cy), cz);
        return (h >>> (Long.SIZE - VALUE_BITS)) * VALUE_SCALE * 2 - 1;
    }

    @Override
    public boolean is2D() {
        return flat;
    }

    @Override
    public List<String> channels() {
        return List.of(VALUE_CHANNEL);
    }
}
