package com.ikalagaming.factory.world.gen.noise;

import com.ikalagaming.factory.world.gen.WorldgenHash;
import com.ikalagaming.factory.world.gen.density.Interval;

import lombok.NonNull;

import java.util.List;

/**
 * Voronoi cells: one point in each cell of a grid, moved off the cell's middle by up to {@code
 * jitter}. The distance channels are in blocks, measured with the chosen metric; {@link
 * #CELL_CHANNEL} is a random value per cell, from -1 to 1. The nearest point is always found; the
 * second nearest is searched among the neighboring cells only, which is exact for most points.
 */
public final class CellularNoise implements Noise {

    /** How distances are measured. */
    public enum Metric {
        /** Straight-line distance: round cells. */
        EUCLIDEAN,
        /** The sum of the distances along each axis: diamonds. */
        MANHATTAN,
        /** The largest distance along any axis: cubes. */
        CHEBYSHEV
    }

    /** The distance to the nearest point, in blocks. */
    public static final String F1_CHANNEL = "f1";

    /** The distance to the second nearest point, in blocks. */
    public static final String F2_CHANNEL = "f2";

    /** {@link #F2_CHANNEL} minus {@link #F1_CHANNEL}: 0 on the walls between cells. */
    public static final String EDGE_CHANNEL = "edge";

    /** A random value per cell, from -1 to 1, the same everywhere in the cell. */
    public static final String CELL_CHANNEL = "cell";

    /** The channels, in index order. */
    public static final List<String> CHANNELS =
            List.of(F1_CHANNEL, F2_CHANNEL, EDGE_CHANNEL, CELL_CHANNEL);

    /** The index of {@link #F1_CHANNEL}. */
    private static final int F1_INDEX = 0;

    /** The index of {@link #F2_CHANNEL}. */
    private static final int F2_INDEX = 1;

    /** The index of {@link #EDGE_CHANNEL}. */
    private static final int EDGE_INDEX = 2;

    /** How many axes coordinates have. */
    private static final int AXES = 3;

    /** Bits of a hash used for each offset. */
    private static final int OFFSET_BITS = 21;

    /** The mask of one offset's bits. */
    private static final long OFFSET_MASK = (1L << OFFSET_BITS) - 1;

    /** Turns an offset's bits into [0, 1). */
    private static final double OFFSET_SCALE = 1.0 / (1L << OFFSET_BITS);

    /** Bits of a hash used for the cell value. */
    private static final int VALUE_BITS = 53;

    /** Turns the cell value's bits into [0, 1). */
    private static final double VALUE_SCALE = 1.0 / (1L << VALUE_BITS);

    /** The field's seed. */
    private final long seed;

    /** Whether y is ignored. */
    private final boolean flat;

    /** The cell size along x, y and z, in blocks. */
    private final double[] size;

    /** How distances are measured. */
    private final Metric metric;

    /** How far points move off their cell's middle, from 0 to 1. */
    private final double jitter;

    /** The range of {@link #F1_CHANNEL}. */
    private final Interval f1Range;

    /** The range of {@link #F2_CHANNEL} and {@link #EDGE_CHANNEL}. */
    private final Interval f2Range;

    /**
     * Set up a cellular field.
     *
     * @param seed The field's seed.
     * @param flat True for 2D noise, which ignores y.
     * @param size The cell size along x, y and z, in blocks, each above 0.
     * @param metric How distances are measured.
     * @param jitter How far points move off their cell's middle, from 0 (a perfect grid) to 1.
     */
    public CellularNoise(
            long seed,
            boolean flat,
            double @NonNull [] size,
            @NonNull Metric metric,
            double jitter) {
        this.seed = seed;
        this.flat = flat;
        this.size = size.clone();
        this.metric = metric;
        this.jitter = Math.clamp(jitter, 0, 1);
        // The point of the cell a sample is in is at most this far along each axis, in cells
        final double near = 0.5 + 0.5 * this.jitter;
        // Some neighbor's point is at most this far along each axis
        final double far = 1.5 + 0.5 * this.jitter;
        f1Range = new Interval(0, reach(near));
        f2Range = new Interval(0, reach(far));
    }

    /**
     * The longest distance a point this many cells away along every axis can be.
     *
     * @param cells The distance along each axis, in cells.
     * @return The distance, in blocks.
     */
    private double reach(double cells) {
        final double[] d = new double[AXES];
        for (int axis = 0; axis < AXES; ++axis) {
            d[axis] = flat && axis == 1 ? 0 : cells * size[axis];
        }
        return distance(d[0], d[1], d[2]);
    }

    /**
     * A distance by the metric.
     *
     * @param dx Along x, in blocks.
     * @param dy Along y, in blocks.
     * @param dz Along z, in blocks.
     * @return The distance.
     */
    private double distance(double dx, double dy, double dz) {
        return switch (metric) {
            case EUCLIDEAN -> Math.sqrt(dx * dx + dy * dy + dz * dz);
            case MANHATTAN -> Math.abs(dx) + Math.abs(dy) + Math.abs(dz);
            case CHEBYSHEV -> Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz)));
        };
    }

    /**
     * A cell's hash.
     *
     * @param cx The cell's x.
     * @param cy The cell's y.
     * @param cz The cell's z.
     * @return The hash.
     */
    private long hash(long cx, long cy, long cz) {
        return WorldgenHash.combine(WorldgenHash.combine(WorldgenHash.combine(seed, cx), cy), cz);
    }

    /**
     * One of a hash's offsets, from 0 to 1.
     *
     * @param hash The hash.
     * @param index Which offset: 0, 1 or 2.
     * @return The offset.
     */
    private static double offset(long hash, int index) {
        return ((hash >>> (index * OFFSET_BITS)) & OFFSET_MASK) * OFFSET_SCALE;
    }

    @Override
    public double sample(int channel, double x, double y, double z) {
        final double gx = x / size[0];
        final double gy = flat ? 0 : y / size[1];
        final double gz = z / size[2];
        final long ix = (long) Math.floor(gx);
        final long iy = (long) Math.floor(gy);
        final long iz = (long) Math.floor(gz);
        final int yReach = flat ? 0 : 1;
        double first = Double.MAX_VALUE;
        double second = Double.MAX_VALUE;
        long nearest = 0;
        for (int dy = -yReach; dy <= yReach; ++dy) {
            for (int dz = -1; dz <= 1; ++dz) {
                for (int dx = -1; dx <= 1; ++dx) {
                    final long h = hash(ix + dx, flat ? 0 : iy + dy, iz + dz);
                    final double px = ix + dx + 0.5 + jitter * (offset(h, 0) - 0.5);
                    final double pz = iz + dz + 0.5 + jitter * (offset(h, 2) - 0.5);
                    final double ddy;
                    if (flat) {
                        ddy = 0;
                    } else {
                        final double py = iy + dy + 0.5 + jitter * (offset(h, 1) - 0.5);
                        ddy = (py - gy) * size[1];
                    }
                    final double d = distance((px - gx) * size[0], ddy, (pz - gz) * size[2]);
                    if (d < first) {
                        second = first;
                        first = d;
                        nearest = h;
                    } else if (d < second) {
                        second = d;
                    }
                }
            }
        }
        return switch (channel) {
            case F1_INDEX -> first;
            case F2_INDEX -> second;
            case EDGE_INDEX -> second - first;
            default ->
                    (WorldgenHash.mix64(nearest) >>> (Long.SIZE - VALUE_BITS)) * VALUE_SCALE * 2
                            - 1;
        };
    }

    @Override
    public Interval range(int channel) {
        return switch (channel) {
            case F1_INDEX -> f1Range;
            case F2_INDEX, EDGE_INDEX -> f2Range;
            default -> Interval.UNIT;
        };
    }

    @Override
    public boolean is2D() {
        return flat;
    }

    @Override
    public List<String> channels() {
        return CHANNELS;
    }
}
