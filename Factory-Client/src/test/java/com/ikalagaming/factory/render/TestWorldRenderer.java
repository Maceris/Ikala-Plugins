package com.ikalagaming.factory.render;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import java.util.List;
import java.util.Map;
import java.util.Random;

/** Tests for which chunks {@link WorldRenderer} draws again. */
class TestWorldRenderer {

    /** A block. */
    private static final Block STONE = new Block("t:stone", null);

    /** Its shape. */
    private static final BlockShapes SHAPES = BlockShapes.of(Map.of("t:stone", BlockShape.FULL));

    /** Where the changed chunk is. */
    private static final ChunkPos MIDDLE = new ChunkPos(0, 0, 0);

    /** The snow's material. */
    private static final Material SNOW = new Material();

    /** The neighbors, in the order of the bits. */
    private static final List<ChunkPos> NEIGHBORS =
            List.of(
                    new ChunkPos(1, 0, 0),
                    new ChunkPos(-1, 0, 0),
                    new ChunkPos(0, 1, 0),
                    new ChunkPos(0, -1, 0),
                    new ChunkPos(0, 0, 1),
                    new ChunkPos(0, 0, -1));

    /** Changes touch the neighbors they are next to, and no change touches nothing. */
    @Test
    void testSides() {
        final Chunk before = new Chunk(World.AIR, "t:plains");
        assertEquals(0, WorldRenderer.changes(before, before.copy()));
        final Chunk inside = before.copy();
        inside.setBlock(5, 1, 14, STONE);
        assertEquals(WorldRenderer.CHANGED, WorldRenderer.changes(before, inside));
        final Chunk corner = before.copy();
        corner.setBlock(15, 0, 0, STONE);
        assertEquals(
                WorldRenderer.CHANGED | 1 | 1 << 3 | 1 << 5, WorldRenderer.changes(before, corner));
        final Chunk snowy = before.copy();
        snowy.setSnow(0, 15, 15, 3);
        assertEquals(
                WorldRenderer.CHANGED | 1 << 1 | 1 << 2 | 1 << 4,
                WorldRenderer.changes(before, snowy));
    }

    /** A neighbor that isn't touched by a change is drawn just as before, with its snow. */
    @Test
    void testUntouchedNeighborsAreTheSame() {
        final Random random = new Random(4);
        final Map<ChunkPos, Chunk> chunks = new HashMap<>();
        for (int y = -1; y <= 1; ++y) {
            for (int z = -1; z <= 1; ++z) {
                for (int x = -1; x <= 1; ++x) {
                    chunks.put(new ChunkPos(x, y, z), scattered(random));
                }
            }
        }
        for (int round = 0; round < 60; ++round) {
            final Chunk before = chunks.get(MIDDLE);
            final Chunk after = before.copy();
            final int x = random.nextInt(World.CHUNK_SIZE);
            final int y = random.nextInt(World.CHUNK_SIZE);
            final int z = random.nextInt(World.CHUNK_SIZE);
            if (random.nextBoolean()) {
                after.setBlock(x, y, z, random.nextBoolean() ? STONE : World.AIR);
            } else {
                after.setSnow(x, y, z, random.nextInt(Chunk.SNOW_STEPS + 1));
            }
            final int changes = WorldRenderer.changes(before, after);
            for (int i = 0; i < NEIGHBORS.size(); ++i) {
                if ((changes & 1 << i) != 0) {
                    continue;
                }
                final ChunkPos pos = NEIGHBORS.get(i);
                chunks.put(MIDDLE, before);
                final ChunkSections.Placed placed = place(chunks, pos);
                final SurfaceLayer snow = SnowSurfaces.layer(chunks::get, SHAPES, pos, SNOW);
                chunks.put(MIDDLE, after);
                final ChunkSections.Placed placedAfter = place(chunks, pos);
                final SurfaceLayer snowAfter = SnowSurfaces.layer(chunks::get, SHAPES, pos, SNOW);
                assertArrayEquals(placed.packed(), placedAfter.packed());
                assertArrayEquals(placed.faceMasks(), placedAfter.faceMasks());
                assertTrue(snow != null && snowAfter != null);
                assertArrayEquals(snow.tops(), snowAfter.tops());
                assertArrayEquals(snow.depths(), snowAfter.depths());
            }
            chunks.put(MIDDLE, after);
        }
    }

    /**
     * A chunk of scattered stone and snow.
     *
     * @param random Where it comes from.
     * @return The chunk.
     */
    private static Chunk scattered(Random random) {
        final Chunk chunk = new Chunk(World.AIR, "t:plains");
        for (int i = 0; i < World.CHUNK_VOLUME; ++i) {
            final int x = i % World.CHUNK_SIZE;
            final int y = i / World.CHUNK_SIZE / World.CHUNK_SIZE;
            final int z = i / World.CHUNK_SIZE % World.CHUNK_SIZE;
            if (random.nextInt(3) == 0) {
                chunk.setBlock(x, y, z, STONE);
            } else if (random.nextInt(3) == 0) {
                chunk.setSnow(x, y, z, 1 + random.nextInt(Chunk.SNOW_STEPS));
            }
        }
        return chunk;
    }

    /**
     * Work out what a chunk draws.
     *
     * @param chunks The chunks.
     * @param pos Which.
     * @return Its blocks.
     */
    private static ChunkSections.Placed place(Map<ChunkPos, Chunk> chunks, ChunkPos pos) {
        return ChunkSections.place(
                chunks::get, Map.of("t:stone", TestChunkSections.box(1)), pos, chunks.get(pos));
    }
}
