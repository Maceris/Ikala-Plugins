package com.ikalagaming.factory.render;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.graphics.bake.BakeSource;
import com.ikalagaming.graphics.bake.Face;
import com.ikalagaming.graphics.bake.Faces;
import com.ikalagaming.graphics.bake.SectionBaker;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Turns a chunk into what Graphics' sections take: each block's meshes (one per material slot), its
 * packed cell position, how it is turned, and which of its faces neighboring blocks hide. Shared by
 * the game and the Worldgen Lab.
 */
public final class ChunkSections {

    /**
     * One chunk's blocks, as the baker takes them: one placement per part, several in a cell for a
     * block whose model has several material slots.
     *
     * @param blocks Each placement's mesh entry.
     * @param packed Each placement's packed cell position in the chunk.
     * @param rotations Each placement's rotation, one of the baker's cube rotations.
     * @param faceMasks Each placement's faces hidden by its neighbors, after rotation.
     */
    public record Placed(
            BlockMeshes.Entry @NonNull [] blocks,
            int @NonNull [] packed,
            byte @NonNull [] rotations,
            byte @NonNull [] faceMasks) {}

    /**
     * Work out a chunk's blocks by name, each drawn unturned, as the Worldgen Lab draws them.
     *
     * @param chunks Finds a chunk by position, or null if it isn't there.
     * @param meshes The block meshes, by name.
     * @param pos The chunk's position.
     * @param chunk The chunk.
     * @return Its blocks, or null if it has none with a mesh.
     */
    public static Placed place(
            @NonNull Function<ChunkPos, Chunk> chunks,
            @NonNull Map<String, BlockMeshes.Entry> meshes,
            @NonNull ChunkPos pos,
            @NonNull Chunk chunk) {
        final Map<String, BlockMeshes.Drawn> wrapped = new HashMap<>();
        return place(
                chunks,
                block -> {
                    final BlockMeshes.Entry entry = meshes.get(block.getName());
                    return entry == null
                            ? null
                            : wrapped.computeIfAbsent(
                                    block.getName(), name -> BlockMeshes.Drawn.of(entry));
                },
                pos,
                chunk);
    }

    /**
     * Work out a chunk's blocks and which of their faces neighbors hide, looking into neighboring
     * chunks; faces next to chunks that aren't there show.
     *
     * @param chunks Finds a chunk by position, or null if it isn't there.
     * @param drawn How a block is drawn, or null for one that isn't, like air; asked once per block
     *     of a chunk's palette.
     * @param pos The chunk's position.
     * @param chunk The chunk.
     * @return Its blocks, or null if it has none with a mesh.
     */
    public static Placed place(
            @NonNull Function<ChunkPos, Chunk> chunks,
            @NonNull Function<Block, BlockMeshes.Drawn> drawn,
            @NonNull ChunkPos pos,
            @NonNull Chunk chunk) {
        // Chunks hand out their palette's blocks, so each is looked up once
        final Map<Block, BlockMeshes.Drawn> known = new IdentityHashMap<>();
        final Function<Block, BlockMeshes.Drawn> lookup =
                block -> {
                    if (known.containsKey(block)) {
                        return known.get(block);
                    }
                    final BlockMeshes.Drawn found = drawn.apply(block);
                    known.put(block, found);
                    return found;
                };
        List<BlockMeshes.Entry> blocks = new ArrayList<>();
        List<Integer> positions = new ArrayList<>();
        List<Byte> rotations = new ArrayList<>();
        List<Byte> masks = new ArrayList<>();
        BakeSource[] neighbors = new BakeSource[Face.ALL.length];
        final int[] neighborRotations = new int[Face.ALL.length];
        for (int y = 0; y < World.CHUNK_SIZE; ++y) {
            for (int z = 0; z < World.CHUNK_SIZE; ++z) {
                for (int x = 0; x < World.CHUNK_SIZE; ++x) {
                    final BlockMeshes.Drawn block = lookup.apply(chunk.getBlock(x, y, z));
                    if (block == null) {
                        continue;
                    }
                    for (Face face : Face.ALL) {
                        final int[] at = {x, y, z};
                        at[face.getAxis()] += face.getSign();
                        final BlockMeshes.Drawn neighbor = neighbor(chunks, lookup, pos, chunk, at);
                        neighbors[face.ordinal()] = neighbor == null ? null : neighbor.whole();
                        neighborRotations[face.ordinal()] =
                                neighbor == null ? 0 : neighbor.rotation();
                    }
                    final byte mask =
                            (byte)
                                    Faces.hiddenFaces(
                                            block.whole(),
                                            block.rotation(),
                                            neighbors,
                                            neighborRotations);
                    final int packed = SectionBaker.pack(x, y, z);
                    for (BlockMeshes.Entry part : block.parts()) {
                        blocks.add(part);
                        positions.add(packed);
                        rotations.add((byte) block.rotation());
                        masks.add(mask);
                    }
                }
            }
        }
        if (blocks.isEmpty()) {
            return null;
        }
        final int count = blocks.size();
        int[] packed = new int[count];
        byte[] turns = new byte[count];
        byte[] faceMasks = new byte[count];
        for (int i = 0; i < count; ++i) {
            packed[i] = positions.get(i);
            turns[i] = rotations.get(i);
            faceMasks[i] = masks.get(i);
        }
        return new Placed(blocks.toArray(BlockMeshes.Entry[]::new), packed, turns, faceMasks);
    }

    /**
     * The block next to a cell, which may be in a neighboring chunk.
     *
     * @param generated Finds a chunk by position, or null if it isn't there.
     * @param drawn How a block is drawn.
     * @param pos The cell's chunk.
     * @param chunk That chunk.
     * @param at The neighbor's coordinates within the cell's chunk, possibly just outside it.
     * @return How the neighbor is drawn, or null for air or a chunk that isn't there.
     */
    private static BlockMeshes.Drawn neighbor(
            @NonNull Function<ChunkPos, Chunk> generated,
            @NonNull Function<Block, BlockMeshes.Drawn> drawn,
            @NonNull ChunkPos pos,
            @NonNull Chunk chunk,
            int @NonNull [] at) {
        Chunk holder = chunk;
        int[] offset = {0, 0, 0};
        for (int axis = 0; axis < at.length; ++axis) {
            if (at[axis] < 0) {
                offset[axis] = -1;
                at[axis] += World.CHUNK_SIZE;
            } else if (at[axis] >= World.CHUNK_SIZE) {
                offset[axis] = 1;
                at[axis] -= World.CHUNK_SIZE;
            }
        }
        if (offset[0] != 0 || offset[1] != 0 || offset[2] != 0) {
            holder =
                    generated.apply(
                            new ChunkPos(
                                    pos.x() + offset[0], pos.y() + offset[1], pos.z() + offset[2]));
            if (holder == null) {
                return null;
            }
        }
        return drawn.apply(holder.getBlock(at[0], at[1], at[2]));
    }

    /** Private constructor so this class is not instantiated. */
    private ChunkSections() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
