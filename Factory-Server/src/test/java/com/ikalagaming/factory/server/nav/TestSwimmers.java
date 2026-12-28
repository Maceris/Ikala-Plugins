package com.ikalagaming.factory.server.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.BlockView;
import com.ikalagaming.factory.sim.Body;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.Gait;
import com.ikalagaming.factory.sim.MoveMode;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.sim.PlayerSimulation;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.Meters;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.SizeClass;
import com.ikalagaming.factory.world.World;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Tests for swimmers: open water is kept as leaves, a swimmer swims in off the bank, across and out
 * onto an island a block above the water, which nothing that doesn't swim reaches; it swims to a
 * goal in the water; and a fish never leaves the water.
 */
class TestSwimmers {

    /** The most frames a trip may take. */
    private static final int FRAMES = 3000;

    /** Chunks along x and z in the generated worlds. */
    private static final int SIDE = 6;

    /** Long trips per generated world. */
    private static final int TRIPS = 40;

    /** Lakes per generated world. */
    private static final int LAKES = 12;

    /** Where the water's surface is, and the ground around it. */
    private static final int SURFACE = 5;

    /** A small swimmer that jumps a block, enough to climb out onto the island. */
    private static final MovementProfile OTTER = profile("t:otter", 1.1, 2, true);

    /** A small walker that doesn't swim. */
    private static final MovementProfile WALKER = profile("t:walker", 1.1, 0, true);

    /** A fish. */
    private static final MovementProfile FISH = profile("t:fish", 0, 3, false);

    /** Their body. */
    private static final Body BODY = Meters.body(0.4, 0.4, 0.3);

    /** The pond world. */
    private final Map<ChunkPos, Chunk> world = NavFixtures.world("pond.txt");

    /** Navigation over it. */
    private final Navigation navigation = TestHierarchy.navigation(world);

    /** The blocks, for movement. */
    private final BlockView blocks = NavFixtures.blocks(world);

    /**
     * A small profile.
     *
     * @param name The name.
     * @param jump How high it jumps, in meters.
     * @param swim How fast it swims, 0 for not at all.
     * @param leaves Whether it leaves the water.
     * @return The profile.
     */
    private static MovementProfile profile(String name, double jump, double swim, boolean leaves) {
        return new MovementProfile(
                name,
                SizeClass.SMALL,
                1.5,
                2,
                jump,
                1,
                3,
                6,
                500,
                MovementProfile.Climbing.NONE,
                0,
                false,
                MovementProfile.Harmful.AVOID,
                5000,
                0,
                swim,
                leaves);
    }

    /**
     * The moves of a kind out of a place.
     *
     * @param profile Who moves.
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @param kind The kind.
     * @return The moves.
     */
    private List<Move> moves(MovementProfile profile, int x, int y, int z, Move.Kind kind) {
        final List<Move> found = new ArrayList<>();
        new MoveGenerator(navigation.view(), profile)
                .moves(
                        x,
                        y,
                        z,
                        move -> {
                            if (move.kind() == kind) {
                                found.add(move);
                            }
                        });
        return found;
    }

    /**
     * Water over the pond's bottom is in water leaves, not air ones; the bottom is standing places,
     * and the ground none.
     */
    @Test
    void testWaterLeaves() {
        final NavView view = navigation.view();
        assertTrue(view.leafSide(SizeClass.SMALL, NavView.WATER_LEAVES, 3, 3, 3) > 0);
        assertEquals(0, view.leafSide(SizeClass.SMALL, NavView.AIR_LEAVES, 3, 3, 3));
        assertTrue(view.isWater(3, 3, 3));
        assertTrue(view.fits(SizeClass.SMALL, 3, 1, 3), "the bottom");
        assertEquals(0, view.leafSide(SizeClass.SMALL, NavView.WATER_LEAVES, 3, 1, 3));
        assertEquals(0, view.leafSide(SizeClass.SMALL, NavView.WATER_LEAVES, 0, 3, 3));
        assertTrue(view.airSide(SizeClass.SMALL, 3, SURFACE + 1, 3) > 0, "air over the water");
        assertTrue(view.under(SizeClass.SMALL, 3, BlockShape.CELL, 3));
        assertFalse(view.under(SizeClass.SMALL, 0, SURFACE * BlockShape.CELL, 3));
    }

    /**
     * A swimmer swims in off the bank, across, and out onto the island from beside it; one that
     * doesn't swim has none of these.
     */
    @Test
    void testMoves() {
        final List<Move> in = moves(OTTER, 1, SURFACE, 4, Move.Kind.SWIM_IN);
        assertFalse(in.isEmpty(), "off the bank");
        assertTrue(moves(WALKER, 1, SURFACE, 4, Move.Kind.SWIM_IN).isEmpty());
        final NavView view = navigation.view();
        final long beside = view.leaf(SizeClass.SMALL, NavView.WATER_LEAVES, 4, SURFACE - 1, 4);
        final int bx = NavView.unpackX(beside);
        final int by = NavView.unpackY(beside);
        final int bz = NavView.unpackZ(beside);
        assertFalse(moves(OTTER, bx, by, bz, Move.Kind.SWIM).isEmpty());
        final List<Move> out = moves(OTTER, bx, by, bz, Move.Kind.SWIM_OUT);
        assertTrue(
                out.stream().anyMatch(move -> move.y() == SURFACE + 1 && move.x() == 5),
                "onto the island: " + out);
        assertFalse(moves(OTTER, 3, 1, 3, Move.Kind.SWIM_IN).isEmpty(), "up off the bottom");
        assertEquals(Reach.SWIMMING, Reach.of(in.getFirst(), 1, 4, SURFACE * BlockShape.CELL));
    }

    /** A swimmer on the bank swims to the island and climbs out; a walker finds no way. */
    @Test
    void testSwimsToIsland() {
        final Movement end = follow(OTTER, standing(0, SURFACE, 4), 5, SURFACE + 1, 4, true);
        assertEquals((SURFACE + 1) * Fixed.ONE, end.y(), "on the island");
        follow(WALKER, standing(0, SURFACE, 4), 5, SURFACE + 1, 4, false);
    }

    /** A swimmer sent to a cell in the water swims there. */
    @Test
    void testSwimsToWaterGoal() {
        final Movement end = follow(OTTER, standing(0, SURFACE, 4), 8, 3, 7, true);
        assertEquals(8, end.x() >> Fixed.SHIFT);
        assertEquals(7, end.z() >> Fixed.SHIFT);
        assertTrue(blocks.fluid(8, (int) (end.y() >> Fixed.SHIFT), 7), "in the water");
    }

    /**
     * A fish walking the pond's bottom goes along it at its swim speed: the follower paces walks
     * under water as movement moves it there, not at its slow walk speed.
     */
    @Test
    void testFishAlongBottom() {
        final NavPath path =
                new NavPath(
                        List.of(
                                new Move(Move.Kind.START, 3, 1, 2, BlockShape.CELL, 0),
                                new Move(Move.Kind.WALK, 8, 1, 2, BlockShape.CELL, 1667)),
                        true,
                        1667,
                        0);
        final PathFollower follower = new PathFollower(path, FISH, BODY, navigation.view());
        final Gait gait = FISH.gait();
        Movement movement = standing(3, 1, 2);
        int frame = 0;
        while (follower.status() == PathFollower.Status.FOLLOWING && frame < FRAMES) {
            movement =
                    PlayerSimulation.move(movement, follower.input(movement), blocks, BODY, gait);
            ++frame;
        }
        assertEquals(PathFollower.Status.ARRIVED, follower.status());
        // 5 m at 3 m/s is 104 frames; at its walk speed, three times that
        assertTrue(frame < 160, frame + " frames");
    }

    /**
     * A block set in a fish's way counts as a change to its path, though a fish searches no
     * hierarchy; one far off doesn't.
     */
    @Test
    void testEditsOnAFishsWay() {
        final NavPath path =
                navigation.search(
                        FISH,
                        Fixed.ONE * 3 + Fixed.ONE / 2,
                        Fixed.ONE * 3,
                        Fixed.ONE * 2 + Fixed.ONE / 2,
                        8,
                        3,
                        7,
                        PathSearch.DEFAULT_LIMIT);
        assertTrue(path.reached());
        final long version = navigation.version();
        final ChunkPos pos = new ChunkPos(0, 0, 0);
        NavFixtures.set(world, 1, 14, 14, NavFixtures.STONE);
        navigation.blocksChanged(
                Map.of(pos, world.get(pos).copy()), List.of(new int[] {1, 14, 14}));
        assertTrue(navigation.version() > version);
        assertFalse(navigation.changedAhead(version, path.moves(), 1));
        final Move on = path.moves().get(1);
        NavFixtures.set(world, on.x(), on.y(), on.z(), NavFixtures.STONE);
        navigation.blocksChanged(
                Map.of(pos, world.get(pos).copy()), List.of(new int[] {on.x(), on.y(), on.z()}));
        assertTrue(navigation.changedAhead(version, path.moves(), 1));
    }

    /** A fish swims across the pond but never onto the bank. */
    @Test
    void testFishStaysIn() {
        final Movement start =
                new Movement(
                        MoveMode.WALKING,
                        Fixed.ONE * 3 + Fixed.ONE / 2,
                        Fixed.ONE * 3,
                        Fixed.ONE * 2 + Fixed.ONE / 2,
                        0,
                        0,
                        0,
                        0,
                        0,
                        false);
        final Movement end = follow(FISH, start, 8, 3, 7, true);
        assertEquals(8, end.x() >> Fixed.SHIFT);
        follow(FISH, start, 0, SURFACE, 4, false);
    }

    /**
     * Long trips for a swimmer over generated terrain with lakes, from standing places to standing
     * places and leaves in the water, searched over the levels: each finds the goal exactly when
     * plain A* does, never cheaper, and the plain paths do swim.
     */
    @Test
    void testMatchesPlainSearch() {
        int swims = 0;
        int found = 0;
        for (long seed = 1; seed <= 2; ++seed) {
            final Navigation over = TestHierarchy.navigation(flooded(seed, SIDE));
            final List<ChunkPos> middle = TestHierarchy.middle(SIDE);
            final List<Long> standing = TestHierarchy.places(over, middle);
            final List<Long> water = leaves(over, middle);
            assertFalse(water.isEmpty());
            final Hierarchy hierarchy = over.hierarchy(OTTER);
            final Random random = new Random(seed);
            int trips = 0;
            while (trips < TRIPS) {
                final long start = standing.get(random.nextInt(standing.size()));
                final List<Long> goals = trips % 2 == 0 ? standing : water;
                final long goal = goals.get(random.nextInt(goals.size()));
                if (LevelSearch.distance(start, goal) < LevelSearch.SHORT_TRIP) {
                    continue;
                }
                ++trips;
                final NavPath best = PathSearch.search(over.view(), OTTER, start, goal, 1_000_000);
                final TestLevelSearch.Trip trip =
                        TestLevelSearch.trip(
                                hierarchy, over.view(), OTTER, start, goal, LevelSearch.NEAR);
                final String what = seed + ": " + start + " to " + goal;
                assertEquals(best.reached(), trip.reached(), what);
                if (best.reached()) {
                    ++found;
                    assertTrue(trip.cost() >= best.cost(), trip.cost() + " < " + best.cost());
                    swims += (int) best.moves().stream().filter(m -> m.kind().swims()).count();
                }
            }
        }
        assertTrue(found > 0);
        assertTrue(swims > 0);
    }

    /**
     * A block set in a layer of deep water some way in from a chunk's face, far from any standing
     * place, which splits the water leaves around it for every class it crowds, up to the largest:
     * the hierarchy built again matches a fresh one, for every distance from each face.
     */
    @Test
    void testDeepEditsMatchFreshBuilds() {
        final int mid = World.CHUNK_SIZE / 2;
        final int last = World.CHUNK_SIZE - 1;
        final int deep = World.CHUNK_SIZE;
        for (int in = 0; in < mid; ++in) {
            final int[][] blocks = {
                {in, deep + mid, mid},
                {last - in, deep + mid, mid},
                {mid, deep + in, mid},
                {mid, deep + last - in, mid},
                {mid, deep + mid, in},
                {mid, deep + mid, last - in}
            };
            for (int[] block : blocks) {
                final Map<ChunkPos, Chunk> fresh = NavFixtures.world("aviary.txt");
                // The whole layer of chunks over the floor's, so the water goes on past each face
                for (int y = deep; y < deep + World.CHUNK_SIZE; ++y) {
                    for (int z = -World.CHUNK_SIZE; z < 2 * World.CHUNK_SIZE; ++z) {
                        for (int x = -World.CHUNK_SIZE; x < 2 * World.CHUNK_SIZE; ++x) {
                            NavFixtures.set(fresh, x, y, z, NavFixtures.WATER);
                        }
                    }
                }
                final Navigation over = TestHierarchy.navigation(fresh);
                final Hierarchy hierarchy = over.hierarchy(OTTER);
                final List<ChunkPos> chunks = new ArrayList<>(fresh.keySet());
                chunks.forEach(hierarchy::groups);
                for (int level = GroupRef.CHUNK_LEVEL + 1; level <= hierarchy.top(); ++level) {
                    hierarchy.upper(level, 0, 0, 0);
                }
                NavFixtures.set(fresh, block[0], block[1], block[2], NavFixtures.STONE);
                final ChunkPos pos = ChunkPos.containing(block[0], block[1], block[2]);
                over.blocksChanged(Map.of(pos, fresh.get(pos).copy()), List.of(block));
                TestEdits.assertMatchesFresh(over, hierarchy, chunks, in);
            }
        }
    }

    /**
     * Generated terrain with solid ground under its floor and seeded round lakes four blocks deep
     * in it, their water level with the floor's top; pillars in them stand as islands.
     *
     * @param seed The seed.
     * @param side Chunks along x and z.
     * @return The chunks.
     */
    static Map<ChunkPos, Chunk> flooded(long seed, int side) {
        final Map<ChunkPos, Chunk> flooded = TestHierarchy.generated(seed, side);
        final int size = side * World.CHUNK_SIZE;
        final int floor = TestHierarchy.FLOOR;
        for (int z = 0; z < size; ++z) {
            for (int x = 0; x < size; ++x) {
                for (int y = floor - 4; y < floor; ++y) {
                    NavFixtures.set(flooded, x, y, z, NavFixtures.STONE);
                }
            }
        }
        final Random random = new Random(seed);
        for (int lake = 0; lake < LAKES; ++lake) {
            final int cx = World.CHUNK_SIZE + random.nextInt(size - 2 * World.CHUNK_SIZE);
            final int cz = World.CHUNK_SIZE + random.nextInt(size - 2 * World.CHUNK_SIZE);
            final int radius = 3 + random.nextInt(4);
            for (int z = cz - radius; z <= cz + radius; ++z) {
                for (int x = cx - radius; x <= cx + radius; ++x) {
                    final int dx = x - cx;
                    final int dz = z - cz;
                    if (dx * dx + dz * dz > radius * radius
                            || NavFixtures.STONE.equals(block(flooded, x, floor + 1, z))) {
                        continue;
                    }
                    for (int y = floor - 3; y <= floor; ++y) {
                        NavFixtures.set(flooded, x, y, z, NavFixtures.WATER);
                    }
                }
            }
        }
        return flooded;
    }

    /**
     * The block at a cell.
     *
     * @param chunks The world.
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @return The block.
     */
    private static Block block(Map<ChunkPos, Chunk> chunks, int x, int y, int z) {
        return chunks.get(ChunkPos.containing(x, y, z))
                .getBlock(
                        Math.floorMod(x, World.CHUNK_SIZE),
                        Math.floorMod(y, World.CHUNK_SIZE),
                        Math.floorMod(z, World.CHUNK_SIZE));
    }

    /**
     * Every water leaf a small swimmer fits in, in some chunks.
     *
     * @param over The navigation.
     * @param chunks The chunks.
     * @return The packed leaves.
     */
    private static List<Long> leaves(Navigation over, List<ChunkPos> chunks) {
        final NavView view = over.view();
        final List<Long> leaves = new ArrayList<>();
        for (ChunkPos pos : chunks) {
            for (int i = 0; i < World.CHUNK_VOLUME; ++i) {
                final int x = (int) pos.blockX() + ChunkGroups.indexX(i);
                final int y = (int) pos.blockY() + ChunkGroups.indexY(i);
                final int z = (int) pos.blockZ() + ChunkGroups.indexZ(i);
                if (view.corner(SizeClass.SMALL, NavView.WATER_LEAVES, x, y, z)) {
                    leaves.add(NavView.pack(x, y, z));
                }
            }
        }
        return leaves;
    }

    /**
     * A body standing in the middle of a cell.
     *
     * @param x The cell's x.
     * @param y The cell's y, the floor at its bottom.
     * @param z The cell's z.
     * @return The movement.
     */
    private static Movement standing(int x, int y, int z) {
        return new Movement(
                MoveMode.WALKING,
                Fixed.ONE * x + Fixed.ONE / 2,
                Fixed.ONE * y,
                Fixed.ONE * z + Fixed.ONE / 2,
                0,
                0,
                0,
                0,
                0,
                true);
    }

    /**
     * Send a body to a goal and move it until it arrives or gives up.
     *
     * @param profile How it moves.
     * @param start Where it starts.
     * @param x The goal's x.
     * @param y The goal's y.
     * @param z The goal's z.
     * @param arrives Whether it should arrive, else give up.
     * @return Where it ended.
     */
    private Movement follow(
            MovementProfile profile, Movement start, int x, int y, int z, boolean arrives) {
        final GoTo goTo = new GoTo(navigation, profile, BODY, x, y, z);
        final Gait gait = profile.gait();
        Movement movement = start;
        for (int frame = 0; frame < FRAMES; ++frame) {
            final PlayerInput input = goTo.input(frame, movement, name -> null);
            if (goTo.status() == GoTo.Status.ARRIVED || goTo.status() == GoTo.Status.GAVE_UP) {
                break;
            }
            movement = PlayerSimulation.move(movement, input, blocks, BODY, gait);
        }
        assertEquals(
                arrives ? GoTo.Status.ARRIVED : GoTo.Status.GAVE_UP,
                goTo.status(),
                profile.name() + " at " + movement + " on " + goTo.path());
        return movement;
    }
}
