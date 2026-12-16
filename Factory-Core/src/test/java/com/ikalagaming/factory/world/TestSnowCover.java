package com.ikalagaming.factory.world;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.sim.BlockShape;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Tests for where snow lies and how it builds up. */
class TestSnowCover {

    private static final Block STONE = new Block("t:stone", null);
    private static final Block TUFT = new Block("t:tuft", null);
    private static final Block SLAB = new Block("t:slab", null);

    private static final BlockShapes SHAPES =
            BlockShapes.of(
                    Map.of(
                            "t:stone",
                            BlockShape.FULL,
                            "t:tuft",
                            BlockShape.EMPTY,
                            "t:slab",
                            BlockShape.of(0, 0, 0, 16, 8, 16)));

    private static final Weather.Climates COLD = new Weather.Climates(Set.of("t:cold"), Set.of());

    /** An empty sky chunk. */
    private static Chunk sky() {
        return new Chunk(World.AIR, "t:cold");
    }

    /** A chunk with ground up to and including a height. */
    private static Chunk ground(int top) {
        final Chunk chunk = sky();
        for (int y = 0; y <= top; ++y) {
            for (int z = 0; z < 16; ++z) {
                for (int x = 0; x < 16; ++x) {
                    chunk.setBlock(x, y, z, STONE);
                }
            }
        }
        return chunk;
    }

    @Test
    void testClasses() {
        assertTrue(SnowCover.holds(SHAPES, STONE));
        assertFalse(SnowCover.holds(SHAPES, SLAB));
        assertFalse(SnowCover.holds(SHAPES, World.AIR));
        assertTrue(SnowCover.liesIn(SHAPES, World.AIR));
        assertTrue(SnowCover.liesIn(SHAPES, TUFT));
        assertFalse(SnowCover.liesIn(SHAPES, STONE));
    }

    @Test
    void testLiesOnGroundUnderOpenSky() {
        final Chunk ground = ground(5);
        ground.setBlock(3, 6, 3, TUFT);
        ground.setBlock(4, 5, 4, SLAB);
        final boolean[][] lying = SnowCover.lying(SHAPES, List.of(sky(), ground));
        assertTrue(lying[1][Chunk.index(0, 6, 0)]);
        assertFalse(lying[1][Chunk.index(0, 7, 0)]);
        // Around a tuft
        assertTrue(lying[1][Chunk.index(3, 6, 3)]);
        // Not on a slab
        assertFalse(lying[1][Chunk.index(4, 6, 4)]);
        assertFalse(lying[1][Chunk.index(4, 5, 4)]);
        for (boolean any : lying[0]) {
            assertFalse(any);
        }
    }

    @Test
    void testLiesInTheChunkAboveTheTopBlock() {
        final boolean[][] lying = SnowCover.lying(SHAPES, List.of(sky(), ground(15)));
        assertTrue(lying[0][Chunk.index(2, 0, 2)]);
        assertFalse(lying[1][Chunk.index(2, 15, 2)]);
    }

    @Test
    void testRoofShelters() {
        final Chunk roofed = sky();
        roofed.setBlock(1, 10, 1, STONE);
        final boolean[][] lying = SnowCover.lying(SHAPES, List.of(sky(), roofed, ground(15)));
        // On the roof, not under it
        assertTrue(lying[1][Chunk.index(1, 11, 1)]);
        assertFalse(lying[1][Chunk.index(1, 0, 1)]);
        assertTrue(lying[1][Chunk.index(2, 0, 2)]);
    }

    @Test
    void testUnknownSkyHoldsNone() {
        // The highest loaded chunk is ground, so the sky over it isn't known
        final boolean[][] lying = SnowCover.lying(SHAPES, List.of(ground(15), ground(3)));
        for (boolean[] chunk : lying) {
            for (boolean any : chunk) {
                assertFalse(any);
            }
        }
        assertFalse(SnowCover.canSettle(SHAPES, List.of(ground(3)), 0));
        assertTrue(SnowCover.canSettle(SHAPES, List.of(sky()), 0));
        assertTrue(SnowCover.canSettle(SHAPES, List.of(ground(3), ground(3)), 1));
    }

    @Test
    void testSettlesRisesAndClears() {
        final Chunk ground = ground(5);
        final boolean[][] lying = SnowCover.lying(SHAPES, List.of(sky(), ground));
        // Nothing to do for a chunk never worked out that may not settle and no snow falling
        assertNull(SnowCover.updated(ground, lying[1], COLD, false, false));
        final byte[] settled = SnowCover.updated(ground, lying[1], COLD, true, false);
        assertEquals(SnowCover.NATURAL_DEPTH, settled[Chunk.index(7, 6, 7)]);
        assertEquals(0, settled[Chunk.index(7, 7, 7)]);
        ground.setSnowLevels(settled);
        // Settled once only, and at its natural depth it rises no more
        assertNull(SnowCover.updated(ground, lying[1], COLD, true, true));
        // Shallower snow rises a step
        ground.setSnow(7, 6, 7, 3);
        final byte[] risen = SnowCover.updated(ground, lying[1], COLD, true, true);
        assertEquals(4, risen[Chunk.index(7, 6, 7)]);
        // Snow where it can't lie goes
        ground.setSnowLevels(settled);
        ground.setSnow(7, 9, 7, 5);
        final byte[] cleared = SnowCover.updated(ground, lying[1], COLD, false, false);
        assertEquals(0, cleared[Chunk.index(7, 9, 7)]);
        assertEquals(SnowCover.NATURAL_DEPTH, cleared[Chunk.index(7, 6, 7)]);
    }

    @Test
    void testOnlyInTheCold() {
        final Chunk warm = ground(5);
        for (int x = 0; x < Chunk.BIOME_CELLS; ++x) {
            for (int y = 0; y < Chunk.BIOME_CELLS; ++y) {
                for (int z = 0; z < Chunk.BIOME_CELLS; ++z) {
                    warm.setBiomeCell(x, y, z, "t:warm");
                }
            }
        }
        final boolean[][] lying = SnowCover.lying(SHAPES, List.of(sky(), warm));
        final byte[] levels = SnowCover.updated(warm, lying[1], COLD, true, true);
        assertArrayEquals(new byte[World.CHUNK_VOLUME], levels);
    }
}
