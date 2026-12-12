package com.ikalagaming.factory.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.sim.Aim;
import com.ikalagaming.factory.sim.Angle;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.Fixed;

import lombok.NonNull;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Tests for doors: their states and shapes, placing both halves, hinges, opening and breaking. */
class TestDoors {

    /** A door. */
    private static final String DOOR = "t:door";

    /** Another kind of door. */
    private static final String OTHER_DOOR = "t:other_door";

    /** Stone. */
    private static final String STONE = "t:stone";

    /** A closed door's panel, facing north: 3/16 m against the south side. */
    private static final BlockShape PANEL = BlockShape.of(0, 0, 13, 16, 16, 16);

    /** The blocks. */
    private static final Map<String, BlockDefinition> DEFINITIONS = definitions();

    /** Their states. */
    private static final StateTable STATES = StateTable.of(DEFINITIONS);

    /** Rules that place the doors and stone. */
    private static final Placing RULES =
            new Placing(Set.of(DOOR, OTHER_DOOR, STONE), Set.of(), STATES);

    /** The door rules. */
    private static final Doors DOORS = RULES.getDoors();

    /**
     * The blocks of the tests.
     *
     * @return The definitions by name.
     */
    private static Map<String, BlockDefinition> definitions() {
        final Map<String, BlockDefinition> out = new HashMap<>();
        out.put(DOOR, door("door"));
        out.put(OTHER_DOOR, door("other_door"));
        out.put(
                STONE,
                new BlockDefinition("t", "stone", null, List.of(), BlockShape.FULL, Medium.AIR));
        return out;
    }

    /**
     * A door as a block file would give it.
     *
     * @param name Its name.
     * @return The definition.
     */
    private static BlockDefinition door(String name) {
        final Map<String, BlockShape> forms = new HashMap<>();
        forms.put(OrientKind.LEFT, PANEL);
        forms.put(OrientKind.RIGHT, PANEL);
        forms.put(OrientKind.UPPER, PANEL);
        return new BlockDefinition(
                "t",
                name,
                null,
                List.of("door"),
                PANEL,
                Medium.AIR,
                BreakRule.DEFAULT,
                new BlockDefinition.States(
                        new StateList(
                                List.of(
                                        OrientKind.KEY_FACING,
                                        OrientKind.KEY_HALF,
                                        OrientKind.KEY_HINGE,
                                        OrientKind.KEY_OPEN),
                                List.of(
                                        OrientKind.SIDES,
                                        OrientKind.DOOR_HALVES,
                                        OrientKind.HINGES,
                                        OrientKind.OPEN_VALUES)),
                        OrientKind.DOOR,
                        forms,
                        PlaceKind.DOOR),
                null,
                0,
                1 << RelativeFace.DOWN.face());
    }

    /** Blocks in a map: air where nothing was set. */
    private static final class Grid implements NeighborUpdates.Blocks {
        /** The blocks set. */
        private final Map<List<Integer>, Block> blocks = new HashMap<>();

        @Override
        public Block block(int x, int y, int z) {
            return blocks.getOrDefault(List.of(x, y, z), World.AIR);
        }

        @Override
        public void set(int x, int y, int z, @NonNull Block block) {
            blocks.put(List.of(x, y, z), block);
        }

        /**
         * Set a block by name and state.
         *
         * @param x Its x.
         * @param y Its y.
         * @param z Its z.
         * @param name Its name.
         * @param values Its state values, as text.
         */
        void put(int x, int y, int z, String name, String values) {
            set(x, y, z, STATES.block(name, values));
        }

        /**
         * A block's state as text.
         *
         * @param x Its x.
         * @param y Its y.
         * @param z Its z.
         * @return The name and values, like {@code t:door[facing=north,...]}.
         */
        String text(int x, int y, int z) {
            final Block block = block(x, y, z);
            final int id = STATES.id(block);
            return block.getName() + "[" + STATES.text(id) + "]";
        }

        /**
         * Make changes.
         *
         * @param changes The changes.
         */
        void apply(List<Placing.Change> changes) {
            for (Placing.Change change : changes) {
                set(change.x(), change.y(), change.z(), change.block());
            }
        }
    }

    /**
     * A door state's collision.
     *
     * @param values Its values.
     * @return The turned shape.
     */
    private static BlockShape shape(String values) {
        return STATES.shape(STATES.id(STATES.block(DOOR, values)));
    }

    /**
     * Place a door on the floor at the origin, the player looking one way and clicking the middle
     * of the floor's top.
     *
     * @param grid The blocks.
     * @param x Where its lower half goes.
     * @param z Where it goes.
     * @param yaw Which way the player looks.
     * @return The changes it makes, the lower half first; null if refused.
     */
    private static List<Placing.Change> place(Grid grid, int x, int z, int yaw) {
        final Aim.Hit hit = new Aim.Hit(x, -1, z, Aim.UP, Fixed.ONE, 0);
        final Placing.Target target = new Placing.Target(x, 0, z);
        final Block lower = RULES.placed(DOOR, hit, target, yaw, grid);
        if (lower == null) {
            return null;
        }
        final List<Placing.Change> out = new ArrayList<>();
        out.add(new Placing.Change(x, 0, z, lower));
        out.addAll(RULES.alsoPlaced(lower, target));
        return out;
    }

    /**
     * A grid with a stone floor under x from -3 to 3 at z 0.
     *
     * @return The grid.
     */
    private static Grid floor() {
        final Grid grid = new Grid();
        for (int x = -3; x <= 3; ++x) {
            grid.put(x, -1, 0, STONE, "");
        }
        return grid;
    }

    /**
     * Closed, a door is a thin panel on the side nearest whoever placed it; open, the panel lies
     * against its hinge side. Both halves are the same, and every shape is no deeper than 3/16 m
     * against one side, as navigation expects.
     */
    @Test
    void testShapes() {
        assertEquals(PANEL, shape("facing=north,half=lower,hinge=left,open=false"));
        assertEquals(PANEL, shape("facing=north,half=upper,hinge=right,open=false"));
        assertEquals(
                BlockShape.of(0, 0, 0, 3, 16, 16),
                shape("facing=north,half=lower,hinge=left,open=true"),
                "a left hinge is on the west of a north-facing door");
        assertEquals(
                BlockShape.of(13, 0, 0, 16, 16, 16),
                shape("facing=north,half=upper,hinge=right,open=true"));
        assertEquals(
                BlockShape.of(0, 0, 0, 3, 16, 16),
                shape("facing=east,half=lower,hinge=right,open=false"),
                "facing east, the panel is on the west");
        assertEquals(
                BlockShape.of(0, 0, 0, 16, 16, 3),
                shape("facing=east,half=lower,hinge=left,open=true"),
                "facing east, a left hinge is on the north");
        for (int id : STATES.ids(DOOR)) {
            final BlockShape shape = STATES.shape(id);
            assertEquals(1, shape.boxCount());
            int thin = 0;
            for (int axis = 0; axis < 3; ++axis) {
                final int low = shape.get(0, BlockShape.MIN_X + axis);
                final int high = shape.get(0, BlockShape.MAX_X + axis);
                if (high - low == 3) {
                    ++thin;
                    assertTrue(low == 0 || high == 16, "against a side: " + STATES.text(id));
                }
            }
            assertEquals(1, thin, STATES.text(id));
        }
    }

    /**
     * A closed door draws its hinge's form, and an open one the other hinge's form turned, so the
     * hinge stays where it was; the upper half draws the upper form.
     */
    @Test
    void testForms() {
        assertEquals(
                OrientKind.LEFT,
                STATES.form(STATES.id(STATES.block(DOOR, "half=lower,hinge=left,open=false"))));
        assertEquals(
                OrientKind.RIGHT,
                STATES.form(STATES.id(STATES.block(DOOR, "half=lower,hinge=left,open=true"))));
        assertEquals(
                OrientKind.LEFT,
                STATES.form(STATES.id(STATES.block(DOOR, "half=lower,hinge=right,open=true"))));
        assertEquals(
                OrientKind.UPPER,
                STATES.form(STATES.id(STATES.block(DOOR, "half=upper,hinge=right,open=true"))));
    }

    /** Placing puts both halves, facing the way the player looks, and needs room for both. */
    @Test
    void testPlacingBothHalves() {
        final Grid grid = floor();
        final List<Placing.Change> placed = place(grid, 0, 0, Angle.QUARTER);
        assertNotNull(placed);
        assertEquals(2, placed.size());
        grid.apply(placed);
        assertEquals("t:door[facing=east,half=lower,hinge=left,open=false]", grid.text(0, 0, 0));
        assertEquals("t:door[facing=east,half=upper,hinge=left,open=false]", grid.text(0, 1, 0));
        grid.put(2, 1, 0, STONE, "");
        assertNull(place(grid, 2, 0, 0), "no room for the upper half");
        assertNull(place(grid, 0, 3, 0), "no floor");
    }

    /**
     * The hinge goes against a wall, away from a door beside it so the two make a double door, and
     * otherwise on the side of the cell clicked.
     */
    @Test
    void testHinge() {
        final Grid grid = floor();
        // Facing north, the left is the west
        grid.put(-1, 0, 0, STONE, "");
        grid.put(-1, 1, 0, STONE, "");
        grid.apply(place(grid, 0, 0, 0));
        assertEquals(
                "t:door[facing=north,half=lower,hinge=left,open=false]",
                grid.text(0, 0, 0),
                "against the wall on the left");
        final List<Placing.Change> second = place(grid, 1, 0, 0);
        grid.apply(second);
        assertEquals(
                "t:door[facing=north,half=lower,hinge=right,open=false]",
                grid.text(1, 0, 0),
                "beside a door, the hinge goes on the far side");
        final Aim.Hit eastHalf =
                new Aim.Hit(
                        -3,
                        -1,
                        0,
                        Aim.UP,
                        Fixed.ONE,
                        (-3L << Fixed.SHIFT) + Fixed.ONE * 3 / 4,
                        0,
                        Fixed.ONE / 2);
        assertEquals(
                OrientKind.RIGHT,
                DOORS.hinge(DOOR, 0, new Placing.Target(-3, 0, 0), eastHalf, grid),
                "clicked on the east half, the right of a north-facing door");
    }

    /**
     * Opening either half opens both, and the other door of a double door; closing closes them; a
     * door beside it that isn't its pair stays as it is.
     */
    @Test
    void testOpening() {
        final Grid grid = floor();
        grid.put(0, 0, 0, DOOR, "facing=north,half=lower,hinge=left");
        grid.put(0, 1, 0, DOOR, "facing=north,half=upper,hinge=left");
        grid.put(1, 0, 0, OTHER_DOOR, "facing=north,half=lower,hinge=right");
        grid.put(1, 1, 0, OTHER_DOOR, "facing=north,half=upper,hinge=right");
        grid.put(-1, 0, 0, DOOR, "facing=north,half=lower,hinge=right");
        grid.put(-1, 1, 0, DOOR, "facing=north,half=upper,hinge=right");
        final List<Placing.Change> opened = DOORS.toggled(0, 1, 0, grid);
        assertEquals(4, opened.size(), opened.toString());
        grid.apply(opened);
        assertTrue(DOORS.isOpen(grid.block(0, 0, 0)));
        assertTrue(DOORS.isOpen(grid.block(0, 1, 0)));
        assertTrue(DOORS.isOpen(grid.block(1, 0, 0)), "the double door's other half");
        assertTrue(DOORS.isOpen(grid.block(1, 1, 0)));
        assertFalse(DOORS.isOpen(grid.block(-1, 0, 0)), "hinged toward it: not its pair");
        assertEquals(List.of(), DOORS.opened(0, 0, 0, true, grid), "already open");
        grid.apply(DOORS.toggled(1, 0, 0, grid));
        assertFalse(DOORS.isOpen(grid.block(0, 1, 0)), "closing the other closes both");
        assertEquals(List.of(), DOORS.toggled(0, -1, 0, grid), "stone isn't a door");
        for (int dy = 0; dy < 2; ++dy) {
            final int id = STATES.id(grid.block(0, dy, 0));
            assertEquals("north", STATES.value(id, OrientKind.KEY_FACING));
            assertEquals("left", STATES.value(id, OrientKind.KEY_HINGE));
        }
    }

    /**
     * Breaking either half takes the other with it, dropping nothing more; a door losing its floor
     * breaks and drops once.
     */
    @Test
    void testBreakingEitherHalf() {
        for (int broken = 0; broken < 2; ++broken) {
            final Grid grid = floor();
            grid.put(0, 0, 0, DOOR, "half=lower");
            grid.put(0, 1, 0, DOOR, "half=upper");
            assertTrue(STATES.whole(STATES.id(grid.block(0, 0, 0)), 0, 0, 0, grid));
            final NeighborUpdates updates = new NeighborUpdates(STATES, RULES);
            grid.set(0, broken, 0, World.AIR);
            updates.changed(0, broken, 0);
            final List<NeighborUpdates.Change> made = new ArrayList<>();
            updates.run(grid, NeighborUpdates.MAX_UPDATES, made::add);
            assertEquals(1, made.size(), made.toString());
            assertFalse(made.getFirst().broke(), "the half broken first drops the item");
            assertEquals(World.AIR, grid.block(0, 1 - broken, 0));
        }
        final Grid grid = floor();
        grid.put(0, 0, 0, DOOR, "half=lower");
        grid.put(0, 1, 0, DOOR, "half=upper");
        final NeighborUpdates updates = new NeighborUpdates(STATES, RULES);
        grid.set(0, -1, 0, World.AIR);
        updates.changed(0, -1, 0);
        final List<NeighborUpdates.Change> made = new ArrayList<>();
        updates.run(grid, NeighborUpdates.MAX_UPDATES, made::add);
        assertEquals(2, made.size(), made.toString());
        assertEquals(1, made.stream().filter(NeighborUpdates.Change::broke).count(), "drops once");
        assertEquals(World.AIR, grid.block(0, 1, 0));
    }

    /** The upper half stands on the lower, needing no floor of its own. */
    @Test
    void testUpperNeedsNoFloor() {
        assertEquals(0, STATES.supportFaces(STATES.id(STATES.block(DOOR, "half=upper"))));
        assertEquals(
                1 << Aim.DOWN, STATES.supportFaces(STATES.id(STATES.block(DOOR, "half=lower"))));
        assertEquals(Aim.UP, STATES.otherHalf(STATES.id(STATES.block(DOOR, "half=lower"))));
        assertEquals(Aim.DOWN, STATES.otherHalf(STATES.id(STATES.block(DOOR, "half=upper"))));
        assertEquals(StateTable.ONE_CELL, STATES.otherHalf(STATES.id(STATES.block(STONE, ""))));
    }
}
