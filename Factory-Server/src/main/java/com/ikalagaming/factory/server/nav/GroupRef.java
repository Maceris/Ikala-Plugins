package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;

/**
 * A group at a level of the hierarchy, from level 2 up: its box and its number in the box. A level
 * 2 box is a chunk, and a box at level k is 2^(k-2) chunks along each side, so box coordinates are
 * chunk coordinates shifted right by k - 2.
 *
 * @param level The level, 2 or more.
 * @param x The box's x.
 * @param y The box's y.
 * @param z The box's z.
 * @param id The group's number in its box.
 */
public record GroupRef(int level, int x, int y, int z, int id) {

    /** The level chunks are boxes at. */
    public static final int CHUNK_LEVEL = 2;

    /**
     * How many chunks along a side a box at a level is.
     *
     * @param level The level, 2 or more.
     * @return The chunks.
     */
    public static int chunksAcross(int level) {
        return 1 << (level - CHUNK_LEVEL);
    }

    /**
     * How many blocks along a side a box at a level is.
     *
     * @param level The level, 2 or more.
     * @return The blocks.
     */
    public static int blocksAcross(int level) {
        return chunksAcross(level) * World.CHUNK_SIZE;
    }

    /**
     * How far right a cell coordinate shifts to give its box's at a level.
     *
     * @param level The level, 2 or more.
     * @return The shift.
     */
    public static int cellShift(int level) {
        return World.CHUNK_SHIFT + level - CHUNK_LEVEL;
    }

    /**
     * Whether a cell is inside this group's box.
     *
     * @param cellX The cell's x.
     * @param cellY The cell's y.
     * @param cellZ The cell's z.
     * @return True if it is.
     */
    public boolean boxHolds(int cellX, int cellY, int cellZ) {
        final int shift = cellShift(level);
        return cellX >> shift == x && cellY >> shift == y && cellZ >> shift == z;
    }

    /**
     * Whether a cell is inside this group's box grown by a margin on every side.
     *
     * @param cellX The cell's x.
     * @param cellY The cell's y.
     * @param cellZ The cell's z.
     * @param margin How many blocks the box grows by on each side.
     * @return True if it is.
     */
    public boolean boxHolds(int cellX, int cellY, int cellZ, int margin) {
        final int shift = cellShift(level);
        final int width = 1 << shift;
        return within(cellX, x << shift, width, margin)
                && within(cellY, y << shift, width, margin)
                && within(cellZ, z << shift, width, margin);
    }

    /**
     * Whether a coordinate is in a span grown by a margin.
     *
     * @param value The coordinate.
     * @param low The span's lowest.
     * @param width The span's width.
     * @param margin How much it grows by at each end.
     * @return True if it is.
     */
    private static boolean within(int value, int low, int width, int margin) {
        return value >= low - margin && value < low + width + margin;
    }

    /**
     * The chunk a level 2 group is in.
     *
     * @return The chunk.
     */
    public ChunkPos chunk() {
        return new ChunkPos(x, y, z);
    }
}
