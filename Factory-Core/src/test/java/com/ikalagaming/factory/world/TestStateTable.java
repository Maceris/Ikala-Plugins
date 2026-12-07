package com.ikalagaming.factory.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.kvt.Node;
import com.ikalagaming.factory.kvt.NodeType;
import com.ikalagaming.factory.sim.Aim;
import com.ikalagaming.factory.sim.BlockShape;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Tests for state lists, orient kinds and the table of every state. */
class TestStateTable {

    /** Straight stairs facing north: a slab, and the north half of the top. */
    private static final BlockShape STRAIGHT =
            BlockShape.of(0, 0, 0, 16, 8, 16, 0, 8, 0, 16, 16, 8);

    /** An inner corner, the left one facing north: the top on the north and west halves. */
    private static final BlockShape INNER =
            BlockShape.of(0, 0, 0, 16, 8, 16, 0, 8, 0, 16, 16, 8, 0, 8, 8, 8, 16, 16);

    /** An outer corner, the left one facing north: the top only on the north-west quarter. */
    private static final BlockShape OUTER = BlockShape.of(0, 0, 0, 16, 8, 16, 0, 8, 0, 8, 16, 8);

    /** A ladder's board against the north face. */
    private static final BlockShape BOARD = BlockShape.of(0, 0, 0, 16, 16, 1);

    /** The stairs. */
    static final String STAIRS = "t:stairs";

    /** A ladder. */
    static final String LADDER = "t:ladder";

    /** A log. */
    static final String LOG = "t:log";

    /** A slab. */
    static final String SLAB = "t:slab";

    /** Stone, with no states. */
    private static final String STONE = "t:stone";

    /** A plant with a form for each age. */
    private static final String PLANT = "t:plant";

    /** A table with all of them. */
    private static final StateTable TABLE = StateTable.of(definitions());

    /**
     * The blocks of the table.
     *
     * @return The definitions by name.
     */
    static Map<String, BlockDefinition> definitions() {
        final Map<String, BlockDefinition> out = new LinkedHashMap<>();
        final Map<String, List<String>> stairStates = new LinkedHashMap<>();
        stairStates.put(OrientKind.KEY_FACING, OrientKind.SIDES);
        stairStates.put(OrientKind.KEY_HALF, OrientKind.HALVES);
        stairStates.put(OrientKind.KEY_SHAPE, OrientKind.STAIR_SHAPES);
        out.put(
                STAIRS,
                block(
                        STRAIGHT,
                        new BlockDefinition.States(
                                StateList.of(stairStates),
                                OrientKind.STAIRS,
                                Map.of(
                                        OrientKind.STRAIGHT,
                                        STRAIGHT,
                                        OrientKind.INNER,
                                        INNER,
                                        OrientKind.OUTER,
                                        OUTER),
                                PlaceKind.STAIRS)));
        out.put(
                LADDER,
                block(
                        BOARD,
                        new BlockDefinition.States(
                                new StateList(
                                        List.of(OrientKind.KEY_FACING), List.of(OrientKind.SIDES)),
                                OrientKind.FACING,
                                PlaceKind.FACING_FACE)));
        out.put(
                LOG,
                block(
                        BlockShape.FULL,
                        new BlockDefinition.States(
                                new StateList(
                                        List.of(OrientKind.KEY_AXIS),
                                        List.of(List.of("y", "x", "z"))),
                                OrientKind.AXIS,
                                PlaceKind.AXIS_FACE)));
        out.put(
                SLAB,
                block(
                        BlockShape.of(0, 0, 0, 16, 8, 16),
                        new BlockDefinition.States(
                                new StateList(
                                        List.of(OrientKind.KEY_HALF), List.of(OrientKind.HALVES)),
                                OrientKind.SLAB,
                                PlaceKind.SLAB)));
        out.put(STONE, block(BlockShape.FULL, BlockDefinition.States.NONE));
        out.put(
                PLANT,
                block(
                        BlockShape.EMPTY,
                        new BlockDefinition.States(
                                new StateList(List.of("age"), List.of(List.of("0", "1"))),
                                OrientKind.NONE,
                                Map.of(
                                        "age_0",
                                        BlockShape.EMPTY,
                                        "age_1",
                                        BlockShape.of(4, 0, 4, 12, 8, 12)),
                                PlaceKind.PLAIN)));
        return out;
    }

    /**
     * A block with a shape and states.
     *
     * @param shape Its shape, or its default form's.
     * @param states Its states.
     * @return The definition.
     */
    private static BlockDefinition block(BlockShape shape, BlockDefinition.States states) {
        return new BlockDefinition(
                "t", "block", null, List.of(), shape, Medium.AIR, BreakRule.DEFAULT, states);
    }

    /**
     * A block in a state, by its values.
     *
     * @param name The block's full name.
     * @param values The values, as {@code key=value,...}.
     * @return The block's shape.
     */
    private static BlockShape shape(String name, String values) {
        return TABLE.shape(TABLE.id(TABLE.block(name, values)));
    }

    /**
     * Whether a point in grid steps is inside a shape.
     *
     * @param shape The shape.
     * @param x The x, in grid steps, best a half step off the grid.
     * @param y The y.
     * @param z The z.
     * @return True if a box holds it.
     */
    private static boolean inside(BlockShape shape, double x, double y, double z) {
        for (int box = 0; box < shape.boxCount(); ++box) {
            if (shape.get(box, BlockShape.MIN_X) < x
                    && x < shape.get(box, BlockShape.MAX_X)
                    && shape.get(box, BlockShape.MIN_Y) < y
                    && y < shape.get(box, BlockShape.MAX_Y)
                    && shape.get(box, BlockShape.MIN_Z) < z
                    && z < shape.get(box, BlockShape.MAX_Z)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Which quarters of the top half a shape fills, as text.
     *
     * @param shape The shape.
     * @param y The height to look at, in grid steps.
     * @return The filled quarters among NW, NE, SW and SE, in that order.
     */
    private static String quarters(BlockShape shape, double y) {
        final StringBuilder out = new StringBuilder();
        if (inside(shape, 4, y, 4)) {
            out.append("NW ");
        }
        if (inside(shape, 12, y, 4)) {
            out.append("NE ");
        }
        if (inside(shape, 4, y, 12)) {
            out.append("SW ");
        }
        if (inside(shape, 12, y, 12)) {
            out.append("SE ");
        }
        return out.toString().strip();
    }

    /** States are numbered with the first key slowest; values and text go both ways. */
    @Test
    void testStateList() {
        final StateList list =
                new StateList(
                        List.of("a", "b"), List.of(List.of("x", "y"), List.of("1", "2", "3")));
        assertEquals(6, list.count());
        assertEquals(0, list.state(Map.of()));
        assertEquals(5, list.state(Map.of("a", "y", "b", "3")));
        assertEquals("y", list.value(5, "a"));
        assertEquals("2", list.value(4, "b"));
        assertEquals("a=y,b=2", list.text(4));
        assertEquals(4, list.state(StateList.parse("a=y, b=2")));
        assertEquals(
                1, list.state(Map.of("b", "2", "a", "nope")), "An odd value takes the default");
        assertEquals(3, list.with(0, "a", "y"));
        assertEquals(0, list.with(0, "a", "z"));
        assertTrue(list.accepts(Map.of("a", "x")));
        assertFalse(list.accepts(Map.of("c", "x")));
        assertNull(StateList.NONE.node(0));
        assertThrows(IllegalArgumentException.class, () -> StateList.parse("a"));
        assertThrows(
                IllegalArgumentException.class,
                () -> new StateList(List.of("a"), List.of(List.of("x", "x"))));
    }

    /** Ids are dense, in name order, and go back and forth with blocks and their states. */
    @Test
    void testIds() {
        int count = 0;
        for (String name : TABLE.names()) {
            count += TABLE.states(name).count();
        }
        assertEquals(count, TABLE.size());
        assertTrue(TABLE.contains(World.AIR_NAME));
        for (int id = 0; id < TABLE.size(); ++id) {
            assertEquals(id, TABLE.id(TABLE.block(id)));
        }
        assertEquals(StateTable.UNKNOWN, TABLE.id(new Block("t:mystery", null)));
        // No data, or partial data, is the defaults
        final Block bare = new Block(STAIRS, null);
        assertEquals(TABLE.id(STAIRS, 0), TABLE.id(bare));
        assertEquals("facing=north,half=bottom,shape=straight", TABLE.text(TABLE.id(bare)));
        final Node east = new Node();
        east.add(OrientKind.KEY_FACING, NodeType.STRING, "east");
        assertEquals("east", TABLE.value(TABLE.id(new Block(STAIRS, east)), OrientKind.KEY_FACING));
        assertEquals(TABLE.block(STAIRS, "facing=east"), TABLE.canonical(new Block(STAIRS, east)));
        // A block without states never has data
        assertNull(TABLE.canonical(new Block(STONE, east)).getData());
        assertThrows(IllegalArgumentException.class, () -> TABLE.block(STAIRS, "facing=up"));
        assertThrows(IllegalArgumentException.class, () -> TABLE.block(STAIRS, "colour=red"));
        assertThrows(IllegalArgumentException.class, () -> TABLE.block("t:mystery", ""));
    }

    /** Stair corners: left and right, inner and outer, as the design doc draws them. */
    @Test
    void testStairCorners() {
        final double top = 12;
        assertEquals("NW NE", quarters(shape(STAIRS, ""), top));
        assertEquals("NW NE SW", quarters(shape(STAIRS, "shape=inner_left"), top));
        assertEquals("NW NE SE", quarters(shape(STAIRS, "shape=inner_right"), top));
        assertEquals("NW", quarters(shape(STAIRS, "shape=outer_left"), top));
        assertEquals("NE", quarters(shape(STAIRS, "shape=outer_right"), top));
        assertEquals("NE SE", quarters(shape(STAIRS, "facing=east"), top));
        assertEquals("NW NE SE", quarters(shape(STAIRS, "facing=east,shape=inner_left"), top));
        // Facing south, the player's left is east
        assertEquals("SE", quarters(shape(STAIRS, "facing=south,shape=outer_left"), top));
        assertEquals("NW NE SW SE", quarters(shape(STAIRS, ""), 4));
        // Upside down: the step hangs below the north half, under a whole top
        assertEquals("NW NE", quarters(shape(STAIRS, "half=top"), 4));
        assertEquals("NW NE SW SE", quarters(shape(STAIRS, "half=top"), top));
    }

    /** A top stair is its bottom one upside down, the same corner seen from above. */
    @Test
    void testTopStairsMirrorBottom() {
        for (String facing : OrientKind.SIDES) {
            for (String shape : OrientKind.STAIR_SHAPES) {
                final String values = "facing=" + facing + ",shape=" + shape;
                final BlockShape bottom = shape(STAIRS, values + ",half=bottom");
                final BlockShape top = shape(STAIRS, values + ",half=top");
                for (double y : new double[] {4, 12}) {
                    assertEquals(
                            quarters(bottom, y),
                            quarters(top, BlockShape.CELL - y),
                            values + " at " + y);
                }
            }
        }
    }

    /** Facing, axis and slab halves turn their forms; a key's values pick a plant's form. */
    @Test
    void testOtherKinds() {
        assertEquals(1 << Aim.NORTH, TABLE.solidFaces(TABLE.id(TABLE.block(LADDER, ""))));
        assertEquals(1 << Aim.EAST, TABLE.solidFaces(TABLE.id(TABLE.block(LADDER, "facing=east"))));
        assertEquals(BlockShape.FULL, shape(LOG, "axis=x"));
        assertEquals(
                Aim.EAST, TABLE.orientation(TABLE.id(TABLE.block(LOG, "axis=x"))).face(Aim.UP));
        assertEquals(BlockShape.of(0, 8, 0, 16, 16, 16), shape(SLAB, "half=top"));
        assertEquals(1 << Aim.UP, TABLE.solidFaces(TABLE.id(TABLE.block(SLAB, "half=top"))));
        assertEquals(BlockShape.EMPTY, shape(PLANT, "age=0"));
        assertEquals("age_1", TABLE.form(TABLE.id(TABLE.block(PLANT, "age=1"))));
        assertEquals(BlockShape.of(4, 0, 4, 12, 8, 12), shape(PLANT, "age=1"));
        assertEquals(
                NavShape.of(shape(STAIRS, "facing=west")),
                TABLE.navShape(TABLE.id(TABLE.block(STAIRS, "facing=west"))));
    }

    /**
     * A block's outline turns with its state like its collision, and a block without one is aimed
     * at by its collision.
     */
    @Test
    void testOutlines() {
        final String flower = "t:flower";
        final Map<String, BlockDefinition> blocks = new LinkedHashMap<>();
        blocks.put(
                flower,
                new BlockDefinition(
                        "t",
                        "flower",
                        null,
                        List.of(),
                        BlockShape.EMPTY,
                        Medium.AIR,
                        BreakRule.DEFAULT,
                        new BlockDefinition.States(
                                new StateList(
                                        List.of(OrientKind.KEY_FACING), List.of(OrientKind.SIDES)),
                                OrientKind.FACING,
                                PlaceKind.FACING_PLAYER),
                        BlockShape.of(2, 0, 0, 14, 13, 4)));
        blocks.put(STONE, block(BlockShape.FULL, BlockDefinition.States.NONE));
        final StateTable table = StateTable.of(blocks);
        final int north = table.id(table.block(flower, ""));
        final int east = table.id(table.block(flower, "facing=east"));
        assertEquals(BlockShape.EMPTY, table.shape(east));
        assertEquals(BlockShape.of(2, 0, 0, 14, 13, 4), table.outline(north));
        assertEquals(BlockShape.of(12, 0, 2, 16, 13, 14), table.outline(east));
        assertEquals(BlockShape.EMPTY, table.outline(table.id(table.block(World.AIR_NAME, ""))));
        assertEquals(BlockShape.FULL, table.outline(table.id(table.block(STONE, ""))));
        assertEquals(
                TABLE.shape(TABLE.id(TABLE.block(STAIRS, "facing=west"))),
                TABLE.outline(TABLE.id(TABLE.block(STAIRS, "facing=west"))));
    }

    /** A ladder's climbable front turns with its facing; other blocks climb by nothing. */
    @Test
    void testClimbFaces() {
        final String ladder = "t:climb";
        final Map<String, BlockDefinition> blocks = new LinkedHashMap<>();
        blocks.put(
                ladder,
                new BlockDefinition(
                        "t",
                        "climb",
                        null,
                        List.of(),
                        BOARD,
                        Medium.AIR,
                        BreakRule.DEFAULT,
                        new BlockDefinition.States(
                                new StateList(
                                        List.of(OrientKind.KEY_FACING), List.of(OrientKind.SIDES)),
                                OrientKind.FACING,
                                PlaceKind.FACING_FACE),
                        null,
                        1 << RelativeFace.FRONT.face()));
        final StateTable table = StateTable.of(blocks);
        assertEquals(1 << Aim.NORTH, table.climbFaces(table.id(table.block(ladder, ""))));
        assertEquals(1 << Aim.EAST, table.climbFaces(table.id(table.block(ladder, "facing=east"))));
        assertEquals(1 << Aim.WEST, table.climbFaces(table.id(table.block(ladder, "facing=west"))));
        assertEquals(0, table.climbFaces(table.id(table.block(World.AIR_NAME, ""))));
        assertEquals(0, TABLE.climbFaces(TABLE.id(TABLE.block(STONE, ""))));
    }

    /** Kinds turn away states and forms they can't use. */
    @Test
    void testProblems() {
        final StateList none = StateList.NONE;
        assertTrue(OrientKind.FACING.problem(none, Set.of()).isPresent());
        assertTrue(
                OrientKind.FACING
                        .problem(
                                new StateList(
                                        List.of(OrientKind.KEY_FACING), List.of(List.of("up"))),
                                Set.of())
                        .isPresent());
        assertTrue(OrientKind.NONE.problem(none, Set.of()).isEmpty());
        // Stairs without their three forms
        final Map<String, List<String>> stairStates = new LinkedHashMap<>();
        stairStates.put(OrientKind.KEY_FACING, OrientKind.SIDES);
        stairStates.put(OrientKind.KEY_HALF, OrientKind.HALVES);
        stairStates.put(OrientKind.KEY_SHAPE, OrientKind.STAIR_SHAPES);
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new BlockDefinition.States(
                                StateList.of(stairStates),
                                OrientKind.STAIRS,
                                Map.of(OrientKind.STRAIGHT, STRAIGHT),
                                PlaceKind.STAIRS));
        // Two forms nothing picks
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new BlockDefinition.States(
                                none,
                                OrientKind.NONE,
                                Map.of("a", BlockShape.FULL, "b", BlockShape.EMPTY),
                                PlaceKind.PLAIN));
    }
}
