package com.ikalagaming.factory.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import com.ikalagaming.factory.sim.Orientation;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.graphics.MeshHandle;
import com.ikalagaming.graphics.MeshKind;
import com.ikalagaming.graphics.bake.BakeSource;
import com.ikalagaming.graphics.bake.CubeRotations;
import com.ikalagaming.graphics.bake.Face;
import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.graph.MeshData;

import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Tests for turning chunks into section placements, with turned and many-part blocks. */
class TestChunkSections {

    /** The unit box's minimum corner. */
    private static final Vector3f BOX_MIN = new Vector3f(0, 0, 0);

    /** The unit box's maximum corner. */
    private static final Vector3f BOX_MAX = new Vector3f(1, 1, 1);

    /** The full block. */
    private static final String STONE = "t:stone";

    /** The block with a bottom half and two parts. */
    private static final String SLAB = "t:slab";

    /**
     * An entry for a box, as the game registers it, without a GPU.
     *
     * @param top The box's top.
     * @return The entry.
     */
    private static BlockMeshes.Entry box(float top) {
        final Material material = new Material();
        final MeshData mesh =
                com.ikalagaming.graphics.benchmark.BlockMeshes.box(
                        new float[] {0, 0, 0}, new float[] {1, top, 1}, material);
        return new BlockMeshes.Entry(
                new MeshHandle(0, 0, 0, 0, BOX_MIN, BOX_MAX, MeshKind.STANDARD),
                BakeSource.derive(mesh, BOX_MIN, BOX_MAX),
                material,
                mesh);
    }

    /**
     * Place stone with a two-part slab on top, the slab turned one way.
     *
     * @param turn How the slab is turned.
     * @return The placements.
     */
    private static ChunkSections.Placed stoneUnderSlab(Orientation turn) {
        final BlockMeshes.Entry stone = box(1);
        final BlockMeshes.Entry half = box(0.5f);
        final BlockMeshes.Entry other = box(0.5f);
        final BlockMeshes.Drawn slab =
                new BlockMeshes.Drawn(
                        new BlockMeshes.Entry[] {half, other},
                        half.source(),
                        BlockMeshes.rotationOf(turn));
        final Map<String, BlockMeshes.Drawn> drawn =
                Map.of(STONE, BlockMeshes.Drawn.of(stone), SLAB, slab);
        final Chunk chunk = new Chunk(World.AIR, "t:plain");
        chunk.setBlock(0, 0, 0, new Block(STONE, null));
        chunk.setBlock(0, 1, 0, new Block(SLAB, null));
        return ChunkSections.place(
                pos -> null, block -> drawn.get(block.getName()), new ChunkPos(0, 0, 0), chunk);
    }

    /** Each part of a block is its own placement in the same cell, turned as the block is. */
    @Test
    void testPartsShareTheCellAndTurn() {
        final Orientation turn = Orientation.upsideDown();
        final ChunkSections.Placed placed = stoneUnderSlab(turn);
        assertEquals(3, placed.blocks().length);
        assertEquals(placed.packed()[1], placed.packed()[2]);
        assertNotEquals(placed.packed()[0], placed.packed()[1]);
        assertEquals(CubeRotations.IDENTITY, placed.rotations()[0]);
        assertEquals(BlockMeshes.rotationOf(turn), placed.rotations()[1]);
        assertEquals(BlockMeshes.rotationOf(turn), placed.rotations()[2]);
        assertEquals(placed.faceMasks()[1], placed.faceMasks()[2]);
    }

    /** A bottom slab hides the top of the block under it; turned upside down, it doesn't. */
    @Test
    void testTurnedNeighborsHide() {
        final int top = Face.POS_Y.bit();
        assertEquals(top, stoneUnderSlab(Orientation.IDENTITY).faceMasks()[0] & top);
        assertEquals(0, stoneUnderSlab(Orientation.upsideDown()).faceMasks()[0] & top);
        final int bottom = Face.NEG_Y.bit();
        assertEquals(bottom, stoneUnderSlab(Orientation.IDENTITY).faceMasks()[1] & bottom);
        assertEquals(0, stoneUnderSlab(Orientation.upsideDown()).faceMasks()[1] & bottom);
    }

    /** Every orientation has its own baker rotation, of the same matrix. */
    @Test
    void testRotations() {
        final Set<Integer> seen = new HashSet<>();
        for (Orientation turn : Orientation.ALL) {
            final int rotation = BlockMeshes.rotationOf(turn);
            seen.add(rotation);
            for (int row = 0; row < 3; ++row) {
                for (int column = 0; column < 3; ++column) {
                    assertEquals(
                            turn.get(row, column), CubeRotations.element(rotation, row, column));
                }
            }
        }
        assertEquals(CubeRotations.COUNT, seen.size());
        assertEquals(CubeRotations.IDENTITY, BlockMeshes.rotationOf(Orientation.IDENTITY));
    }
}
