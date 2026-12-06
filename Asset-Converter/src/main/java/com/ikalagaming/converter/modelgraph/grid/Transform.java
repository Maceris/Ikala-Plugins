package com.ikalagaming.converter.modelgraph.grid;

import com.ikalagaming.graphics.bake.CubeRotations;
import com.ikalagaming.graphics.bake.Face;

import lombok.NonNull;

/**
 * A whole-number placement on the grid: an optional mirror across x, then one of the 24 {@link
 * CubeRotations}, both about the middle of the origin cell, then an offset. Every mirror a recipe
 * asks for, on any axes, comes out as this mirror and a rotation, so two transforms that move
 * things the same way are equal.
 *
 * <p>The origin cell's middle is a whole number of units, so turning and mirroring a point keeps it
 * on the grid. Voxel middles are half units at the finest resolution, so those are turned in
 * doubled coordinates ({@link #doubledPoint(Vec)}).
 *
 * @param rotation The {@link CubeRotations} index, applied after the mirror.
 * @param mirror Whether x is mirrored first.
 * @param offset Where the result is moved to afterwards, in units.
 */
public record Transform(int rotation, boolean mirror, @NonNull Vec offset) {
    /** Leaves everything where it is. */
    public static final Transform IDENTITY = new Transform(CubeRotations.IDENTITY, false, Vec.ZERO);

    /** The middle of the origin cell. */
    private static final Vec MIDDLE = new Vec(Grid.CELL_MIDDLE, Grid.CELL_MIDDLE, Grid.CELL_MIDDLE);

    /** Matrix entries in a 3 x 3 matrix. */
    private static final int ENTRIES = 9;

    /**
     * Check the rotation index.
     *
     * @param rotation The {@link CubeRotations} index, applied after the mirror.
     * @param mirror Whether x is mirrored first.
     * @param offset Where the result is moved to afterwards, in units.
     */
    public Transform {
        if (rotation < 0 || rotation >= CubeRotations.COUNT) {
            throw new GridException("turn " + rotation + " is not a rotation from 0 to 23");
        }
    }

    /**
     * A turn about the origin cell's middle.
     *
     * @param rotation The {@link CubeRotations} index.
     * @return The transform.
     */
    public static Transform turn(int rotation) {
        return new Transform(rotation, false, Vec.ZERO);
    }

    /**
     * A move.
     *
     * @param offset How far, in units.
     * @return The transform.
     */
    public static Transform move(@NonNull Vec offset) {
        return new Transform(CubeRotations.IDENTITY, false, offset);
    }

    /**
     * Mirrors across the origin cell's middle, on any of the axes. Mirroring two axes is a half
     * turn, so it does not flip winding.
     *
     * @param x Mirror x.
     * @param y Mirror y.
     * @param z Mirror z.
     * @return The transform.
     */
    public static Transform mirror(boolean x, boolean y, boolean z) {
        final int[] matrix = new int[ENTRIES];
        matrix[0] = x ? -1 : 1;
        matrix[4] = y ? -1 : 1;
        matrix[8] = z ? -1 : 1;
        return fromMatrix(matrix, Vec.ZERO);
    }

    /**
     * The transform with a given linear part and offset.
     *
     * @param matrix A signed permutation matrix, row by row.
     * @param offset The offset.
     * @return The transform.
     */
    private static Transform fromMatrix(int @NonNull [] matrix, @NonNull Vec offset) {
        if (determinant(matrix) > 0) {
            return new Transform(rotationOf(matrix), false, offset);
        }
        // matrix = R * Mx, so R = matrix * Mx: negate the first column
        final int[] rotation = matrix.clone();
        for (int row = 0; row < 3; ++row) {
            rotation[row * 3] = -rotation[row * 3];
        }
        return new Transform(rotationOf(rotation), true, offset);
    }

    /**
     * Find the rotation index of a rotation matrix.
     *
     * @param matrix The matrix, row by row, determinant 1.
     * @return Its index.
     */
    private static int rotationOf(int @NonNull [] matrix) {
        for (int rotation = 0; rotation < CubeRotations.COUNT; ++rotation) {
            boolean same = true;
            for (int entry = 0; entry < ENTRIES && same; ++entry) {
                same = CubeRotations.element(rotation, entry / 3, entry % 3) == matrix[entry];
            }
            if (same) {
                return rotation;
            }
        }
        throw new IllegalStateException("A matrix isn't one of the cube rotations");
    }

    /**
     * The determinant of a 3 x 3 matrix.
     *
     * @param m The matrix, row by row.
     * @return The determinant.
     */
    private static int determinant(int @NonNull [] m) {
        return m[0] * (m[4] * m[8] - m[5] * m[7])
                - m[1] * (m[3] * m[8] - m[5] * m[6])
                + m[2] * (m[3] * m[7] - m[4] * m[6]);
    }

    /**
     * One entry of the linear part: the rotation times the mirror.
     *
     * @param row The row.
     * @param column The column.
     * @return -1, 0 or 1.
     */
    public int element(int row, int column) {
        final int value = CubeRotations.element(rotation, row, column);
        return mirror && column == 0 ? -value : value;
    }

    /**
     * The linear part as a matrix.
     *
     * @return The matrix, row by row.
     */
    private int[] matrix() {
        final int[] matrix = new int[ENTRIES];
        for (int entry = 0; entry < ENTRIES; ++entry) {
            matrix[entry] = element(entry / 3, entry % 3);
        }
        return matrix;
    }

    /**
     * Whether faces come out wound the other way, so emitting them must swap their order.
     *
     * @return True when mirrored.
     */
    public boolean flipsWinding() {
        return mirror;
    }

    /**
     * Turn and mirror a direction, without moving it.
     *
     * @param vector The direction.
     * @return The direction after the linear part.
     */
    public Vec vector(@NonNull Vec vector) {
        return new Vec(
                element(0, 0) * vector.x()
                        + element(0, 1) * vector.y()
                        + element(0, 2) * vector.z(),
                element(1, 0) * vector.x()
                        + element(1, 1) * vector.y()
                        + element(1, 2) * vector.z(),
                element(2, 0) * vector.x()
                        + element(2, 1) * vector.y()
                        + element(2, 2) * vector.z());
    }

    /**
     * Place a point.
     *
     * @param point The point, in units.
     * @return Where it ends up.
     */
    public Vec point(@NonNull Vec point) {
        return vector(point.minus(MIDDLE)).plus(MIDDLE).plus(offset);
    }

    /**
     * Place a point given in doubled units, as voxel middles are.
     *
     * @param doubled The point, in half units.
     * @return Where it ends up, in half units.
     */
    public Vec doubledPoint(@NonNull Vec doubled) {
        final Vec middle = MIDDLE.times(2);
        return vector(doubled.minus(middle)).plus(middle).plus(offset.times(2));
    }

    /**
     * Where a face ends up.
     *
     * @param face The face before.
     * @return The face after.
     */
    public Face face(@NonNull Face face) {
        final int[] direction = new int[3];
        direction[face.getAxis()] = face.getSign();
        final Vec turned = vector(Vec.of(direction));
        for (int axis = 0; axis < 3; ++axis) {
            if (turned.get(axis) != 0) {
                return Face.of(axis, turned.get(axis));
            }
        }
        throw new IllegalStateException("A transform turned a direction into nothing");
    }

    /**
     * This transform followed by another.
     *
     * @param next The transform applied after this one.
     * @return One transform that does both.
     */
    public Transform then(@NonNull Transform next) {
        final int[] first = matrix();
        final int[] second = next.matrix();
        final int[] product = new int[ENTRIES];
        for (int row = 0; row < 3; ++row) {
            for (int column = 0; column < 3; ++column) {
                int sum = 0;
                for (int k = 0; k < 3; ++k) {
                    sum += second[row * 3 + k] * first[k * 3 + column];
                }
                product[row * 3 + column] = sum;
            }
        }
        return fromMatrix(product, next.vector(offset).plus(next.offset));
    }

    /**
     * The transform that undoes this one.
     *
     * @return The inverse.
     */
    public Transform inverse() {
        final int[] matrix = matrix();
        // A signed permutation's inverse is its transpose
        final int[] transposed = new int[ENTRIES];
        for (int row = 0; row < 3; ++row) {
            for (int column = 0; column < 3; ++column) {
                transposed[column * 3 + row] = matrix[row * 3 + column];
            }
        }
        final Transform linear = fromMatrix(transposed, Vec.ZERO);
        return new Transform(linear.rotation, linear.mirror, linear.vector(offset).times(-1));
    }
}
