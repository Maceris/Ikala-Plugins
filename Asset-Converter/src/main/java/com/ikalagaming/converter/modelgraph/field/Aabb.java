package com.ikalagaming.converter.modelgraph.field;

import lombok.NonNull;

/**
 * A box in meters, lined up with the axes, that holds a field's surface: everything outside it is
 * outside the shape.
 *
 * @param min The low corner, x, y, z.
 * @param max The high corner, x, y, z.
 */
public record Aabb(double @NonNull [] min, double @NonNull [] max) {
    /** No box: the union of nothing. */
    public static final Aabb EMPTY =
            new Aabb(
                    new double[] {
                        Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY
                    },
                    new double[] {
                        Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY
                    });

    /**
     * Keep copies of the corners.
     *
     * @param min The low corner.
     * @param max The high corner.
     */
    public Aabb {
        if (min.length != 3 || max.length != 3) {
            throw new IllegalArgumentException("A box has three coordinates a corner");
        }
        min = min.clone();
        max = max.clone();
    }

    /**
     * A box around a point.
     *
     * @param x The middle along x.
     * @param y The middle along y.
     * @param z The middle along z.
     * @param half How far it reaches each way.
     * @return The box.
     */
    public static Aabb around(double x, double y, double z, double half) {
        return new Aabb(
                new double[] {x - half, y - half, z - half},
                new double[] {x + half, y + half, z + half});
    }

    /**
     * Whether it holds nothing.
     *
     * @return True if its low corner is past its high one on some axis.
     */
    public boolean isEmpty() {
        return min[0] > max[0] || min[1] > max[1] || min[2] > max[2];
    }

    /**
     * A coordinate of the low corner.
     *
     * @param axis 0, 1 or 2.
     * @return It.
     */
    public double min(int axis) {
        return min[axis];
    }

    /**
     * A coordinate of the high corner.
     *
     * @param axis 0, 1 or 2.
     * @return It.
     */
    public double max(int axis) {
        return max[axis];
    }

    /**
     * The box holding both.
     *
     * @param other The other box.
     * @return The union.
     */
    public Aabb union(@NonNull Aabb other) {
        return new Aabb(
                new double[] {
                    Math.min(min[0], other.min[0]),
                    Math.min(min[1], other.min[1]),
                    Math.min(min[2], other.min[2])
                },
                new double[] {
                    Math.max(max[0], other.max[0]),
                    Math.max(max[1], other.max[1]),
                    Math.max(max[2], other.max[2])
                });
    }

    /**
     * The box both hold.
     *
     * @param other The other box.
     * @return The intersection, which may be empty.
     */
    public Aabb intersect(@NonNull Aabb other) {
        return new Aabb(
                new double[] {
                    Math.max(min[0], other.min[0]),
                    Math.max(min[1], other.min[1]),
                    Math.max(min[2], other.min[2])
                },
                new double[] {
                    Math.min(max[0], other.max[0]),
                    Math.min(max[1], other.max[1]),
                    Math.min(max[2], other.max[2])
                });
    }

    /**
     * The box grown each way.
     *
     * @param by How far, in meters.
     * @return The grown box.
     */
    public Aabb grow(double by) {
        if (isEmpty()) {
            return this;
        }
        return new Aabb(
                new double[] {min[0] - by, min[1] - by, min[2] - by},
                new double[] {max[0] + by, max[1] + by, max[2] + by});
    }

    /**
     * One of the eight corners.
     *
     * @param corner Which, 0 to 7: bit 0 picks the high x, bit 1 the high y, bit 2 the high z.
     * @return The corner, x, y, z.
     */
    public double[] corner(int corner) {
        return new double[] {
            (corner & 1) == 0 ? min[0] : max[0],
            (corner & 2) == 0 ? min[1] : max[1],
            (corner & 4) == 0 ? min[2] : max[2]
        };
    }

    /**
     * The box holding some points.
     *
     * @param points The points, each x, y, z.
     * @return The box.
     */
    public static Aabb of(double[]... points) {
        final double[] low = EMPTY.min.clone();
        final double[] high = EMPTY.max.clone();
        for (double[] point : points) {
            for (int axis = 0; axis < 3; ++axis) {
                low[axis] = Math.min(low[axis], point[axis]);
                high[axis] = Math.max(high[axis], point[axis]);
            }
        }
        return new Aabb(low, high);
    }

    /**
     * How far a point is from the box, 0 inside it.
     *
     * @param x The point's x.
     * @param y The point's y.
     * @param z The point's z.
     * @return The distance, in meters.
     */
    public double distance(double x, double y, double z) {
        final double dx = Math.max(0, Math.max(min[0] - x, x - max[0]));
        final double dy = Math.max(0, Math.max(min[1] - y, y - max[1]));
        final double dz = Math.max(0, Math.max(min[2] - z, z - max[2]));
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Aabb box
                && java.util.Arrays.equals(min, box.min)
                && java.util.Arrays.equals(max, box.max);
    }

    @Override
    public int hashCode() {
        return 31 * java.util.Arrays.hashCode(min) + java.util.Arrays.hashCode(max);
    }

    @Override
    public String toString() {
        return java.util.Arrays.toString(min) + " to " + java.util.Arrays.toString(max);
    }
}
