package com.ikalagaming.factory.server.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.sim.Aim;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.Medium;
import com.ikalagaming.factory.world.SizeClass;
import com.ikalagaming.factory.world.World;

import org.junit.jupiter.api.Test;

import java.util.Map;

/** Tests for finding standing places and how big a body fits at each. */
class TestNavBuilder {

    /** Each class's box holds the box of the class before it, so clearances nest. */
    @Test
    void testClassesNest() {
        for (int i = 1; i < SizeClass.values().length; ++i) {
            final SizeClass smaller = SizeClass.of(i - 1);
            final SizeClass larger = SizeClass.of(i);
            assertTrue(larger.low() <= smaller.low(), larger.name());
            assertTrue(larger.high() >= smaller.high(), larger.name());
            assertTrue(larger.height() >= smaller.height(), larger.name());
        }
        // A box reaches one cell down, two up along x and z, and four above its cell
        assertEquals(1, NavBuilder.REACH_LOW);
        assertEquals(2, NavBuilder.REACH_HIGH);
        assertEquals(4, NavBuilder.REACH_UP);
    }

    /** On a floor under open sky, everything fits, and only the cells on the floor are places. */
    @Test
    void testFlat() {
        final NavChunk nav = NavFixtures.build(NavFixtures.world("flat.txt"));
        assertEquals(25, nav.placeCount());
        assertTrue(nav.isPlace(2, 1, 2));
        assertEquals(0, nav.floor(2, 1, 2));
        assertEquals(SizeClass.GARGANTUAN, nav.clearance(2, 1, 2));
        assertFalse(nav.isPlace(2, 0, 2));
        assertFalse(nav.isPlace(2, 2, 2));
        assertEquals(-1, nav.floor(2, 2, 2));
        assertNull(nav.clearance(2, 2, 2));
        assertEquals(NavFixtures.BLOCKS.cell(NavFixtures.STONE), nav.cell(2, 0, 2));
        assertEquals(NavCell.AIR, nav.cell(2, 1, 2));
    }

    /** Slabs are stood on halfway up, stairs on top, water is waded and cobwebs walked through. */
    @Test
    void testShapes() {
        final NavChunk nav = NavFixtures.build(NavFixtures.world("shapes.txt"));
        // On the slab
        assertEquals(8, nav.floor(1, 1, 1));
        assertFalse(nav.isPlace(1, 2, 1));
        // On top of the stairs, not in them
        assertFalse(nav.isPlace(3, 1, 1));
        assertEquals(0, nav.floor(3, 2, 1));
        // In the water and the cobweb, on the floor
        assertEquals(0, nav.floor(5, 1, 1));
        assertEquals(Medium.FLUID, nav.cell(5, 1, 1).medium());
        assertEquals(0, nav.floor(5, 1, 3));
        assertEquals(Medium.THICK, nav.cell(5, 1, 3).medium());
    }

    /**
     * A ladder's board doesn't make its cell a wall: a person stands at the foot of a ladder,
     * nothing stands on its top, and the climbable face turns with the ladder.
     */
    @Test
    void testLadders() {
        final NavChunk nav = NavFixtures.build(NavFixtures.world("ladders.txt"));
        // At the foot of the north-facing ladder, and nowhere up it
        assertEquals(0, nav.floor(2, 1, 3));
        assertTrue(nav.clearance(2, 1, 3).ordinal() >= SizeClass.MEDIUM.ordinal());
        assertFalse(nav.isPlace(2, 2, 3));
        assertFalse(nav.isPlace(2, 3, 3));
        // On the wall's top, but not on the ladder's
        assertTrue(nav.isPlace(2, 4, 2));
        assertFalse(nav.isPlace(2, 4, 3));
        // The faces they are climbed by
        assertEquals(1 << Aim.NORTH, nav.cell(2, 2, 3).climbFaces());
        assertEquals(1 << Aim.WEST, nav.cell(9, 2, 3).climbFaces());
        assertEquals(BlockShape.Kind.OPEN, nav.cell(9, 2, 3).kind());
        assertEquals(0, nav.floor(9, 1, 3));
        assertTrue(nav.clearance(9, 1, 3).ordinal() >= SizeClass.MEDIUM.ordinal());
    }

    /** Only thin boxes against a climbable face are boards; anything else stays. */
    @Test
    void testBoards() {
        final int north = 1 << Aim.NORTH;
        final BlockShape board = BlockShape.of(0, 0, 0, 16, 16, NavCell.BOARD_DEPTH);
        assertEquals(BlockShape.EMPTY, NavCell.withoutBoards(board, north));
        // Not climbed, or climbed by another face
        assertEquals(board, NavCell.withoutBoards(board, 0));
        assertEquals(board, NavCell.withoutBoards(board, 1 << Aim.SOUTH));
        // Too deep
        final BlockShape deep = BlockShape.of(0, 0, 0, 16, 16, NavCell.BOARD_DEPTH + 1);
        assertEquals(deep, NavCell.withoutBoards(deep, north));
        // A board and a slab: the slab stays
        final BlockShape both = BlockShape.of(0, 0, 0, 16, 16, 2, 0, 0, 0, 16, 8, 16);
        final BlockShape left = NavCell.withoutBoards(both, north);
        assertEquals(1, left.boxCount());
        assertEquals(8, left.get(0, BlockShape.MAX_Y));
    }

    /**
     * Ceilings limit the classes that fit, to the 1/16 m, and wide bodies stand to the high side.
     */
    @Test
    void testCeilingsAndWidths() {
        final NavChunk nav = NavFixtures.build(NavFixtures.world("ceilings.txt"));
        // A ceiling two blocks up: two blocks tall fits, three doesn't
        assertEquals(SizeClass.LARGE, nav.clearance(2, 1, 2));
        // One block up
        assertEquals(SizeClass.SMALL, nav.clearance(8, 1, 2));
        // Under an upper slab, half a block of room
        assertEquals(0, nav.floor(14, 1, 2));
        assertEquals(SizeClass.TINY, nav.clearance(14, 1, 2));
        // On a slab, a ceiling 1/16 too low for two blocks of room, and one just high enough
        assertEquals(SizeClass.SMALL, nav.clearance(2, 1, 8));
        assertEquals(SizeClass.LARGE, nav.clearance(8, 1, 8));
        // A corridor two wide: a large body fits from its low cell, reaching into the high one
        assertEquals(SizeClass.LARGE, nav.clearance(2, 1, 14));
        assertEquals(SizeClass.MEDIUM, nav.clearance(3, 1, 14));
    }

    /** Missing neighbors are solid, so bodies at the chunk's edge can't reach into them. */
    @Test
    void testMissingNeighbors() {
        final Chunk chunk = NavFixtures.air();
        for (int z = 0; z < World.CHUNK_SIZE; ++z) {
            for (int x = 0; x < World.CHUNK_SIZE; ++x) {
                chunk.setBlock(x, 0, z, NavFixtures.STONE);
            }
        }
        final ChunkPos origin = new ChunkPos(0, 0, 0);
        final NavChunk nav =
                NavBuilder.build(
                        origin, 1, pos -> pos.equals(origin) ? chunk : null, NavFixtures.BLOCKS);
        assertEquals(SizeClass.GARGANTUAN, nav.clearance(7, 1, 7));
        assertEquals(SizeClass.MEDIUM, nav.clearance(15, 1, 7));
        // Huge reaches a cell down along x and z
        assertEquals(SizeClass.LARGE, nav.clearance(0, 1, 7));
    }

    /** A chunk of one block packs its cells into one entry, and two builds of it are the same. */
    @Test
    void testSameAs() {
        final Map<ChunkPos, Chunk> world = NavFixtures.world("flat.txt");
        final NavChunk first = NavFixtures.build(world);
        final NavChunk again =
                NavBuilder.build(new ChunkPos(0, 0, 0), 2, world::get, NavFixtures.BLOCKS);
        assertTrue(first.sameAs(again));
        NavFixtures.set(world, 0, 1, 0, NavFixtures.STONE);
        assertFalse(first.sameAs(NavFixtures.build(world)));
        final NavChunk sky =
                NavBuilder.build(
                        new ChunkPos(0, 5, 0), 1, pos -> NavFixtures.air(), NavFixtures.BLOCKS);
        assertEquals(0, sky.placeCount());
        assertEquals(NavCell.AIR, sky.cell(3, 3, 3));
    }
}
