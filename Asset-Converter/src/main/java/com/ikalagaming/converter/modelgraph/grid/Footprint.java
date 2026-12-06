package com.ikalagaming.converter.modelgraph.grid;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The cells a model fills, counted from the origin cell toward +x, +y and +z. A chair is 1 x 2 x 1.
 *
 * @param x Cells along x, at least 1.
 * @param y Cells along y, at least 1.
 * @param z Cells along z, at least 1.
 */
public record Footprint(int x, int y, int z) {
    /** One cell, the usual block. */
    public static final Footprint ONE = new Footprint(1, 1, 1);

    /** The order cells are listed in: by y, then z, then x. */
    private static final Comparator<Vec> CELL_ORDER =
            Comparator.comparingInt(Vec::y).thenComparingInt(Vec::z).thenComparingInt(Vec::x);

    /**
     * Check the size.
     *
     * @param x Cells along x, at least 1.
     * @param y Cells along y, at least 1.
     * @param z Cells along z, at least 1.
     * @throws GridException If a count is below 1.
     */
    public Footprint {
        if (x < 1 || y < 1 || z < 1) {
            throw new GridException(
                    "cells [" + x + ", " + y + ", " + z + "] must be at least 1 on every axis");
        }
    }

    /**
     * The space the footprint covers, in units.
     *
     * @return The box from the origin cell's low corner to the far cell's high corner.
     */
    public Box box() {
        return new Box(
                Vec.ZERO,
                new Vec(x * Grid.UNITS_PER_CELL, y * Grid.UNITS_PER_CELL, z * Grid.UNITS_PER_CELL));
    }

    /**
     * Whether a shape's bounds lie inside the footprint.
     *
     * @param bounds The shape's bounds.
     * @return True if inside, touching the outside allowed.
     */
    public boolean contains(@NonNull Bounds bounds) {
        return box().bounds().contains(bounds);
    }

    /**
     * The cells covered once the footprint is placed, by cell position: the origin cell is (0, 0,
     * 0), and a cell may be at negative positions after a turn.
     *
     * @param transform The placement, whose offset is whole cells.
     * @return The cells, by y, then z, then x.
     * @throws GridException If the offset is not whole cells.
     */
    public List<Vec> cells(@NonNull Transform transform) {
        final Vec offset = transform.offset();
        for (int axis = 0; axis < 3; ++axis) {
            if (offset.get(axis) % Grid.UNITS_PER_CELL != 0) {
                throw new GridException(
                        "a footprint can only move by whole cells, not " + Grid.format(offset));
            }
        }
        final List<Vec> cells = new ArrayList<>(x * y * z);
        for (int cy = 0; cy < y; ++cy) {
            for (int cz = 0; cz < z; ++cz) {
                for (int cx = 0; cx < x; ++cx) {
                    final Vec low = new Vec(cx, cy, cz).times(Grid.UNITS_PER_CELL);
                    final Box cell =
                            new Box(
                                    low,
                                    low.plus(
                                            new Vec(
                                                    Grid.UNITS_PER_CELL,
                                                    Grid.UNITS_PER_CELL,
                                                    Grid.UNITS_PER_CELL)));
                    final Vec placed = cell.transformed(transform).from();
                    cells.add(
                            new Vec(
                                    Math.floorDiv(placed.x(), Grid.UNITS_PER_CELL),
                                    Math.floorDiv(placed.y(), Grid.UNITS_PER_CELL),
                                    Math.floorDiv(placed.z(), Grid.UNITS_PER_CELL)));
                }
            }
        }
        cells.sort(CELL_ORDER);
        return cells;
    }

    @Override
    public String toString() {
        return x + " x " + y + " x " + z;
    }
}
