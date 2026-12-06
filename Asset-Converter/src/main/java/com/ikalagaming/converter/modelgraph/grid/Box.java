package com.ikalagaming.converter.modelgraph.grid;

import lombok.NonNull;

/**
 * A solid box between two corners, in units. The far corner is past the near one on every axis, so
 * a box always has volume; a shape with no thickness is a {@link Plane}.
 *
 * @param from The near corner, the lowest on every axis.
 * @param to The far corner, the highest on every axis.
 */
public record Box(@NonNull Vec from, @NonNull Vec to) implements Primitive {
    /** Axis names, for messages. */
    private static final String[] AXES = {"x", "y", "z"};

    /**
     * Check the corners.
     *
     * @param from The near corner, the lowest on every axis.
     * @param to The far corner, the highest on every axis.
     * @throws GridException If {@code to} isn't above {@code from} on some axis.
     */
    public Box {
        for (int axis = 0; axis < 3; ++axis) {
            if (to.get(axis) <= from.get(axis)) {
                throw new GridException(
                        "to "
                                + Grid.format(to)
                                + " is not above from "
                                + Grid.format(from)
                                + " in "
                                + AXES[axis]);
            }
        }
    }

    /**
     * A box from corners given in recipe steps.
     *
     * @param x0 Near x.
     * @param y0 Near y.
     * @param z0 Near z.
     * @param x1 Far x.
     * @param y1 Far y.
     * @param z1 Far z.
     * @return The box, in units.
     */
    @SuppressWarnings("java:S107") // Six coordinates are what a box is
    public static Box steps(int x0, int y0, int z0, int x1, int y1, int z1) {
        return new Box(
                new Vec(Grid.steps(x0), Grid.steps(y0), Grid.steps(z0)),
                new Vec(Grid.steps(x1), Grid.steps(y1), Grid.steps(z1)));
    }

    /**
     * The box around two corners in any order.
     *
     * @param a One corner.
     * @param b The opposite corner.
     * @return The box.
     */
    public static Box around(@NonNull Vec a, @NonNull Vec b) {
        return new Box(a.min(b), a.max(b));
    }

    /**
     * How long the box is along an axis.
     *
     * @param axis 0 for x, 1 for y, 2 for z.
     * @return The length in units.
     */
    public int size(int axis) {
        return to.get(axis) - from.get(axis);
    }

    @Override
    public Bounds bounds() {
        return new Bounds(from, to);
    }

    @Override
    public Box transformed(@NonNull Transform transform) {
        return around(transform.point(from), transform.point(to));
    }
}
