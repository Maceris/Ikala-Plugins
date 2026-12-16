package com.ikalagaming.factory.client;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The chunks the server has sent this client, which the renderer draws. Main thread only: the
 * client's session applies the server's requests there.
 */
public final class ClientWorld {

    /** Told when chunks arrive and go, such as the renderer. */
    public interface Listener {
        /**
         * A chunk arrived, or replaced the one there.
         *
         * @param pos Where it is.
         * @param chunk The chunk.
         */
        void chunkAdded(@NonNull ChunkPos pos, @NonNull Chunk chunk);

        /**
         * A chunk was dropped.
         *
         * @param pos Where it was.
         */
        void chunkRemoved(@NonNull ChunkPos pos);
    }

    /** The chunks, by position. */
    private final Map<ChunkPos, Chunk> chunks = new HashMap<>();

    /** Told about changes. */
    private final List<Listener> listeners = new ArrayList<>();

    /**
     * Add a listener, which is told about chunks from now on.
     *
     * @param listener The listener.
     */
    public void addListener(@NonNull Listener listener) {
        listeners.add(listener);
    }

    /**
     * Remove a listener.
     *
     * @param listener The listener.
     */
    public void removeListener(@NonNull Listener listener) {
        listeners.remove(listener);
    }

    /**
     * The block at a position, if its chunk is here.
     *
     * @param x Its x.
     * @param y Its y.
     * @param z Its z.
     * @return The block's name, or null if its chunk isn't here.
     */
    public String blockName(long x, long y, long z) {
        final Block block = block(x, y, z);
        return block == null ? null : block.getName();
    }

    /**
     * The block at a position, with its state, if its chunk is here.
     *
     * @param x Its x.
     * @param y Its y.
     * @param z Its z.
     * @return The block, or null if its chunk isn't here.
     */
    public Block block(long x, long y, long z) {
        final Chunk chunk = chunks.get(ChunkPos.containing(x, y, z));
        return chunk == null
                ? null
                : chunk.getBlock(
                        Math.floorMod(x, World.CHUNK_SIZE),
                        Math.floorMod(y, World.CHUNK_SIZE),
                        Math.floorMod(z, World.CHUNK_SIZE));
    }

    /**
     * The biome at a position, if its chunk is here.
     *
     * @param x Its x.
     * @param y Its y.
     * @param z Its z.
     * @return The biome's ID, or null if its chunk isn't here.
     */
    public String biome(long x, long y, long z) {
        final Chunk chunk = chunks.get(ChunkPos.containing(x, y, z));
        return chunk == null
                ? null
                : chunk.getBiome(
                        Math.floorMod(x, World.CHUNK_SIZE),
                        Math.floorMod(y, World.CHUNK_SIZE),
                        Math.floorMod(z, World.CHUNK_SIZE));
    }

    /**
     * How much snow lies in a position, if its chunk is here.
     *
     * @param x Its x.
     * @param y Its y.
     * @param z Its z.
     * @return The level in 1/16 m steps; 0 for none or if its chunk isn't here.
     */
    public int snow(long x, long y, long z) {
        final Chunk chunk = chunks.get(ChunkPos.containing(x, y, z));
        return chunk == null
                ? 0
                : chunk.getSnow(
                        Math.floorMod(x, World.CHUNK_SIZE),
                        Math.floorMod(y, World.CHUNK_SIZE),
                        Math.floorMod(z, World.CHUNK_SIZE));
    }

    /**
     * A chunk, if the client has it.
     *
     * @param pos Where it is.
     * @return The chunk, or empty.
     */
    public Optional<Chunk> chunk(@NonNull ChunkPos pos) {
        return Optional.ofNullable(chunks.get(pos));
    }

    /**
     * Every chunk the client has.
     *
     * @return The chunks, by position; not to be changed.
     */
    public Map<ChunkPos, Chunk> chunks() {
        return Collections.unmodifiableMap(chunks);
    }

    /**
     * How many chunks the client has.
     *
     * @return The count.
     */
    public int size() {
        return chunks.size();
    }

    /**
     * Store a chunk the server sent.
     *
     * @param pos Where it is.
     * @param chunk The chunk.
     */
    void put(@NonNull ChunkPos pos, @NonNull Chunk chunk) {
        chunks.put(pos, chunk);
        for (Listener listener : List.copyOf(listeners)) {
            listener.chunkAdded(pos, chunk);
        }
    }

    /**
     * Drop a chunk.
     *
     * @param pos Where it is.
     */
    void remove(@NonNull ChunkPos pos) {
        if (chunks.remove(pos) != null) {
            for (Listener listener : List.copyOf(listeners)) {
                listener.chunkRemoved(pos);
            }
        }
    }

    /** Drop every chunk, as when leaving the world. */
    void clear() {
        for (ChunkPos pos : List.copyOf(chunks.keySet())) {
            remove(pos);
        }
    }
}
