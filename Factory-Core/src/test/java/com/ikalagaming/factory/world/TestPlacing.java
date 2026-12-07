package com.ikalagaming.factory.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.sim.Aim;
import com.ikalagaming.factory.sim.Angle;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.MoveMode;
import com.ikalagaming.factory.sim.Movement;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

/** Tests for {@link Placing}. */
class TestPlacing {

    private static final String STONE = "test:stone";
    private static final String TUFT = "test:tuft";
    private static final String WATER = "test:water";

    private static final Placing RULES = new Placing(Set.of(STONE, TUFT), Set.of(TUFT, WATER));

    /** Air, fluids and replaceable blocks are replaced; other blocks aren't. */
    @Test
    void testReplaceable() {
        assertTrue(RULES.replaceable(World.AIR_NAME));
        assertTrue(RULES.replaceable(TUFT));
        assertTrue(RULES.replaceable(WATER));
        assertFalse(RULES.replaceable(STONE));
        assertTrue(RULES.placeable(STONE));
        assertFalse(RULES.placeable(WATER));
    }

    /** A block goes beside the face aimed at, or into the aimed cell when that is replaceable. */
    @Test
    void testTarget() {
        final Aim.Hit top = new Aim.Hit(0, -1, 0, Aim.UP, Fixed.ONE);
        final Placing.BlockNames open = (x, y, z) -> y < 0 ? STONE : World.AIR_NAME;
        assertEquals(new Placing.Target(0, 0, 0), RULES.target(top, open));

        final Placing.BlockNames tufted = (x, y, z) -> y < 0 ? STONE : TUFT;
        assertEquals(new Placing.Target(0, 0, 0), RULES.target(top, tufted));
        // Aiming at the tuft itself takes its place
        final Aim.Hit tuft = new Aim.Hit(0, 0, 0, Aim.UP, Fixed.ONE);
        assertEquals(new Placing.Target(0, 0, 0), RULES.target(tuft, tufted));

        final Placing.BlockNames full = (x, y, z) -> STONE;
        assertNull(RULES.target(top, full));
        // Unknown blocks, like a chunk not yet sent, take nothing
        final Placing.BlockNames unknown = (x, y, z) -> y < 0 ? STONE : null;
        assertNull(RULES.target(top, unknown));
    }

    /** A block can go under a player's feet but not into their box. */
    @Test
    void testOverlaps() {
        final Movement player =
                Movement.at(MoveMode.WALKING, Fixed.ONE / 2, Fixed.ONE, Fixed.ONE / 2);
        assertFalse(Placing.overlaps(BlockShape.FULL, new Placing.Target(0, 0, 0), player));
        assertTrue(Placing.overlaps(BlockShape.FULL, new Placing.Target(0, 1, 0), player));
        assertTrue(Placing.overlaps(BlockShape.FULL, new Placing.Target(0, 2, 0), player));
        assertFalse(Placing.overlaps(BlockShape.FULL, new Placing.Target(0, 3, 0), player));
        assertFalse(Placing.overlaps(BlockShape.FULL, new Placing.Target(1, 1, 0), player));
        assertFalse(Placing.overlaps(BlockShape.EMPTY, new Placing.Target(0, 1, 0), player));
        // Standing across a cell edge, both cells are taken
        final Movement across = Movement.at(MoveMode.WALKING, Fixed.ONE, Fixed.ONE, Fixed.ONE / 2);
        assertTrue(Placing.overlaps(BlockShape.FULL, new Placing.Target(0, 1, 0), across));
        assertTrue(Placing.overlaps(BlockShape.FULL, new Placing.Target(1, 1, 0), across));
        // A top slab in the cell under the feet stays below them
        final BlockShape topSlab = BlockShape.of(0, 8, 0, 16, 16, 16);
        assertFalse(Placing.overlaps(topSlab, new Placing.Target(0, 0, 0), player));
        assertTrue(Placing.overlaps(topSlab, new Placing.Target(0, 2, 0), player));
    }

    /** One place every 0.2 s. */
    @Test
    void testRepeat() {
        assertEquals(12, Placing.REPEAT_FRAMES);
    }

    /** The blocks with states from {@link TestStateTable}. */
    private static final StateTable STATES = StateTable.of(TestStateTable.definitions());

    /** Rules that place them. */
    private static final Placing STATE_RULES =
            new Placing(
                    Set.of(
                            TestStateTable.STAIRS,
                            TestStateTable.LADDER,
                            TestStateTable.LOG,
                            TestStateTable.SLAB),
                    Set.of(),
                    STATES);

    /** Where the tests place: the cell at the origin. */
    private static final Placing.Target ORIGIN = new Placing.Target(0, 0, 0);

    /** Nothing around. */
    private static final Placing.BlockAt EMPTY = (x, y, z) -> World.AIR;

    /**
     * A hit on a face of the block beside the origin, at a height.
     *
     * @param face The face aimed at; the block hit is on the other side of it from the origin.
     * @param height How far up the origin's cell the aim went in, in sixteenths.
     * @return The hit.
     */
    private static Aim.Hit hit(int face, int height) {
        final int[][] steps = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        final int[] step = steps[face];
        return new Aim.Hit(step[0], step[1], step[2], face, Fixed.ONE, (long) height * Fixed.GRID);
    }

    /**
     * Place a block and give its state as text.
     *
     * @param block The block.
     * @param hit The hit.
     * @param yaw Which way the player looks.
     * @param around The blocks around.
     * @return The state's values as text, or null if refused.
     */
    private static String place(String block, Aim.Hit hit, int yaw, Placing.BlockAt around) {
        final Block placed = STATE_RULES.placed(block, hit, ORIGIN, yaw, around);
        return placed == null ? null : STATES.text(STATES.id(placed));
    }

    /** The side looked toward is the nearest of the four. */
    @Test
    void testSide() {
        assertEquals(0, Placing.side(0));
        assertEquals(1, Placing.side(Angle.QUARTER));
        assertEquals(2, Placing.side(2 * Angle.QUARTER));
        assertEquals(3, Placing.side(-Angle.QUARTER));
        assertEquals(0, Placing.side(Angle.QUARTER / 2 - 1));
        assertEquals(1, Placing.side(Angle.QUARTER / 2));
    }

    /** Ladders face into the face clicked and refuse floors and ceilings; logs lie along it. */
    @Test
    void testFacingFaceAndAxis() {
        // The wall is to the north, so its south face was clicked
        assertEquals("facing=north", place(TestStateTable.LADDER, hit(Aim.SOUTH, 8), 0, EMPTY));
        assertEquals("facing=west", place(TestStateTable.LADDER, hit(Aim.EAST, 8), 0, EMPTY));
        assertNull(place(TestStateTable.LADDER, hit(Aim.UP, 8), 0, EMPTY));
        assertNull(place(TestStateTable.LADDER, hit(Aim.DOWN, 8), 0, EMPTY));
        assertEquals("axis=y", place(TestStateTable.LOG, hit(Aim.UP, 0), 0, EMPTY));
        assertEquals("axis=x", place(TestStateTable.LOG, hit(Aim.WEST, 8), 0, EMPTY));
        assertEquals("axis=z", place(TestStateTable.LOG, hit(Aim.NORTH, 8), 0, EMPTY));
    }

    /** Halves: on top of a block the bottom, under one the top, on a side by the height. */
    @Test
    void testHalves() {
        assertEquals("half=bottom", place(TestStateTable.SLAB, hit(Aim.UP, 0), 0, EMPTY));
        assertEquals("half=top", place(TestStateTable.SLAB, hit(Aim.DOWN, 16), 0, EMPTY));
        assertEquals("half=bottom", place(TestStateTable.SLAB, hit(Aim.EAST, 7), 0, EMPTY));
        assertEquals("half=top", place(TestStateTable.SLAB, hit(Aim.EAST, 9), 0, EMPTY));
        assertEquals(
                "facing=east,half=top,shape=straight",
                place(TestStateTable.STAIRS, hit(Aim.DOWN, 16), Angle.QUARTER, EMPTY));
    }

    /**
     * Stairs turn a corner toward stairs behind or in front turned across them, as Minecraft's do.
     */
    @Test
    void testStairCorners() {
        final Block west = STATES.block(TestStateTable.STAIRS, "facing=west");
        final Block north = STATES.block(TestStateTable.STAIRS, "facing=north");
        final Block westTop = STATES.block(TestStateTable.STAIRS, "facing=west,half=top");
        final Aim.Hit floor = hit(Aim.UP, 0);
        // Behind, to the north, a stair facing west: an outer corner on the left
        final Placing.BlockAt behind = (x, y, z) -> x == 0 && y == 0 && z == -1 ? west : World.AIR;
        assertEquals(
                "facing=north,half=bottom,shape=outer_left",
                place(TestStateTable.STAIRS, floor, 0, behind));
        // In front, to the south: an inner corner on the left
        final Placing.BlockAt front = (x, y, z) -> x == 0 && y == 0 && z == 1 ? west : World.AIR;
        assertEquals(
                "facing=north,half=bottom,shape=inner_left",
                place(TestStateTable.STAIRS, floor, 0, front));
        // Facing east instead, so the one in front turns right
        final Placing.BlockAt frontEast =
                (x, y, z) ->
                        x == 0 && y == 0 && z == 1
                                ? STATES.block(TestStateTable.STAIRS, "facing=east")
                                : World.AIR;
        assertEquals(
                "facing=north,half=bottom,shape=inner_right",
                place(TestStateTable.STAIRS, floor, 0, frontEast));
        // A stair in the other half doesn't count
        final Placing.BlockAt otherHalf =
                (x, y, z) -> x == 0 && y == 0 && z == -1 ? westTop : World.AIR;
        assertEquals(
                "facing=north,half=bottom,shape=straight",
                place(TestStateTable.STAIRS, floor, 0, otherHalf));
        // Nor one lined up with the corner's other side already: a stair to the east facing north
        final Placing.BlockAt linedUp =
                (x, y, z) -> {
                    if (x == 0 && y == 0 && z == -1) {
                        return west;
                    }
                    return x == 1 && y == 0 && z == 0 ? north : World.AIR;
                };
        assertEquals(
                "facing=north,half=bottom,shape=straight",
                place(TestStateTable.STAIRS, floor, 0, linedUp));
    }

    /**
     * Stairs already placed follow their neighbors: a stair set beside one turns its corner, and
     * taking that stair away straightens it again. Blocks that aren't stairs, and stairs whose
     * shape stays, aren't changes.
     */
    @Test
    void testReshapedAround() {
        final Block north = STATES.block(TestStateTable.STAIRS, "facing=north");
        final Block west = STATES.block(TestStateTable.STAIRS, "facing=west");
        final Block outer = STATES.block(TestStateTable.STAIRS, "facing=north,shape=outer_left");
        // A north stair at the origin, and a west stair just set behind it to the north
        final Placing.BlockAt set =
                (x, y, z) -> {
                    if (x == 0 && y == 0 && z == 0) {
                        return north;
                    }
                    return x == 0 && y == 0 && z == -1 ? west : World.AIR;
                };
        assertEquals(
                List.of(new Placing.Change(0, 0, 0, outer)),
                STATE_RULES.reshapedAround(0, 0, -1, set));
        // The west stair taken away again
        final Placing.BlockAt taken = (x, y, z) -> x == 0 && y == 0 && z == 0 ? outer : World.AIR;
        assertEquals(
                List.of(new Placing.Change(0, 0, 0, north)),
                STATE_RULES.reshapedAround(0, 0, -1, taken));
        // Already in the shape its neighbors give it, or not a stair: nothing changes
        final Placing.BlockAt settled =
                (x, y, z) -> {
                    if (x == 0 && y == 0 && z == 0) {
                        return outer;
                    }
                    return x == 0 && y == 0 && z == -1 ? west : World.AIR;
                };
        assertEquals(List.of(), STATE_RULES.reshapedAround(0, 0, -1, settled));
        final Placing.BlockAt log =
                (x, y, z) ->
                        x == 0 && y == 0 && z == 0
                                ? STATES.block(TestStateTable.LOG, "axis=z")
                                : World.AIR;
        assertEquals(List.of(), STATE_RULES.reshapedAround(0, 0, -1, log));
    }

    /** A block without states, or one the rules don't know, is placed plain. */
    @Test
    void testPlain() {
        assertEquals(new Block(STONE, null), RULES.placed(STONE, hit(Aim.UP, 0), ORIGIN, 0, EMPTY));
    }
}
