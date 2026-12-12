package com.ikalagaming.graphics.scene;

import lombok.NonNull;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.Arrays;
import javax.annotation.Nullable;

/**
 * A patch of water's surface, as a height field over a grid of square cells: where the water is,
 * how high its surface stands at each cell corner, how deep the bottom lies, and what the water
 * holds. Levels and slopes of game water are just heights; graphics knows nothing of blocks. Placed
 * through {@link com.ikalagaming.graphics.Water}.
 *
 * <p>Corner values run along x first, then z: corner (x, z) is at index {@code z * (cellsX + 1) +
 * x}. Cell (x, z) spans corners x to x + 1 and z to z + 1 and is at index {@code z * cellsX + x}.
 *
 * <p>Immutable: the arrays are copied in, and handed out as copies.
 *
 * @param origin The grid's corner with the smallest x and z, in the world; heights are above its y.
 * @param cellSize How wide each cell is, in meters.
 * @param cellsX How many cells across x, 1 to {@link #MAX_CELLS}.
 * @param cellsZ How many cells across z, 1 to {@link #MAX_CELLS}.
 * @param heights The surface's height above the origin at each corner, (cellsX + 1) * (cellsZ + 1)
 *     of them.
 * @param bottoms The bottom's height above the origin at each corner, the same layout, or null when
 *     unknown; graphics sees the bottom anyway where it is drawn.
 * @param mask Which cells hold water, cellsX * cellsZ of them, or null for every cell.
 * @param body What the water holds.
 * @param flows How fast the water flows at each corner, in meters a second: x then z, two values a
 *     corner, the same layout as the heights, or null for still water. A river's current carries
 *     its waves and ripples downstream.
 * @param spills Whether the water at an edge spills onto lower water beside it that it doesn't
 *     reach, as over a ledge, its side falling all the way down to that water. Without it, a side
 *     stops at the water's own bottom, and only water that reaches its height counts as beside it,
 *     so water stacked on floors above other water stays apart: for water whose falls are water of
 *     their own, such as blocks.
 */
public record WaterTile(
        @NonNull Vector3dc origin,
        float cellSize,
        int cellsX,
        int cellsZ,
        float @NonNull [] heights,
        @Nullable float[] bottoms,
        @Nullable boolean[] mask,
        @NonNull WaterBody body,
        @Nullable float[] flows,
        boolean spills) {

    /** The most cells a tile has along each side. */
    public static final int MAX_CELLS = 64;

    /** How the errors for arrays of the wrong length start. */
    private static final String NEEDS = "A water tile needs ";

    /**
     * Check the sizes and copy the arrays in.
     *
     * @throws IllegalArgumentException If the cell size or counts are out of range, or an array is
     *     the wrong length.
     */
    public WaterTile {
        if (cellSize <= 0 || !Float.isFinite(cellSize)) {
            throw new IllegalArgumentException(
                    "A water tile's cells must have a size, not " + cellSize);
        }
        if (cellsX < 1 || cellsX > MAX_CELLS || cellsZ < 1 || cellsZ > MAX_CELLS) {
            throw new IllegalArgumentException(
                    "A water tile has 1 to "
                            + MAX_CELLS
                            + " cells a side, not "
                            + cellsX
                            + " by "
                            + cellsZ);
        }
        final int corners = (cellsX + 1) * (cellsZ + 1);
        if (heights.length != corners) {
            throw new IllegalArgumentException(NEEDS + corners + " heights, not " + heights.length);
        }
        if (bottoms != null && bottoms.length != corners) {
            throw new IllegalArgumentException(
                    NEEDS + corners + " bottom heights, not " + bottoms.length);
        }
        if (mask != null && mask.length != cellsX * cellsZ) {
            throw new IllegalArgumentException(
                    "A water tile's mask needs " + cellsX * cellsZ + " cells, not " + mask.length);
        }
        if (flows != null && flows.length != 2 * corners) {
            throw new IllegalArgumentException(
                    NEEDS + 2 * corners + " flow values, not " + flows.length);
        }
        origin = new Vector3d(origin);
        heights = heights.clone();
        bottoms = bottoms == null ? null : bottoms.clone();
        mask = mask == null ? null : mask.clone();
        flows = flows == null ? null : flows.clone();
    }

    /**
     * A tile of still water.
     *
     * @param origin The grid's corner with the smallest x and z, in the world.
     * @param cellSize How wide each cell is, in meters.
     * @param cellsX How many cells across x.
     * @param cellsZ How many cells across z.
     * @param heights The surface's height above the origin at each corner.
     * @param bottoms The bottom's height above the origin at each corner, or null.
     * @param mask Which cells hold water, or null for every cell.
     * @param body What the water holds.
     */
    public WaterTile(
            @NonNull Vector3dc origin,
            float cellSize,
            int cellsX,
            int cellsZ,
            float @NonNull [] heights,
            @Nullable float[] bottoms,
            @Nullable boolean[] mask,
            @NonNull WaterBody body) {
        this(origin, cellSize, cellsX, cellsZ, heights, bottoms, mask, body, null, true);
    }

    /**
     * A tile of water that spills over its edges onto lower water beside it.
     *
     * @param origin The grid's corner with the smallest x and z, in the world.
     * @param cellSize How wide each cell is, in meters.
     * @param cellsX How many cells across x.
     * @param cellsZ How many cells across z.
     * @param heights The surface's height above the origin at each corner.
     * @param bottoms The bottom's height above the origin at each corner, or null.
     * @param mask Which cells hold water, or null for every cell.
     * @param body What the water holds.
     * @param flows How fast it flows at each corner, x then z, or null for still water.
     */
    public WaterTile(
            @NonNull Vector3dc origin,
            float cellSize,
            int cellsX,
            int cellsZ,
            float @NonNull [] heights,
            @Nullable float[] bottoms,
            @Nullable boolean[] mask,
            @NonNull WaterBody body,
            @Nullable float[] flows) {
        this(origin, cellSize, cellsX, cellsZ, heights, bottoms, mask, body, flows, true);
    }

    /**
     * The same water, spilling over its edges or not, see {@link #spills()}.
     *
     * @param spillsNow Whether it spills onto lower water beside it that it doesn't reach.
     * @return A changed copy.
     */
    public WaterTile withSpills(boolean spillsNow) {
        return new WaterTile(
                origin, cellSize, cellsX, cellsZ, heights, bottoms, mask, body, flows, spillsNow);
    }

    /**
     * The same water, flowing.
     *
     * @param flowsNow How fast it flows at each corner, x then z, or null for still water.
     * @return A changed copy.
     */
    public WaterTile withFlows(@Nullable float[] flowsNow) {
        return new WaterTile(
                origin, cellSize, cellsX, cellsZ, heights, bottoms, mask, body, flowsNow, spills);
    }

    /**
     * How fast the water flows at a corner, along x or z, without copying the array out.
     *
     * @param x The corner along x.
     * @param z The corner along z.
     * @param alongZ Whether along z, rather than x.
     * @return The speed, in meters a second, 0 for still water.
     */
    public float flowAt(int x, int z, boolean alongZ) {
        return flows == null ? 0 : flows[2 * (z * (cellsX + 1) + x) + (alongZ ? 1 : 0)];
    }

    /**
     * A flat patch of water, every cell full, its surface at one height.
     *
     * @param origin The grid's corner with the smallest x and z, in the world.
     * @param cellSize How wide each cell is, in meters.
     * @param cellsX How many cells across x.
     * @param cellsZ How many cells across z.
     * @param height The surface's height above the origin.
     * @param body What the water holds.
     * @return The tile.
     */
    public static WaterTile flat(
            @NonNull Vector3dc origin,
            float cellSize,
            int cellsX,
            int cellsZ,
            float height,
            @NonNull WaterBody body) {
        final float[] heights = new float[(Math.max(cellsX, 0) + 1) * (Math.max(cellsZ, 0) + 1)];
        Arrays.fill(heights, height);
        return new WaterTile(origin, cellSize, cellsX, cellsZ, heights, null, null, body);
    }

    /**
     * The same water, holding something else.
     *
     * @param body What it holds now.
     * @return A changed copy.
     */
    public WaterTile withBody(@NonNull WaterBody body) {
        return new WaterTile(
                origin, cellSize, cellsX, cellsZ, heights, bottoms, mask, body, flows, spills);
    }

    /**
     * Whether a cell holds water.
     *
     * @param x The cell along x.
     * @param z The cell along z.
     * @return Whether it does.
     */
    public boolean isWater(int x, int z) {
        return mask == null || mask[z * cellsX + x];
    }

    /**
     * The surface's height above the origin at a corner.
     *
     * @param x The corner along x, 0 to cellsX.
     * @param z The corner along z, 0 to cellsZ.
     * @return The height, in meters.
     */
    public float heightAt(int x, int z) {
        return heights[z * (cellsX + 1) + x];
    }

    /**
     * Whether the tile gives the bottom's heights.
     *
     * @return Whether it does.
     */
    public boolean hasBottoms() {
        return bottoms != null;
    }

    /**
     * The bottom's height above the origin at a corner, without copying the array out.
     *
     * @param x The corner along x, 0 to cellsX.
     * @param z The corner along z, 0 to cellsZ.
     * @return The height, in meters, or NaN if the tile doesn't give the bottom.
     */
    public float bottomAt(int x, int z) {
        return bottoms == null ? Float.NaN : bottoms[z * (cellsX + 1) + x];
    }

    /**
     * How many cells hold water.
     *
     * @return The count.
     */
    public int waterCells() {
        if (mask == null) {
            return cellsX * cellsZ;
        }
        int count = 0;
        for (boolean water : mask) {
            if (water) {
                ++count;
            }
        }
        return count;
    }

    @Override
    public float @NonNull [] heights() {
        return heights.clone();
    }

    @Override
    public @Nullable float[] bottoms() {
        return bottoms == null ? null : bottoms.clone();
    }

    @Override
    public @Nullable boolean[] mask() {
        return mask == null ? null : mask.clone();
    }

    @Override
    public @Nullable float[] flows() {
        return flows == null ? null : flows.clone();
    }
}
