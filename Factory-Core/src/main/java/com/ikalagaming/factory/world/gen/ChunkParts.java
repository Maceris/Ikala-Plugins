package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.util.IntArrayList;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Something's blocks being laid out, sorted by the chunks they are in: a building, a lane or a
 * stretch of road. Within a chunk they keep the order they were added in, so where two are in the
 * same place, the later one wins.
 */
final class ChunkParts {

    /**
     * The blocks in one chunk.
     *
     * @param indices Each block's index in the chunk.
     * @param blocks The blocks, air included.
     */
    record Part(int[] indices, Block[] blocks) {

        /**
         * Write the blocks into their chunk.
         *
         * @param chunk The chunk.
         */
        void stamp(@NonNull Chunk chunk) {
            final int size = World.CHUNK_SIZE;
            for (int i = 0; i < indices.length; ++i) {
                final int index = indices[i];
                chunk.setBlock(index % size, index / (size * size), index / size % size, blocks[i]);
            }
        }
    }

    /**
     * The blocks added to one chunk so far.
     *
     * @param indices Each block's index in the chunk.
     * @param blocks The blocks.
     */
    private record Growing(IntArrayList indices, List<Block> blocks) {

        /** Nothing yet. */
        Growing() {
            this(new IntArrayList(), new ArrayList<>());
        }
    }

    /** What each chunk has so far. */
    private final Map<ChunkPos, Growing> chunks = new HashMap<>();

    /**
     * Add a block.
     *
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @param block The block.
     */
    void add(long x, long y, long z, @NonNull Block block) {
        final int mask = World.CHUNK_SIZE - 1;
        final Growing chunk =
                chunks.computeIfAbsent(ChunkPos.containing(x, y, z), p -> new Growing());
        chunk.indices().addInt(Chunk.index((int) x & mask, (int) y & mask, (int) z & mask));
        chunk.blocks().add(block);
    }

    /**
     * What was added.
     *
     * @return The blocks in each chunk that has any.
     */
    Map<ChunkPos, Part> build() {
        final Map<ChunkPos, Part> out = new HashMap<>();
        chunks.forEach(
                (pos, chunk) ->
                        out.put(
                                pos,
                                new Part(
                                        chunk.indices().toIntArray(),
                                        chunk.blocks().toArray(new Block[0]))));
        return out;
    }
}
