package com.ikalagaming.factory.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.BlockShapes;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.graphics.SurfaceLayer;
import com.ikalagaming.graphics.graph.Material;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

/** Tests for drawing lying snow as surfaces. */
class TestSnowSurfaces {

    private static final Block STONE = new Block("t:stone", null);

    private static final BlockShapes SHAPES = BlockShapes.of(Map.of("t:stone", BlockShape.FULL));

    private final Map<ChunkPos, Chunk> chunks = new HashMap<>();

    private final Material snow = new Material();

    private static Chunk ground(int top) {
        final Chunk chunk = new Chunk(World.AIR, "t:cold");
        for (int y = 0; y <= top; ++y) {
            for (int z = 0; z < World.CHUNK_SIZE; ++z) {
                for (int x = 0; x < World.CHUNK_SIZE; ++x) {
                    chunk.setBlock(x, y, z, STONE);
                }
            }
        }
        return chunk;
    }

    @Test
    void testNoSnowNoLayer() {
        chunks.put(new ChunkPos(0, 0, 0), ground(3));
        assertNull(SnowSurfaces.layer(chunks::get, SHAPES, new ChunkPos(0, 0, 0), snow));
    }

    @Test
    void testSnowOnGround() {
        final Chunk ground = ground(3);
        ground.setSnow(2, 4, 5, 8);
        chunks.put(new ChunkPos(0, 0, 0), ground);
        final Chunk east = ground(3);
        east.setSnow(0, 4, 5, 6);
        chunks.put(new ChunkPos(1, 0, 0), east);
        final SurfaceLayer layer =
                SnowSurfaces.layer(chunks::get, SHAPES, new ChunkPos(0, 0, 0), snow);
        assertNotNull(layer);
        final int column = SurfaceLayer.index(2, 5);
        assertEquals(4 * 16 + 8, layer.tops()[column]);
        assertEquals(8, layer.depths()[column]);
        assertEquals(SurfaceLayer.NONE, layer.tops()[SurfaceLayer.index(3, 5)]);
        // The ring has the neighbor's snow
        assertEquals(4 * 16 + 6, layer.tops()[SurfaceLayer.index(16, 5)]);
        // A neighbor's snow alone makes no layer for this chunk
        assertNull(SnowSurfaces.layer(chunks::get, SHAPES, new ChunkPos(2, 0, 0), snow));
    }

    @Test
    void testSnowInTheChunkAbove() {
        chunks.put(new ChunkPos(0, 0, 0), ground(15));
        final Chunk above = new Chunk(World.AIR, "t:cold");
        above.setSnow(7, 0, 7, 8);
        chunks.put(new ChunkPos(0, 1, 0), above);
        final SurfaceLayer layer =
                SnowSurfaces.layer(chunks::get, SHAPES, new ChunkPos(0, 0, 0), snow);
        assertNotNull(layer);
        // Supported by the section's top block, it stands past the section
        assertEquals(16 * 16 + 8, layer.tops()[SurfaceLayer.index(7, 7)]);
        assertNull(SnowSurfaces.layer(chunks::get, SHAPES, new ChunkPos(0, 1, 0), snow));
    }

    @Test
    void testSnowWithoutSupportNotDrawn() {
        final Chunk ground = ground(3);
        ground.setSnow(2, 9, 5, 8);
        chunks.put(new ChunkPos(0, 0, 0), ground);
        assertNull(SnowSurfaces.layer(chunks::get, SHAPES, new ChunkPos(0, 0, 0), snow));
    }
}
