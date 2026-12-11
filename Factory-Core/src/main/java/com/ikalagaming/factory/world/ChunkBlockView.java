package com.ikalagaming.factory.world;

import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.BlockView;

import lombok.NonNull;

import java.util.function.Function;

/**
 * Movement's view of a set of chunks: each block's shape and outline from a {@link BlockShapes}
 * table, and every block of a chunk outside the set full.
 */
public final class ChunkBlockView implements BlockView {

    /** The mask for a block's place within its chunk. */
    private static final int IN_CHUNK = World.CHUNK_SIZE - 1;

    /** The chunks, or null for one that's missing. */
    private final Function<ChunkPos, Chunk> chunks;

    /** Each block's shape. */
    private final BlockShapes shapes;

    /**
     * A view.
     *
     * @param chunks Finds a chunk, or gives null when it is missing.
     * @param shapes Each block's shape, shared between views.
     */
    public ChunkBlockView(@NonNull Function<ChunkPos, Chunk> chunks, @NonNull BlockShapes shapes) {
        this.chunks = chunks;
        this.shapes = shapes;
    }

    @Override
    public BlockShape shape(int x, int y, int z) {
        final Chunk chunk = chunks.apply(ChunkPos.containing(x, y, z));
        if (chunk == null) {
            return BlockShape.FULL;
        }
        return shapes.shape(chunk.getBlock(x & IN_CHUNK, y & IN_CHUNK, z & IN_CHUNK));
    }

    @Override
    public BlockShape outline(int x, int y, int z) {
        final Chunk chunk = chunks.apply(ChunkPos.containing(x, y, z));
        if (chunk == null) {
            return BlockShape.FULL;
        }
        return shapes.outline(chunk.getBlock(x & IN_CHUNK, y & IN_CHUNK, z & IN_CHUNK));
    }

    @Override
    public int climbFaces(int x, int y, int z) {
        final Chunk chunk = chunks.apply(ChunkPos.containing(x, y, z));
        if (chunk == null) {
            return 0;
        }
        return shapes.climbFaces(chunk.getBlock(x & IN_CHUNK, y & IN_CHUNK, z & IN_CHUNK));
    }

    @Override
    public boolean fluid(int x, int y, int z) {
        final Chunk chunk = chunks.apply(ChunkPos.containing(x, y, z));
        return chunk != null
                && shapes.fluid(chunk.getBlock(x & IN_CHUNK, y & IN_CHUNK, z & IN_CHUNK));
    }

    @Override
    public boolean holds(int x, int y, int z) {
        final Chunk chunk = chunks.apply(ChunkPos.containing(x, y, z));
        return chunk == null
                || shapes.holds(chunk.getBlock(x & IN_CHUNK, y & IN_CHUNK, z & IN_CHUNK));
    }
}
