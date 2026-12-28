package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;

import lombok.NonNull;

/**
 * A box of blocks, inclusive.
 *
 * @param minX The least x.
 * @param minY The least y.
 * @param minZ The least z.
 * @param maxX The greatest x.
 * @param maxY The greatest y.
 * @param maxZ The greatest z.
 */
record Footprint(long minX, long minY, long minZ, long maxX, long maxY, long maxZ) {

    /**
     * An area of columns, for the uses that ignore a box's heights.
     *
     * @param minX The least x.
     * @param minZ The least z.
     * @param maxX The greatest x.
     * @param maxZ The greatest z.
     * @return The area.
     */
    static Footprint area(long minX, long minZ, long maxX, long maxZ) {
        return new Footprint(minX, 0, minZ, maxX, 0, maxZ);
    }

    /**
     * Whether a position is inside.
     *
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @return True if inside.
     */
    boolean contains(long x, long y, long z) {
        return y >= minY && y <= maxY && contains(x, z);
    }

    /**
     * Whether a column is inside, whatever its height.
     *
     * @param x The x.
     * @param z The z.
     * @return True if inside.
     */
    boolean contains(long x, long z) {
        return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
    }

    /**
     * Whether it shares any column with another box, whatever their heights.
     *
     * @param other The other box.
     * @return True if so.
     */
    boolean overlaps(@NonNull Footprint other) {
        return maxX >= other.minX && minX <= other.maxX && maxZ >= other.minZ && minZ <= other.maxZ;
    }

    /**
     * Whether it shares any block with another box.
     *
     * @param other The other box.
     * @return True if so.
     */
    boolean intersects(@NonNull Footprint other) {
        return overlaps(other) && maxY >= other.minY && minY <= other.maxY;
    }

    /**
     * Whether it reaches a chunk.
     *
     * @param pos The chunk.
     * @return True if they overlap.
     */
    boolean reaches(ChunkPos pos) {
        return maxX >= pos.blockX()
                && minX < pos.blockX() + World.CHUNK_SIZE
                && maxY >= pos.blockY()
                && minY < pos.blockY() + World.CHUNK_SIZE
                && maxZ >= pos.blockZ()
                && minZ < pos.blockZ() + World.CHUNK_SIZE;
    }

    /**
     * The box around this one and another.
     *
     * @param other The other box.
     * @return The box.
     */
    Footprint union(@NonNull Footprint other) {
        return new Footprint(
                Math.min(minX, other.minX),
                Math.min(minY, other.minY),
                Math.min(minZ, other.minZ),
                Math.max(maxX, other.maxX),
                Math.max(maxY, other.maxY),
                Math.max(maxZ, other.maxZ));
    }

    /**
     * This box widened across, its heights kept.
     *
     * @param by How far each way, in blocks.
     * @return The box.
     */
    Footprint widened(long by) {
        return new Footprint(minX - by, minY, minZ - by, maxX + by, maxY, maxZ + by);
    }

    /**
     * This box and the room around it that later layers keep clear: a clearance across and above,
     * and one block below.
     *
     * @param clear The clearance, in blocks.
     * @return The box.
     */
    Footprint cleared(int clear) {
        return new Footprint(
                minX - clear, minY - 1, minZ - clear, maxX + clear, maxY + clear, maxZ + clear);
    }
}
