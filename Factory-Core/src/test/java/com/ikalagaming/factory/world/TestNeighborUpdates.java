package com.ikalagaming.factory.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.sim.Aim;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.Fixed;

import lombok.NonNull;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Tests for support and {@link NeighborUpdates}. */
class TestNeighborUpdates {

    /** A ladder that needs the wall it faces. */
    private static final String LADDER = "t:held_ladder";

    /** A block that needs a solid floor under it. */
    private static final String POST = "t:post";

    /** Stone. */
    private static final String STONE = "t:stone";

    /** The blocks: those of {@link TestStateTable}, and the two that need support. */
    private static final Map<String, BlockDefinition> DEFINITIONS = definitions();

    /** Their states. */
    private static final StateTable STATES = StateTable.of(DEFINITIONS);

    /** Rules that place the ladder and stairs. */
    private static final Placing RULES =
            new Placing(Set.of(LADDER, TestStateTable.STAIRS), Set.of(), STATES);

    /**
     * The blocks of the tests.
     *
     * @return The definitions by name.
     */
    private static Map<String, BlockDefinition> definitions() {
        final Map<String, BlockDefinition> out = new HashMap<>(TestStateTable.definitions());
        out.put(
                LADDER,
                new BlockDefinition(
                        "t",
                        "held_ladder",
                        null,
                        List.of(),
                        BlockShape.of(0, 0, 0, 16, 16, 2),
                        Medium.AIR,
                        BreakRule.DEFAULT,
                        new BlockDefinition.States(
                                new StateList(
                                        List.of(OrientKind.KEY_FACING), List.of(OrientKind.SIDES)),
                                OrientKind.FACING,
                                PlaceKind.FACING_FACE),
                        null,
                        1 << RelativeFace.FRONT.face(),
                        1 << RelativeFace.FRONT.face()));
        out.put(
                POST,
                new BlockDefinition(
                        "t",
                        "post",
                        null,
                        List.of(),
                        BlockShape.FULL,
                        Medium.AIR,
                        BreakRule.DEFAULT,
                        BlockDefinition.States.NONE,
                        null,
                        0,
                        1 << RelativeFace.DOWN.face()));
        out.put(
                STONE,
                new BlockDefinition("t", "stone", null, List.of(), BlockShape.FULL, Medium.AIR));
        return out;
    }

    /** Blocks in a map: air where nothing was set, unknown in the cells marked so. */
    private static final class Grid implements NeighborUpdates.Blocks {
        /** The blocks set. */
        private final Map<List<Integer>, Block> blocks = new HashMap<>();

        /** Cells that aren't known, as in chunks not loaded. */
        private final Set<List<Integer>> unknown = new HashSet<>();

        @Override
        public Block block(int x, int y, int z) {
            final List<Integer> at = List.of(x, y, z);
            return unknown.contains(at) ? null : blocks.getOrDefault(at, World.AIR);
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
         * The name of the block somewhere.
         *
         * @param x Its x.
         * @param y Its y.
         * @param z Its z.
         * @return The name.
         */
        String name(int x, int y, int z) {
            return block(x, y, z).getName();
        }
    }

    /**
     * Whether a block is supported where it is in a grid.
     *
     * @param grid The grid.
     * @param x Its x.
     * @param y Its y.
     * @param z Its z.
     * @return True if supported.
     */
    private static boolean supported(Grid grid, int x, int y, int z) {
        return STATES.supported(STATES.id(grid.block(x, y, z)), x, y, z, grid);
    }

    /** Support faces turn with the block, as climbing faces do. */
    @Test
    void testSupportFacesTurn() {
        assertEquals(1 << Aim.NORTH, STATES.supportFaces(STATES.id(STATES.block(LADDER, ""))));
        assertEquals(
                1 << Aim.EAST, STATES.supportFaces(STATES.id(STATES.block(LADDER, "facing=east"))));
        assertEquals(1 << Aim.DOWN, STATES.supportFaces(STATES.id(STATES.block(POST, ""))));
        assertEquals(0, STATES.supportFaces(STATES.id(STATES.block(STONE, ""))));
        assertEquals(0, STATES.supportFaces(STATES.id(World.AIR)));
    }

    /** A ladder hangs on a whole face: stone or a stair's back, not air or a slab's side. */
    @Test
    void testSupported() {
        final Grid grid = new Grid();
        grid.put(0, 0, 0, LADDER, "facing=north");
        assertFalse(supported(grid, 0, 0, 0), "nothing to the north");
        grid.put(0, 0, -1, STONE, "");
        assertTrue(supported(grid, 0, 0, 0));
        grid.put(0, 0, -1, TestStateTable.SLAB, "half=bottom");
        assertFalse(supported(grid, 0, 0, 0), "a bottom slab's side is half open");
        grid.put(0, 0, -1, TestStateTable.STAIRS, "facing=north,half=bottom,shape=straight");
        assertFalse(supported(grid, 0, 0, 0), "a stair's front is stepped");
        grid.put(0, 0, -1, TestStateTable.STAIRS, "facing=south,half=bottom,shape=straight");
        assertTrue(supported(grid, 0, 0, 0), "a stair's back is whole");
        grid.unknown.add(List.of(0, 0, -1));
        assertTrue(supported(grid, 0, 0, 0), "unknown places hold, as at the edge of loading");
        grid.put(5, 5, 5, STONE, "");
        assertTrue(supported(grid, 5, 5, 5), "stone needs nothing");
    }

    /** Placing a block where it would have no support is refused. */
    @Test
    void testPlacingNeedsSupport() {
        final Grid grid = new Grid();
        // The south face of the block to the north of the origin was clicked
        final Aim.Hit hit = new Aim.Hit(0, 0, -1, Aim.SOUTH, Fixed.ONE, Fixed.ONE / 2);
        final Placing.Target origin = new Placing.Target(0, 0, 0);
        assertNull(RULES.placed(LADDER, hit, origin, 0, grid), "against air");
        grid.put(0, 0, -1, TestStateTable.SLAB, "half=bottom");
        assertNull(RULES.placed(LADDER, hit, origin, 0, grid), "against a slab's side");
        grid.put(0, 0, -1, STONE, "");
        assertEquals(
                STATES.block(LADDER, "facing=north"), RULES.placed(LADDER, hit, origin, 0, grid));
    }

    /** Taking out a ladder's wall drops that ladder alone, in the same run. */
    @Test
    void testLadderFallsWithItsWall() {
        final Grid grid = new Grid();
        for (int y = 0; y < 3; ++y) {
            grid.put(0, y, -1, STONE, "");
            grid.put(0, y, 0, LADDER, "facing=north");
        }
        final NeighborUpdates updates = new NeighborUpdates(STATES, RULES);
        grid.set(0, 1, -1, World.AIR);
        updates.changed(0, 1, -1);
        final List<NeighborUpdates.Change> made = new ArrayList<>();
        updates.run(grid, NeighborUpdates.MAX_UPDATES, made::add);
        assertEquals(1, made.size(), made.toString());
        final NeighborUpdates.Change change = made.getFirst();
        assertEquals(List.of(0, 1, 0), List.of(change.x(), change.y(), change.z()));
        assertTrue(change.broke());
        assertEquals(LADDER, change.before().getName());
        assertEquals(World.AIR_NAME, grid.name(0, 1, 0));
        assertEquals(LADDER, grid.name(0, 0, 0));
        assertEquals(LADDER, grid.name(0, 2, 0));
        assertTrue(updates.idle());
    }

    /**
     * Grid of posts on a stone floor, each on the one below.
     *
     * @param height How many posts.
     * @return The grid.
     */
    private static Grid tower(int height) {
        final Grid grid = new Grid();
        grid.put(0, 0, 0, STONE, "");
        for (int y = 1; y <= height; ++y) {
            grid.put(0, y, 0, POST, "");
        }
        return grid;
    }

    /** A tower falls from the bottom up; a small budget spreads it over runs, in the same order. */
    @Test
    void testCascadeAndBudget() {
        final Grid all = tower(10);
        final NeighborUpdates updates = new NeighborUpdates(STATES, RULES);
        all.set(0, 0, 0, World.AIR);
        updates.changed(0, 0, 0);
        final List<NeighborUpdates.Change> once = new ArrayList<>();
        updates.run(all, NeighborUpdates.MAX_UPDATES, once::add);
        assertEquals(10, once.size());
        for (int i = 0; i < once.size(); ++i) {
            assertEquals(i + 1, once.get(i).y(), "the lowest falls first");
            assertTrue(once.get(i).broke());
        }
        assertTrue(updates.idle());

        final Grid slow = tower(10);
        final NeighborUpdates budgeted = new NeighborUpdates(STATES, RULES);
        slow.set(0, 0, 0, World.AIR);
        budgeted.changed(0, 0, 0);
        final List<NeighborUpdates.Change> spread = new ArrayList<>();
        int runs = 0;
        while (!budgeted.idle()) {
            final int used = budgeted.run(slow, 4, spread::add);
            assertTrue(used <= 4);
            ++runs;
        }
        assertTrue(runs > 1, "it took more than one run");
        assertEquals(once, spread, "the same changes in the same order");
    }

    /** Stairs take the corners their neighbors give them, as reshaping does when placing. */
    @Test
    void testStairsFollow() {
        final Grid grid = new Grid();
        grid.put(0, 0, 0, TestStateTable.STAIRS, "facing=north,half=bottom,shape=straight");
        grid.put(0, 0, -1, TestStateTable.STAIRS, "facing=west,half=bottom,shape=straight");
        final List<Placing.Change> expected = RULES.reshapedAround(0, 0, -1, grid);
        assertFalse(expected.isEmpty(), "the setup turns a corner");
        final NeighborUpdates updates = new NeighborUpdates(STATES, RULES);
        updates.changed(0, 0, -1);
        final List<NeighborUpdates.Change> made = new ArrayList<>();
        updates.run(grid, NeighborUpdates.MAX_UPDATES, made::add);
        assertEquals(expected.size(), made.size(), made.toString());
        for (int i = 0; i < made.size(); ++i) {
            assertEquals(expected.get(i).block(), made.get(i).after());
            assertFalse(made.get(i).broke());
        }
    }

    /** A block the table doesn't know is left alone, and holds what hangs on it. */
    @Test
    void testUnknownBlocks() {
        final Grid grid = new Grid();
        grid.set(0, 0, -1, new Block("t:mystery", null));
        grid.put(0, 0, 0, LADDER, "facing=north");
        final NeighborUpdates updates = new NeighborUpdates(STATES, RULES);
        updates.changed(0, 0, -1);
        updates.changed(0, 0, 1);
        final List<NeighborUpdates.Change> made = new ArrayList<>();
        updates.run(grid, NeighborUpdates.MAX_UPDATES, made::add);
        assertTrue(made.isEmpty(), made.toString());
        assertEquals(LADDER, grid.name(0, 0, 0));
    }
}
