package com.ikalagaming.converter.modelgraph.grid;

import lombok.NonNull;

/**
 * Three whole numbers: a point or a direction on the grid, in units.
 *
 * @param x Along x.
 * @param y Along y.
 * @param z Along z.
 */
public record Vec(int x, int y, int z) {
    /** No length at all. */
    public static final Vec ZERO = new Vec(0, 0, 0);

    /**
     * One part of the vector.
     *
     * @param axis 0 for x, 1 for y, 2 for z.
     * @return That part.
     */
    public int get(int axis) {
        return switch (axis) {
            case 0 -> x;
            case 1 -> y;
            case 2 -> z;
            default -> throw new IllegalArgumentException("No axis " + axis);
        };
    }

    /**
     * A vector from its parts by axis.
     *
     * @param parts x, y and z.
     * @return The vector.
     */
    public static Vec of(int @NonNull [] parts) {
        return new Vec(parts[0], parts[1], parts[2]);
    }

    /**
     * The sum of two vectors.
     *
     * @param other The other vector.
     * @return This plus the other.
     */
    public Vec plus(@NonNull Vec other) {
        return new Vec(x + other.x, y + other.y, z + other.z);
    }

    /**
     * The difference of two vectors.
     *
     * @param other The other vector.
     * @return This minus the other.
     */
    public Vec minus(@NonNull Vec other) {
        return new Vec(x - other.x, y - other.y, z - other.z);
    }

    /**
     * This vector scaled.
     *
     * @param factor The scale.
     * @return Each part times the factor.
     */
    public Vec times(int factor) {
        return new Vec(x * factor, y * factor, z * factor);
    }

    /**
     * The smaller of two vectors on each axis.
     *
     * @param other The other vector.
     * @return The lower corner of the two.
     */
    public Vec min(@NonNull Vec other) {
        return new Vec(Math.min(x, other.x), Math.min(y, other.y), Math.min(z, other.z));
    }

    /**
     * The larger of two vectors on each axis.
     *
     * @param other The other vector.
     * @return The upper corner of the two.
     */
    public Vec max(@NonNull Vec other) {
        return new Vec(Math.max(x, other.x), Math.max(y, other.y), Math.max(z, other.z));
    }

    /**
     * The dot product.
     *
     * @param other The other vector.
     * @return The sum of the parts' products.
     */
    public long dot(@NonNull Vec other) {
        return (long) x * other.x + (long) y * other.y + (long) z * other.z;
    }

    /**
     * The cross product.
     *
     * @param other The other vector.
     * @return This cross the other.
     */
    public Vec cross(@NonNull Vec other) {
        return new Vec(
                Math.subtractExact(Math.multiplyExact(y, other.z), Math.multiplyExact(z, other.y)),
                Math.subtractExact(Math.multiplyExact(z, other.x), Math.multiplyExact(x, other.z)),
                Math.subtractExact(Math.multiplyExact(x, other.y), Math.multiplyExact(y, other.x)));
    }

    /**
     * How many parts aren't zero.
     *
     * @return 0 to 3.
     */
    public int nonZeroCount() {
        return (x != 0 ? 1 : 0) + (y != 0 ? 1 : 0) + (z != 0 ? 1 : 0);
    }

    /**
     * Whether this runs along one axis, or at 45 degrees between two: the only directions a plane's
     * edges and normal may have.
     *
     * @return True for an axis or a diagonal between two axes.
     */
    public boolean isAxisOrDiagonal() {
        final int count = nonZeroCount();
        if (count == 1) {
            return true;
        }
        if (count != 2) {
            return false;
        }
        final int a = x != 0 ? Math.abs(x) : Math.abs(y);
        final int b = z != 0 ? Math.abs(z) : Math.abs(y);
        return a == b;
    }
}
