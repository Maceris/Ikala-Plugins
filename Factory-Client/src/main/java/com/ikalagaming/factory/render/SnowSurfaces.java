package com.ikalagaming.factory.render;

import com.ikalagaming.factory.world.BlockShapes;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.SnowCover;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.graphics.SurfaceLayer;
import com.ikalagaming.graphics.graph.Material;

import lombok.NonNull;

import java.util.function.Function;

/**
 * A chunk's lying snow as the renderer's soft surface layer (see {@link SurfaceLayer}), so it is
 * drawn as deep snow that takes footprints and rises smoothly as it falls. A column's snow belongs
 * to the chunk of the block it lies on, so snow on a chunk's top layer of blocks comes from the
 * position above, in the chunk over it. Where a column has snow on more than one block, as on a
 * roof and the ground under it, the highest is drawn.
 */
public final class SnowSurfaces {

    /** Height steps a meter: snow levels are 1/16 m. */
    public static final float STEPS_PER_METER = Chunk.SNOW_STEPS;

    /** The block whose look snow is drawn with. */
    public static final String SNOW_LOOK = "lotomation:snow";

    /** Not made. */
    private SnowSurfaces() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /**
     * The snow of a chunk's section, with its neighbors' columns around it.
     *
     * @param chunks The loaded chunks, null where not loaded.
     * @param shapes Every block's shape.
     * @param pos The chunk.
     * @param snow The snow's material.
     * @return The layer, or null if none of the chunk's own columns has snow.
     */
    public static SurfaceLayer layer(
            @NonNull Function<ChunkPos, Chunk> chunks,
            @NonNull BlockShapes shapes,
            @NonNull ChunkPos pos,
            @NonNull Material snow) {
        final Chunk own = chunks.apply(pos);
        final Chunk above = chunks.apply(new ChunkPos(pos.x(), pos.y() + 1, pos.z()));
        if (!hasSnow(own) && !hasSnow(above)) {
            return null;
        }
        final int size = World.CHUNK_SIZE;
        SurfaceLayer layer = null;
        boolean any = false;
        for (int z = -1; z <= size; ++z) {
            for (int x = -1; x <= size; ++x) {
                final int chunkX = pos.x() + Math.floorDiv(x, size);
                final int chunkZ = pos.z() + Math.floorDiv(z, size);
                final boolean inside = x >= 0 && x < size && z >= 0 && z < size;
                final Chunk chunk =
                        inside ? own : chunks.apply(new ChunkPos(chunkX, pos.y(), chunkZ));
                final Chunk over =
                        inside ? above : chunks.apply(new ChunkPos(chunkX, pos.y() + 1, chunkZ));
                if (chunk == null) {
                    continue;
                }
                final int localX = Math.floorMod(x, size);
                final int localZ = Math.floorMod(z, size);
                final int found = highestSnow(shapes, chunk, over, localX, localZ);
                if (found < 0) {
                    continue;
                }
                if (layer == null) {
                    layer = SurfaceLayer.empty(STEPS_PER_METER, snow);
                }
                final int y = found >> Byte.SIZE;
                final int level = found & 0xff;
                final int column = SurfaceLayer.index(x, z);
                layer.tops()[column] = (short) ((y + 1) * Chunk.SNOW_STEPS + level);
                layer.depths()[column] = (short) level;
                any |= inside;
            }
        }
        return any ? layer : null;
    }

    /**
     * Whether a chunk holds any snow.
     *
     * @param chunk The chunk, or null.
     * @return True if it is loaded and has some.
     */
    private static boolean hasSnow(Chunk chunk) {
        return chunk != null && chunk.anySnow();
    }

    /**
     * The highest block of a column in a chunk with snow on it.
     *
     * @param shapes Every block's shape.
     * @param chunk The chunk.
     * @param over The chunk above, or null.
     * @param x The column's x in the chunk.
     * @param z The column's z.
     * @return The block's y in the chunk shifted up a byte, with the snow's level in the low byte;
     *     or -1 if no block in the column has snow on it.
     */
    private static int highestSnow(
            @NonNull BlockShapes shapes, @NonNull Chunk chunk, Chunk over, int x, int z) {
        final int top = World.CHUNK_SIZE - 1;
        for (int y = top; y >= 0; --y) {
            final Chunk lyingIn = y < top ? chunk : over;
            if (lyingIn == null) {
                continue;
            }
            final int lyingY = y < top ? y + 1 : 0;
            final int level = lyingIn.getSnow(x, lyingY, z);
            if (level > 0
                    && SnowCover.holds(shapes, chunk.getBlock(x, y, z))
                    && SnowCover.liesIn(shapes, lyingIn.getBlock(x, lyingY, z))) {
                return (y << Byte.SIZE) | level;
            }
        }
        return -1;
    }
}
