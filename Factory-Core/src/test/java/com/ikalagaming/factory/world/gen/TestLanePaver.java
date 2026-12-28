package com.ikalagaming.factory.world.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.OrientKind;
import com.ikalagaming.factory.world.StateList;
import com.ikalagaming.factory.world.World;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Tests for how lanes and door paths get over rough ground and water. */
class TestLanePaver {

    /** What the lanes are made of. */
    private static final Block LANE = new Block("test:lane", null);

    /** The bridges' deck. */
    private static final String DECK = "test:deck";

    /** The stairs' block. */
    private static final String STEPS = "test:steps";

    /** How lanes are built in these tests. */
    private static final LaneWorks WORKS =
            new LaneWorks(
                    new Block(STEPS, StateList.node(Map.of(OrientKind.KEY_FACING, "north"))),
                    new Block("test:fill", null),
                    new Block(DECK, null),
                    new Block("test:railing", null),
                    24,
                    3);

    /** Nothing belongs to anything else. */
    private static final LanePaver.Columns NOWHERE = (x, z) -> false;

    /** How high the ground is in a column. */
    @FunctionalInterface
    private interface Hill {
        /**
         * The first open position over the ground.
         *
         * @param x The column's x.
         * @param z The column's z.
         * @return The height, or {@link Structures#UNDER_WATER}.
         */
        long at(long x, long z);
    }

    /**
     * A finder of the ground on a hill, which answers only within the heights it is asked about.
     *
     * @param hill The hill.
     * @return The finder.
     */
    private static LanePaver.Ground ground(Hill hill) {
        return (x, z, from, to) -> {
            final long here = hill.at(x, z);
            return here == Structures.UNDER_WATER || here <= from && here >= to
                    ? here
                    : Structures.NO_GROUND;
        };
    }

    /**
     * A lane through some points.
     *
     * @param from The piece it leaves, or -1.
     * @param width How wide it is.
     * @param works How it is built, or null.
     * @param decks Whether each point is reached over a bridge.
     * @param points The points: x, z and the height.
     * @return The lane.
     */
    private static Structures.Lane lane(
            int from, int width, LaneWorks works, boolean[] decks, long[]... points) {
        final long[] xs = new long[points.length];
        final long[] zs = new long[points.length];
        final long[] ys = new long[points.length];
        for (int i = 0; i < points.length; ++i) {
            xs[i] = points[i][0];
            zs[i] = points[i][1];
            ys[i] = points[i][2];
        }
        return new Structures.Lane(
                from,
                -1,
                xs,
                zs,
                ys,
                width,
                LANE,
                3,
                false,
                works,
                decks,
                new Footprint(-99, -99, -99, 99, 99, 99));
    }

    /**
     * Something that writes blocks down by where they go.
     *
     * @param out Where they are written.
     * @return The writer.
     */
    private static LanePaver.Out into(Map<List<Long>, Block> out) {
        return (x, y, z, block) -> out.put(List.of(x, y, z), block);
    }

    /**
     * A block's ID where one was put.
     *
     * @param blocks The blocks.
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @return Its ID, or null if nothing was put there.
     */
    private static String name(Map<List<Long>, Block> blocks, long x, long y, long z) {
        final Block block = blocks.get(List.of(x, y, z));
        return block == null ? null : block.getName();
    }

    /**
     * Which way a block faces.
     *
     * @param block The block.
     * @return Its {@code facing} state.
     */
    private static String facing(Block block) {
        return StateList.valuesIn(block.getData()).get(OrientKind.KEY_FACING);
    }

    /** A lane up a slope has a stair on the lower side of every rise, facing up it. */
    @Test
    void testStairsWhereItClimbs() {
        final Map<List<Long>, Block> out = new HashMap<>();
        // Rises two blocks going east from 0 to 4, then lies level
        new LanePaver(ground((x, z) -> 10 + Math.clamp((x + 1) / 2, 0, 2)), NOWHERE, into(out))
                .lay(
                        lane(
                                -1,
                                3,
                                WORKS,
                                new boolean[3],
                                new long[] {0, 0, 10},
                                new long[] {4, 0, 12},
                                new long[] {8, 0, 12}));
        int stairs = 0;
        for (Map.Entry<List<Long>, Block> entry : out.entrySet()) {
            if (!STEPS.equals(entry.getValue().getName())) {
                continue;
            }
            ++stairs;
            assertEquals("east", facing(entry.getValue()));
            final List<Long> at = entry.getKey();
            assertEquals(
                    LANE.getName(),
                    name(out, at.get(0) + 1, at.get(1), at.get(2)),
                    "A stair doesn't lead up to the lane");
        }
        assertEquals(6, stairs, "Two rises, three wide");
        assertEquals(LANE.getName(), name(out, 8, 11, 1));
    }

    /** Where a lane turns a corner as it climbs, the stairs face the way it goes next. */
    @Test
    void testStairsAtACorner() {
        final Map<List<Long>, Block> out = new HashMap<>();
        // East to the corner at x 4, then south, a block up on the first step
        new LanePaver(ground((x, z) -> 10), NOWHERE, into(out))
                .lay(
                        lane(
                                -1,
                                1,
                                WORKS,
                                new boolean[3],
                                new long[] {0, 0, 10},
                                new long[] {4, 0, 10},
                                new long[] {4, 2, 12}));
        final Block stair = out.get(List.of(4L, 10L, 0L));
        assertEquals(STEPS, stair.getName());
        assertEquals("south", facing(stair));
    }

    /** Bumps are cut down to the lane, dips are banked up to it, and deeper ones are left. */
    @Test
    void testCutsAndBanks() {
        final Map<List<Long>, Block> out = new HashMap<>();
        final long[] heights = {10, 12, 8, 10, 30, 10, 10};
        new LanePaver(ground((x, z) -> heights[(int) x]), NOWHERE, into(out))
                .lay(
                        lane(
                                -1,
                                1,
                                WORKS,
                                new boolean[2],
                                new long[] {0, 0, 10},
                                new long[] {6, 0, 10}));
        assertEquals(World.AIR, out.get(List.of(1L, 10L, 0L)));
        assertEquals(World.AIR, out.get(List.of(1L, 11L, 0L)));
        assertEquals(LANE.getName(), name(out, 1, 9, 0));
        assertEquals("test:fill", name(out, 2, 8, 0));
        assertEquals(LANE.getName(), name(out, 2, 9, 0));
        assertNull(name(out, 4, 9, 0), "Nothing is dug through a cliff");
    }

    /** A bridge is a level deck between railings, with room to walk over it. */
    @Test
    void testBridge() {
        final Map<List<Long>, Block> out = new HashMap<>();
        new LanePaver(
                        ground((x, z) -> x > 0 && x < 8 ? Structures.UNDER_WATER : 10),
                        NOWHERE,
                        into(out))
                .lay(
                        lane(
                                -1,
                                3,
                                WORKS,
                                new boolean[] {false, true, true, false},
                                new long[] {0, 0, 10},
                                new long[] {4, 0, 10},
                                new long[] {8, 0, 10},
                                new long[] {12, 0, 10}));
        for (long x = 1; x < 8; ++x) {
            for (long z = -2; z <= 2; ++z) {
                assertEquals(DECK, name(out, x, 9, z));
                assertEquals(
                        Math.abs(z) == 2 ? "test:railing" : World.AIR.getName(),
                        name(out, x, 10, z));
            }
        }
        assertEquals(LANE.getName(), name(out, 12, 9, 0));
        assertNull(name(out, 12, 9, 2), "Railings end with the bridge");
    }

    /** A path goes around what stands in its way and stops where it meets its lane. */
    @Test
    void testPathGoesAround() {
        final Map<List<Long>, Block> out = new HashMap<>();
        final LanePaver.Columns wall = (x, z) -> z == 5 && x >= -3 && x <= 2;
        final boolean found =
                new LanePaver(ground((x, z) -> 10), wall, into(out))
                        .layPath(
                                lane(0, 1, WORKS, new boolean[1], new long[] {0, 10, 10}),
                                new LanePaver.Errand(0, 0, 10, new long[] {0, 10, 10}, 4),
                                (x, z) -> z == 10);
        assertTrue(found);
        assertEquals(LANE.getName(), name(out, 0, 9, 0));
        assertEquals(LANE.getName(), name(out, 3, 9, 5), "The short way around");
        for (List<Long> at : out.keySet()) {
            assertFalse(wall.test(at.get(0), at.get(2)), "The path runs through the wall");
            assertTrue(at.get(2) < 10, "The path runs over its lane");
        }
        assertEquals(13, out.size(), "Ten along and three to the side");
    }

    /** A path up a rise has a stair at it. */
    @Test
    void testPathClimbs() {
        final Map<List<Long>, Block> out = new HashMap<>();
        assertTrue(
                new LanePaver(ground((x, z) -> z < 3 ? 10 : 11), NOWHERE, into(out))
                        .layPath(
                                lane(0, 1, WORKS, new boolean[1], new long[] {0, 6, 11}),
                                new LanePaver.Errand(0, 0, 10, new long[] {0, 6, 11}, 4),
                                (x, z) -> z == 6));
        assertEquals(STEPS, name(out, 0, 10, 2));
        assertEquals("south", facing(out.get(List.of(0L, 10L, 2L))));
        assertEquals(LANE.getName(), name(out, 0, 10, 3));
        assertEquals(1, out.values().stream().filter(b -> STEPS.equals(b.getName())).count());
    }

    /** Where there is no way, nothing is laid. */
    @Test
    void testNoWay() {
        final Map<List<Long>, Block> out = new HashMap<>();
        assertFalse(
                new LanePaver(
                                ground((x, z) -> z == 3 ? Structures.UNDER_WATER : 10),
                                NOWHERE,
                                into(out))
                        .layPath(
                                lane(0, 1, WORKS, new boolean[1], new long[] {0, 6, 10}),
                                new LanePaver.Errand(0, 0, 10, new long[] {0, 6, 10}, 4),
                                (x, z) -> z == 6));
        assertTrue(out.isEmpty());
    }

    /** Which columns count as on a lane, along its points and across its width. */
    @Test
    void testOnAny() {
        final List<Structures.Lane> lanes =
                List.of(
                        lane(
                                -1,
                                3,
                                null,
                                new boolean[2],
                                new long[] {0, 0, 10},
                                new long[] {8, 4, 10}));
        assertTrue(LanePaver.onAny(lanes, 0, 0));
        assertTrue(LanePaver.onAny(lanes, 4, 2));
        assertTrue(LanePaver.onAny(lanes, 4, 3));
        assertFalse(LanePaver.onAny(lanes, 4, 4));
        assertFalse(LanePaver.onAny(lanes, 9, 4));
    }

    /** Village lanes cross water on bridges, landing dry, where they can't go around it. */
    @Test
    void testVillagesBridgeWater() {
        final WorldGenerator generator = TestStructures.generator("villages", "lanes");
        final Structures structures = generator.getStructures();
        int set = 0;
        while (!"lan:villages".equals(structures.sets().get(set).id())) {
            ++set;
        }
        final Map<ChunkPos, Chunk> chunks = new HashMap<>();
        int bridges = 0;
        for (int cell = 0; cell < 49 && bridges < 2; ++cell) {
            for (Structures.Lane lane :
                    structures.placement(set, cell % 7 - 3, cell / 7 - 3).lanes()) {
                for (int i = 1; i < lane.xs().length; ++i) {
                    if (lane.from() < 0) {
                        assertTrue(Math.abs(lane.ys()[i] - lane.ys()[i - 1]) <= 2, "Too steep");
                    }
                    if (!lane.decks()[i]) {
                        continue;
                    }
                    assertTrue(i + 1 == lane.xs().length || lane.xs().length > 2);
                    final Block deck =
                            at(generator, chunks, lane.xs()[i], lane.ys()[i] - 1, lane.zs()[i]);
                    assertEquals(DECK, deck.getName(), "A bridge without its deck");
                    ++bridges;
                }
                assertFalse(
                        lane.decks().length > 1 && lane.decks()[0],
                        "A lane sets out from a bridge");
            }
        }
        assertTrue(bridges > 0, "No lane met water, so this tests nothing");
    }

    /**
     * The block at a position, generating its chunk once.
     *
     * @param generator The generator.
     * @param chunks The chunks so far.
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @return The block.
     */
    private static Block at(
            WorldGenerator generator, Map<ChunkPos, Chunk> chunks, long x, long y, long z) {
        final int mask = World.CHUNK_SIZE - 1;
        return chunks.computeIfAbsent(ChunkPos.containing(x, y, z), generator::generate)
                .getBlock((int) x & mask, (int) y & mask, (int) z & mask);
    }
}
