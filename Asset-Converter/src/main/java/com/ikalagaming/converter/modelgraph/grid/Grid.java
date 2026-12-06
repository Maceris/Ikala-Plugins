package com.ikalagaming.converter.modelgraph.grid;

import lombok.NonNull;

import java.math.BigDecimal;

/**
 * The units model geometry is counted in. Recipes write steps of 1/16 m, the grid block art is
 * drawn on. Inside, everything is a whole number of quarter steps (1/64 m), so parts at twice or
 * four times the resolution share one grid with the rest and nothing is ever rounded. Meters appear
 * only when a mesh is written.
 */
public final class Grid {
    /** Units in one recipe step. */
    public static final int UNITS_PER_STEP = 4;

    /** Recipe steps along one side of a cell. */
    public static final int STEPS_PER_CELL = 16;

    /** Units along one side of a cell, which is one meter. */
    public static final int UNITS_PER_CELL = UNITS_PER_STEP * STEPS_PER_CELL;

    /** Units in a meter. */
    public static final int UNITS_PER_METER = UNITS_PER_CELL;

    /** The middle of the origin cell on each axis, which turns and mirrors keep in place. */
    public static final int CELL_MIDDLE = UNITS_PER_CELL / 2;

    /** The finest voxel resolution a part may ask for, as voxels per step. */
    public static final int MAX_RESOLUTION = UNITS_PER_STEP;

    /** Not made. */
    private Grid() {}

    /**
     * Convert recipe steps to units.
     *
     * @param steps A whole number of steps.
     * @return The units.
     */
    public static int steps(int steps) {
        return Math.multiplyExact(steps, UNITS_PER_STEP);
    }

    /**
     * The edge of a voxel at a resolution.
     *
     * @param resolution Voxels per step: 1, 2 or 4.
     * @return The voxel's edge in units.
     * @throws GridException If the resolution is not 1, 2 or 4.
     */
    public static int voxelSize(int resolution) {
        if (resolution != 1 && resolution != 2 && resolution != MAX_RESOLUTION) {
            throw new GridException("resolution " + resolution + " is not 1, 2 or 4");
        }
        return UNITS_PER_STEP / resolution;
    }

    /**
     * Write a length in units as steps, the way a recipe writes it: whole steps plainly, quarter
     * and half steps as decimals.
     *
     * @param units The length in units.
     * @return The text, like {@code 7} or {@code 7.25}.
     */
    public static String format(int units) {
        // A quarter is 0.25, so dividing by the units per step always ends
        return BigDecimal.valueOf(units)
                .divide(BigDecimal.valueOf(UNITS_PER_STEP))
                .stripTrailingZeros()
                .toPlainString();
    }

    /**
     * Write a point in units as steps.
     *
     * @param point The point.
     * @return The text, like {@code [3, 0, 3.5]}.
     */
    public static String format(@NonNull Vec point) {
        return "[" + format(point.x()) + ", " + format(point.y()) + ", " + format(point.z()) + "]";
    }
}
