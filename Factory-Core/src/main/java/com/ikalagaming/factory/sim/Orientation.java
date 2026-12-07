package com.ikalagaming.factory.sim;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * One of the 24 ways a cube can be turned, without mirror images: a matrix of 0, 1 and -1 taking
 * directions from the cell's middle, as a block's form is written (facing north, right way up), to
 * where they point once turned. Applied alike to collision boxes, faces and, on the client, models.
 * See the Block States design doc, "Orientation".
 *
 * <p>Axes are the world's: x east, y up, z south, so north is -z.
 */
public final class Orientation {
    /** The quarter turn clockwise about up, seen from above: north to east. */
    private static final int[] QUARTER_ABOUT_UP = {0, 0, -1, 0, 1, 0, 1, 0, 0};

    /** The quarter turn about east (x) that takes north to up. */
    private static final int[] QUARTER_ABOUT_EAST = {1, 0, 0, 0, 0, -1, 0, 1, 0};

    /** All 24, the identity first, the rest in the order turns about up and east reach them. */
    public static final List<Orientation> ALL;

    /** Not turned. */
    public static final Orientation IDENTITY;

    /** The quarter turns about up: none, then one, two and three clockwise. */
    private static final Orientation[] ABOUT_UP = new Orientation[4];

    static {
        final List<int[]> found = new ArrayList<>();
        found.add(new int[] {1, 0, 0, 0, 1, 0, 0, 0, 1});
        for (int at = 0; at < found.size(); ++at) {
            for (int[] step : new int[][] {QUARTER_ABOUT_UP, QUARTER_ABOUT_EAST}) {
                final int[] next = multiply(step, found.get(at));
                if (found.stream().noneMatch(known -> Arrays.equals(known, next))) {
                    found.add(next);
                }
            }
        }
        final List<Orientation> all = new ArrayList<>(found.size());
        for (int i = 0; i < found.size(); ++i) {
            all.add(new Orientation(i, found.get(i)));
        }
        ALL = List.copyOf(all);
        IDENTITY = ALL.getFirst();
        ABOUT_UP[0] = IDENTITY;
        for (int turn = 1; turn < ABOUT_UP.length; ++turn) {
            ABOUT_UP[turn] = of(multiply(QUARTER_ABOUT_UP, ABOUT_UP[turn - 1].matrix));
        }
    }

    /** Where it is in {@link #ALL}. */
    private final int index;

    /** The matrix, row by row: out x, then out y, then out z, each from in x, y and z. */
    private final int[] matrix;

    /**
     * An orientation.
     *
     * @param index Where it is in {@link #ALL}.
     * @param matrix The matrix, row by row.
     */
    private Orientation(int index, int[] matrix) {
        this.index = index;
        this.matrix = matrix;
    }

    /**
     * The product of two matrices.
     *
     * @param a The left one.
     * @param b The right one, applied first.
     * @return a times b.
     */
    private static int[] multiply(int[] a, int[] b) {
        final int[] out = new int[9];
        for (int row = 0; row < 3; ++row) {
            for (int column = 0; column < 3; ++column) {
                int sum = 0;
                for (int k = 0; k < 3; ++k) {
                    sum += a[row * 3 + k] * b[k * 3 + column];
                }
                out[row * 3 + column] = sum;
            }
        }
        return out;
    }

    /**
     * The orientation with a matrix.
     *
     * @param matrix The matrix, row by row.
     * @return The orientation.
     * @throws IllegalArgumentException If it isn't one of the 24.
     */
    private static Orientation of(int[] matrix) {
        for (Orientation each : ALL) {
            if (Arrays.equals(each.matrix, matrix)) {
                return each;
            }
        }
        throw new IllegalArgumentException("Not a turn of a cube: " + Arrays.toString(matrix));
    }

    /**
     * One by its place in {@link #ALL}.
     *
     * @param index 0 to 23.
     * @return The orientation.
     */
    public static Orientation byIndex(int index) {
        return ALL.get(index);
    }

    /**
     * Quarter turns clockwise about up, seen from above, so 1 takes north to east.
     *
     * @param quarterTurns How many; any whole number.
     * @return The orientation.
     */
    public static Orientation aboutUp(int quarterTurns) {
        return ABOUT_UP[Math.floorMod(quarterTurns, 4)];
    }

    /**
     * The half turn about the front-back line of a block facing north, the z axis: what turns a
     * bottom stair or slab into a top one.
     *
     * @return The orientation.
     */
    public static Orientation upsideDown() {
        return of(new int[] {-1, 0, 0, 0, -1, 0, 0, 0, 1});
    }

    /**
     * The turn that takes north to a face, keeping a block's top up when that face is a side.
     *
     * @param face A face, as in {@link Aim}: {@link Aim#WEST} to {@link Aim#SOUTH}.
     * @return The orientation.
     */
    public static Orientation northTo(int face) {
        return switch (face) {
            case Aim.NORTH -> IDENTITY;
            case Aim.EAST -> aboutUp(1);
            case Aim.SOUTH -> aboutUp(2);
            case Aim.WEST -> aboutUp(3);
            case Aim.UP -> of(QUARTER_ABOUT_EAST);
            case Aim.DOWN -> of(new int[] {1, 0, 0, 0, 0, 1, 0, -1, 0});
            default -> throw new IllegalArgumentException("No face " + face);
        };
    }

    /**
     * The turn that lays something standing along y along an axis instead.
     *
     * @param axis 0 for x, 1 for y, 2 for z.
     * @return The orientation.
     */
    public static Orientation upAlong(int axis) {
        return switch (axis) {
            case 0 -> of(new int[] {0, 1, 0, -1, 0, 0, 0, 0, 1});
            case 1 -> IDENTITY;
            case 2 -> of(new int[] {1, 0, 0, 0, 0, -1, 0, 1, 0});
            default -> throw new IllegalArgumentException("No axis " + axis);
        };
    }

    /**
     * Its place in {@link #ALL}.
     *
     * @return 0 to 23.
     */
    public int index() {
        return index;
    }

    /**
     * This turn, then another.
     *
     * @param after The turn applied after this one.
     * @return The two together.
     */
    public Orientation then(@NonNull Orientation after) {
        return of(multiply(after.matrix, matrix));
    }

    /**
     * One number of the matrix.
     *
     * @param row The out axis, 0 to 2.
     * @param column The in axis, 0 to 2.
     * @return 0, 1 or -1.
     */
    public int get(int row, int column) {
        return matrix[row * 3 + column];
    }

    /**
     * Where a face points once turned.
     *
     * @param face A face, as in {@link Aim}.
     * @return The turned face.
     */
    public int face(int face) {
        final int axis = face / 2;
        final int sign = face % 2 == 0 ? -1 : 1;
        for (int row = 0; row < 3; ++row) {
            final int out = matrix[row * 3 + axis] * sign;
            if (out != 0) {
                return 2 * row + (out < 0 ? 0 : 1);
            }
        }
        throw new IllegalStateException("A turn's matrix lost an axis");
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Orientation orientation && orientation.index == index;
    }

    @Override
    public int hashCode() {
        return index;
    }

    @Override
    public String toString() {
        return "Orientation[" + index + ", " + Arrays.toString(matrix) + "]";
    }
}
