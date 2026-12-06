package com.ikalagaming.converter.modelgraph.grid;

import lombok.NonNull;

/**
 * A rectangle with no thickness: a corner and two edges, in units. The edges are at right angles,
 * and the rectangle either faces along an axis or stands at 45 degrees between two axes, like the
 * planes of a cross. Its front is the side {@code u x v} points to.
 *
 * @param corner One corner.
 * @param u The first edge, from the corner.
 * @param v The second edge, from the corner.
 * @param facing Which sides have a face.
 */
public record Plane(@NonNull Vec corner, @NonNull Vec u, @NonNull Vec v, @NonNull Facing facing)
        implements Primitive {
    /** Which sides of a plane are drawn. */
    public enum Facing {
        /** The side {@code u x v} points to. */
        FRONT,
        /** The other side. */
        BACK,
        /** Both, as two faces back to back. */
        BOTH;

        /**
         * The facing seen in a mirror, where {@code u x v} points the other way.
         *
         * @return The swapped facing.
         */
        public Facing mirrored() {
            return switch (this) {
                case FRONT -> BACK;
                case BACK -> FRONT;
                case BOTH -> BOTH;
            };
        }
    }

    /**
     * Check the shape.
     *
     * @param corner One corner.
     * @param u The first edge, from the corner.
     * @param v The second edge, from the corner.
     * @param facing Which sides have a face.
     * @throws GridException If an edge is empty, the edges aren't at right angles, or the plane
     *     doesn't face along an axis or a diagonal between two.
     */
    public Plane {
        if (u.nonZeroCount() == 0 || v.nonZeroCount() == 0) {
            throw new GridException("a plane needs length in both directions");
        }
        if (!u.isAxisOrDiagonal() || !v.isAxisOrDiagonal() || u.dot(v) != 0) {
            throw new GridException(
                    "a plane's edges "
                            + Grid.format(u)
                            + " and "
                            + Grid.format(v)
                            + " must run along axes or diagonals, at right angles");
        }
        if (!u.cross(v).isAxisOrDiagonal()) {
            throw new GridException("a plane must face along an axis or a diagonal between two");
        }
    }

    /**
     * A plane facing along an axis. Its edges run along the next two axes in x, y, z order, so its
     * front faces toward +axis.
     *
     * @param axis The axis it faces along: 0 for x, 1 for y, 2 for z.
     * @param at Where it is on that axis, in units.
     * @param from The near corner on the other two axes, in their x, y, z order.
     * @param to The far corner on the other two axes.
     * @param facing {@link Facing#FRONT} for +axis, {@link Facing#BACK} for -axis, or both.
     * @return The plane.
     * @throws GridException If {@code to} isn't past {@code from} on both axes.
     */
    public static Plane facingAxis(
            int axis, int at, int @NonNull [] from, int @NonNull [] to, @NonNull Facing facing) {
        if (to[0] <= from[0] || to[1] <= from[1]) {
            throw new GridException("a plane's to must be past its from on both of its axes");
        }
        // The next two axes in cyclic order, so that a x b points along +axis
        final int a = (axis + 1) % 3;
        final int b = (axis + 2) % 3;
        final int[] corner = new int[3];
        final int[] uParts = new int[3];
        final int[] vParts = new int[3];
        corner[axis] = at;
        // from and to list the other two axes in x, y, z order
        final int aIndex = a < b ? 0 : 1;
        final int bIndex = 1 - aIndex;
        corner[a] = from[aIndex];
        corner[b] = from[bIndex];
        uParts[a] = to[aIndex] - from[aIndex];
        vParts[b] = to[bIndex] - from[bIndex];
        return new Plane(Vec.of(corner), Vec.of(uParts), Vec.of(vParts), facing);
    }

    /**
     * A standing plane between two points on the ground plan, at 45 degrees to x and z, as the
     * planes of a cross are. Its front is to the right walking from the first point to the second,
     * seen from above.
     *
     * @param start Where it starts on the ground plan: x and z.
     * @param end Where it ends: x and z, as far along x as along z.
     * @param bottom Its lowest height.
     * @param top Its highest height.
     * @param facing Which sides are drawn.
     * @return The plane.
     * @throws GridException If it isn't at 45 degrees or has no height.
     */
    public static Plane diagonal(
            int @NonNull [] start,
            int @NonNull [] end,
            int bottom,
            int top,
            @NonNull Facing facing) {
        if (top <= bottom) {
            throw new GridException("a plane's top must be above its bottom");
        }
        final Vec run = new Vec(end[0] - start[0], 0, end[1] - start[1]);
        if (run.nonZeroCount() != 2 || !run.isAxisOrDiagonal()) {
            throw new GridException("a diagonal plane must run as far along x as along z");
        }
        return new Plane(
                new Vec(start[0], bottom, start[1]), run, new Vec(0, top - bottom, 0), facing);
    }

    /**
     * Whether the plane faces along an axis rather than a diagonal.
     *
     * @return True if axis-aligned.
     */
    public boolean isAxisAligned() {
        return u.cross(v).nonZeroCount() == 1;
    }

    /**
     * The direction the front faces, not normalized.
     *
     * @return {@code u x v}.
     */
    public Vec normal() {
        return u.cross(v);
    }

    @Override
    public Bounds bounds() {
        final Vec far = corner.plus(u).plus(v);
        return new Bounds(
                corner.min(corner.plus(u)).min(corner.plus(v)).min(far),
                corner.max(corner.plus(u)).max(corner.plus(v)).max(far));
    }

    @Override
    public Plane transformed(@NonNull Transform transform) {
        final Facing turned = transform.flipsWinding() ? facing.mirrored() : facing;
        return new Plane(transform.point(corner), transform.vector(u), transform.vector(v), turned);
    }
}
