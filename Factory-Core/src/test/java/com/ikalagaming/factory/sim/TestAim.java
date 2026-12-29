package com.ikalagaming.factory.sim;

import static com.ikalagaming.factory.sim.SimFixtures.FLOOR;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Tests for {@link Aim}. */
class TestAim {

    /** Looking straight down from 1.62 m above the ground hits the block below, on its top. */
    @Test
    void testDown() {
        final Aim.Hit hit =
                Aim.from(
                        FLOOR,
                        new Movement(
                                MoveMode.WALKING,
                                Fixed.ONE / 2,
                                0,
                                Fixed.ONE / 2,
                                0,
                                0,
                                0,
                                0,
                                Angle.QUARTER,
                                true),
                        GameMode.SURVIVAL);
        assertNotNull(hit);
        assertEquals(0, hit.x());
        assertEquals(-1, hit.y());
        assertEquals(0, hit.z());
        assertEquals(Aim.UP, hit.face());
        assertEquals(Aim.EYE_HEIGHT, hit.distance());
        assertEquals(0, hit.besideY());
    }

    /** Yaw 0 looks north, toward -z, and a quarter turn looks east, toward +x. */
    @Test
    void testCompass() {
        final BlockView wall = BlockView.where((x, y, z) -> z == -3 || x == 2);
        final Aim.Hit north =
                Aim.cast(
                        wall,
                        Fixed.ONE / 2,
                        Fixed.ONE / 2,
                        Fixed.ONE / 2,
                        0,
                        0,
                        Aim.CREATIVE_REACH);
        assertNotNull(north);
        assertEquals(-3, north.z());
        assertEquals(Aim.SOUTH, north.face());
        assertEquals(-2, north.besideZ());
        final Aim.Hit east =
                Aim.cast(
                        wall,
                        Fixed.ONE / 2,
                        Fixed.ONE / 2,
                        Fixed.ONE / 2,
                        Angle.QUARTER,
                        0,
                        Aim.CREATIVE_REACH);
        assertNotNull(east);
        assertEquals(2, east.x());
        assertEquals(Aim.WEST, east.face());
        assertEquals(1, east.besideX());
    }

    /** A block just past the reach isn't aimed at; the same block in reach is. */
    @Test
    void testReach() {
        final BlockView far = BlockView.where((x, y, z) -> z == -5);
        // Its face is 4.5 m from the eye
        assertNull(Aim.cast(far, 0, 0, Fixed.ONE / 2, 0, 0, Aim.SURVIVAL_REACH - 1));
        assertNotNull(Aim.cast(far, 0, 0, Fixed.ONE / 2, 0, 0, Aim.SURVIVAL_REACH));
        assertNull(Aim.from(far, Movement.at(MoveMode.WALKING, 0, 0, 0), GameMode.SPECTATOR));
    }

    /** A ray meets the boxes of a shaped block, not its cell, and passes over a bottom slab. */
    @Test
    void testShapes() {
        final BlockShape slab = BlockShape.of(0, 0, 0, 16, 8, 16);
        final BlockView slabs = (x, y, z) -> z == -2 && y == 0 ? slab : BlockShape.EMPTY;
        // Level at 0.75 m high passes over the slab, which is 0.5 m high
        assertNull(
                Aim.cast(
                        slabs,
                        Fixed.ONE / 2,
                        Fixed.ONE * 3 / 4,
                        Fixed.ONE / 2,
                        0,
                        0,
                        Fixed.ONE * 4));
        final Aim.Hit low =
                Aim.cast(slabs, Fixed.ONE / 2, Fixed.ONE / 4, Fixed.ONE / 2, 0, 0, Fixed.ONE * 4);
        assertNotNull(low);
        assertEquals(Aim.SOUTH, low.face());
        assertEquals(Fixed.ONE * 3 / 2, low.distance());
        // From above, the slab's top is half a block down into its cell
        final Aim.Hit top =
                Aim.cast(
                        slabs,
                        Fixed.ONE / 2,
                        Fixed.ONE * 2,
                        -Fixed.ONE * 3 / 2,
                        0,
                        Angle.QUARTER,
                        Fixed.ONE * 4);
        assertNotNull(top);
        assertEquals(Aim.UP, top.face());
        assertEquals(Fixed.ONE * 3 / 2, top.distance());
    }

    /**
     * A ray meets a block's outline, not its collision, so a grass tuft that stops nothing can
     * still be aimed at; a view that gives no outline is aimed at by its shapes.
     */
    @Test
    void testOutlines() {
        final BlockShape tuft = BlockShape.of(2, 0, 2, 14, 13, 14);
        final BlockView tufts =
                new BlockView() {
                    @Override
                    public BlockShape shape(int x, int y, int z) {
                        return BlockShape.EMPTY;
                    }

                    @Override
                    public BlockShape outline(int x, int y, int z) {
                        return z == -2 && y == 0 ? tuft : BlockShape.EMPTY;
                    }
                };
        final Aim.Hit hit =
                Aim.cast(tufts, Fixed.ONE / 2, Fixed.ONE / 4, Fixed.ONE / 2, 0, 0, Fixed.ONE * 4);
        assertNotNull(hit);
        assertEquals(-2, hit.z());
        assertEquals(Aim.SOUTH, hit.face());
        // The tuft's box stops 2/16 m short of the cell's south face
        assertEquals(Fixed.ONE * 3 / 2 + Fixed.ONE / 8, hit.distance());
        // Over its 13/16 m top, the ray misses
        assertNull(
                Aim.cast(
                        tufts,
                        Fixed.ONE / 2,
                        Fixed.ONE * 7 / 8,
                        Fixed.ONE / 2,
                        0,
                        0,
                        Fixed.ONE * 4));
        assertNull(
                Aim.cast(
                        (x, y, z) -> BlockShape.EMPTY,
                        Fixed.ONE / 2,
                        Fixed.ONE / 4,
                        Fixed.ONE / 2,
                        0,
                        0,
                        Fixed.ONE * 4));
    }

    /** A block the eyes are inside is looked through. */
    @Test
    void testInside() {
        final BlockView here =
                BlockView.where((x, y, z) -> (x == 0 && y == 0 && z == 0) || z == -2);
        final Aim.Hit hit =
                Aim.cast(
                        here,
                        Fixed.ONE / 2,
                        Fixed.ONE / 2,
                        Fixed.ONE / 2,
                        0,
                        0,
                        Aim.CREATIVE_REACH);
        assertNotNull(hit);
        assertEquals(-2, hit.z());
    }

    /**
     * Diagonal rays find the same block from both sides of a corner, in any octant: turned a
     * quarter at a time, and up or down, a block is hit by the same share of the rays about it.
     */
    @Test
    void testDiagonals() {
        // To the northeast, where yaws between north, 0, and east, a quarter turn, look
        int x = 2;
        int z = -2;
        int expected = 0;
        for (int quarter = 0; quarter < 4; ++quarter) {
            for (int up = -1; up <= 1; up += 2) {
                final int hits = diagonalHits(x, up, z, quarter * Angle.QUARTER);
                if (expected == 0) {
                    expected = hits;
                }
                assertTrue(hits > 0, "No ray hit " + x + " " + up + " " + z);
                assertEquals(expected, hits, "Hits on " + x + " " + up + " " + z);
            }
            final int east = x;
            x = -z;
            z = east;
        }
    }

    /**
     * Cast rays about a lone block from the middle of block (0, 0, 0), checking that those that hit
     * anything hit it.
     *
     * @param blockX The block's x.
     * @param blockY The block's y, 1 or -1.
     * @param blockZ The block's z.
     * @param from The yaw the block's quarter of the compass starts at.
     * @return How many rays hit it.
     */
    private static int diagonalHits(int blockX, int blockY, int blockZ, int from) {
        final BlockView one =
                BlockView.where((x, y, z) -> x == blockX && y == blockY && z == blockZ);
        int hits = 0;
        for (int yaw = Angle.QUARTER / 4; yaw < Angle.QUARTER; yaw += Angle.QUARTER / 8) {
            for (int pitch = Angle.QUARTER / 16;
                    pitch <= Angle.QUARTER / 2;
                    pitch += Angle.QUARTER / 16) {
                final Aim.Hit hit =
                        Aim.cast(
                                one,
                                Fixed.ONE / 2,
                                Fixed.ONE / 2,
                                Fixed.ONE / 2,
                                from + yaw,
                                -blockY * pitch,
                                Fixed.ONE * 8);
                if (hit != null) {
                    assertEquals(blockX, hit.x());
                    assertEquals(blockY, hit.y());
                    assertEquals(blockZ, hit.z());
                    ++hits;
                }
            }
        }
        return hits;
    }

    /** Aimed right at a block's middle, the face toward the eyes is hit. */
    @Test
    void testMiddle() {
        final BlockView one = BlockView.where((x, y, z) -> x == 2 && y == 1 && z == -2);
        final Aim.Hit middle =
                Aim.cast(
                        one,
                        Fixed.ONE * 5 / 2,
                        Fixed.ONE * 3 / 2,
                        Fixed.ONE / 2,
                        0,
                        0,
                        Fixed.ONE * 8);
        assertNotNull(middle);
        assertEquals(Aim.SOUTH, middle.face());
    }
}
