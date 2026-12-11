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
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkBlockView;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.Meters;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.SizeClass;
import com.ikalagaming.factory.world.World;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;

/**
 * Tests for fliers: open air is kept as leaves of up to a box, a flier takes off, flies and lands
 * between them and standing places, and follows paths over a wall, onto a pillar and to a goal in
 * the air; nothing that doesn't fly gets there.
 */
class TestFlying {

    /** The most frames a trip may take. */
    private static final int FRAMES = 3000;

    /** A bird: small, flies at 6 m/s. */
    private static final MovementProfile BIRD =
            new MovementProfile(
                    "t:bird",
                    SizeClass.SMALL,
                    1.5,
                    2,
                    0.6,
                    1,
                    3,
                    6,
                    500,
                    MovementProfile.Climbing.NONE,
                    0,
                    false,
                    MovementProfile.Harmful.AVOID,
                    5000,
                    6);

    /** The same, walking only. */
    private static final MovementProfile WALKER =
            new MovementProfile("t:walker", SizeClass.SMALL, 1.5, 2, 0.6, 1, 3, 6, 500);

    /** Its body. */
    private static final Body BODY = Meters.body(0.4, 0.4, 0.3);

    /** Chunks along x and z in the generated worlds. */
    private static final int SIDE = 6;

    /** Long trips per generated world. */
    private static final int TRIPS = 40;

    /** Where the pillar's top is. */
    private static final int TOP = 9;

    /** The aviary world. */
    private final Map<ChunkPos, Chunk> world = NavFixtures.world("aviary.txt");

    /** Navigation over it. */
    private final Navigation navigation = TestHierarchy.navigation(world);

    /** The blocks, for movement. */
    private final BlockView blocks = new ChunkBlockView(world::get, NavFixtures.BLOCKS.shapes());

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
     * Air over the floor is kept as leaves lined up on their size, a box's worth high up; cells
     * with a floor, and solid ones, have none.
     */
    @Test
    void testAirLeaves() {
        final NavChunk chunk = navigation.chunk(new ChunkPos(0, 0, 0)).orElseThrow();
        assertTrue(chunk.airCount() > 0);
        final NavView view = navigation.view();
        assertEquals(4, view.airSide(SizeClass.SMALL, 1, 13, 1), "a box of open sky");
        assertEquals(NavView.pack(0, 12, 0), view.airLeaf(SizeClass.SMALL, 1, 13, 1));
        assertTrue(view.flies(SizeClass.SMALL, 0, 12, 0));
        assertFalse(view.flies(SizeClass.SMALL, 1, 13, 1), "not the leaf's corner");
        assertEquals(0, view.airSide(SizeClass.SMALL, 2, 1, 9), "a standing place");
        assertEquals(0, view.airSide(SizeClass.SMALL, 6, 4, 2), "inside the pillar");
        assertTrue(view.airSide(SizeClass.SMALL, 2, 2, 9) > 0, "a block over the floor");
        assertTrue(view.fits(SizeClass.SMALL, 6, TOP, 2), "the pillar's top");
    }

    /**
     * A bird takes off from the floor into the air above, flies between leaves, and lands on the
     * pillar's top from above it; something that doesn't fly has none of these.
     */
    @Test
    void testMoves() {
        final NavView view = navigation.view();
        final List<Move> up = moves(BIRD, 2, 1, 9, Move.Kind.TAKE_OFF);
        final long overhead = view.airLeaf(SizeClass.SMALL, 2, 2, 9);
        assertTrue(up.stream().anyMatch(move -> move.place() == overhead), up.toString());
        assertTrue(moves(WALKER, 2, 1, 9, Move.Kind.TAKE_OFF).isEmpty());
        final long above = view.airLeaf(SizeClass.SMALL, 6, TOP + 1, 2);
        final int ax = NavView.unpackX(above);
        final int ay = NavView.unpackY(above);
        final int az = NavView.unpackZ(above);
        assertFalse(moves(BIRD, ax, ay, az, Move.Kind.FLY).isEmpty());
        final List<Move> landings = moves(BIRD, ax, ay, az, Move.Kind.LAND);
        assertTrue(
                landings.stream()
                        .anyMatch(move -> move.y() == TOP && move.feet() == TOP * BlockShape.CELL),
                "from " + ax + " " + ay + " " + az + ": " + landings);
        assertEquals(Reach.FLYING, Reach.of(up.getFirst(), 2, 9, BlockShape.CELL));
    }

    /** A bird on the floor flies over the wall and lands on the pillar; a walker finds no way. */
    @Test
    void testFliesOntoPillar() {
        final Movement end =
                follow(BIRD, standing(2, 1, 9), 6, TOP, 2, GoTo.Status.ARRIVED).orElseThrow();
        assertEquals(TOP * Fixed.ONE, end.y(), "on the pillar");
        assertTrue(end.onGround());
        follow(WALKER, standing(2, 1, 9), 6, TOP, 2, GoTo.Status.GAVE_UP);
    }

    /**
     * A bird sent to a cell in the air flies there, not just into the large leaf around it, and
     * hovers; the path to it still counts as valid.
     */
    @Test
    void testHoversAtAirGoal() {
        final GoTo goTo = new GoTo(navigation, BIRD, BODY, 2, 6, 2);
        Movement movement = standing(2, 1, 9);
        final Gait gait = BIRD.gait();
        int arrived = -1;
        for (int frame = 0; frame < FRAMES; ++frame) {
            final PlayerInput input = goTo.input(frame, movement, name -> null);
            if (goTo.status() == GoTo.Status.ARRIVED && arrived < 0) {
                arrived = frame;
            }
            if (goTo.status() == GoTo.Status.GAVE_UP || arrived >= 0 && frame > arrived + 100) {
                break;
            }
            movement = PlayerSimulation.move(movement, input, blocks, BODY, gait);
        }
        assertEquals(GoTo.Status.ARRIVED, goTo.status(), movement + " " + goTo.path());
        assertEquals(MoveMode.FLYING, movement.mode(), "still flying");
        final double x = (double) movement.x() / Fixed.ONE;
        final double y = (double) movement.y() / Fixed.ONE;
        final double z = (double) movement.z() / Fixed.ONE;
        assertTrue(y > 6 - 0.1 && y < 7, "at the goal's height, at " + y);
        assertTrue(
                Math.abs(x - 2.5) < 0.5 && Math.abs(z - 2.5) < 0.5, "over it, at " + x + " " + z);
        assertEquals(-1, PathRepair.firstBroken(navigation.view(), BIRD, goTo.path().moves(), 1));
    }

    /**
     * Long trips for a bird over generated terrain, from standing places to standing places and
     * leaves in the air, searched over the levels: each finds the goal exactly when plain A* does,
     * never cheaper, and the plain paths do fly.
     */
    @Test
    void testMatchesPlainSearch() {
        int flights = 0;
        int found = 0;
        for (long seed = 1; seed <= 2; ++seed) {
            final Navigation over = TestHierarchy.navigation(TestHierarchy.generated(seed, SIDE));
            final List<ChunkPos> middle = TestHierarchy.middle(SIDE);
            final List<Long> standing = TestHierarchy.places(over, middle);
            final List<Long> air = leaves(over, middle);
            assertFalse(air.isEmpty());
            final Hierarchy hierarchy = over.hierarchy(BIRD);
            final Random random = new Random(seed);
            int trips = 0;
            while (trips < TRIPS) {
                final long start = standing.get(random.nextInt(standing.size()));
                final List<Long> goals = trips % 2 == 0 ? standing : air;
                final long goal = goals.get(random.nextInt(goals.size()));
                if (LevelSearch.distance(start, goal) < LevelSearch.SHORT_TRIP) {
                    continue;
                }
                ++trips;
                final NavPath best = PathSearch.search(over.view(), BIRD, start, goal, 1_000_000);
                final TestLevelSearch.Trip trip =
                        TestLevelSearch.trip(
                                hierarchy, over.view(), BIRD, start, goal, LevelSearch.NEAR);
                final String what = seed + ": " + start + " to " + goal;
                assertEquals(best.reached(), trip.reached(), what);
                if (best.reached()) {
                    ++found;
                    assertTrue(trip.cost() >= best.cost(), trip.cost() + " < " + best.cost());
                    flights += (int) best.moves().stream().filter(m -> m.kind().flies()).count();
                }
            }
        }
        assertTrue(found > 0);
        assertTrue(flights > 0);
    }

    /**
     * A block set in open sky some way in from a chunk's face, which splits the air leaves around
     * it for every class it crowds, up to the largest: the hierarchy built again matches a fresh
     * one, for every distance from each face.
     */
    @Test
    void testSkyEditsMatchFreshBuilds() {
        final int mid = World.CHUNK_SIZE / 2;
        final int last = World.CHUNK_SIZE - 1;
        final int sky = World.CHUNK_SIZE;
        for (int in = 0; in < mid; ++in) {
            final int[][] blocks = {
                {in, sky + mid, mid},
                {last - in, sky + mid, mid},
                {mid, sky + in, mid},
                {mid, sky + last - in, mid},
                {mid, sky + mid, in},
                {mid, sky + mid, last - in}
            };
            for (int[] block : blocks) {
                final Map<ChunkPos, Chunk> fresh = NavFixtures.world("aviary.txt");
                final Navigation over = TestHierarchy.navigation(fresh);
                final Hierarchy hierarchy = over.hierarchy(BIRD);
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
     * Every air leaf a bird fits in, in some chunks.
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
                if (view.flies(BIRD.size(), x, y, z)) {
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
     * @param expected How it should end.
     * @return Where it ended, if it arrived.
     */
    private Optional<Movement> follow(
            MovementProfile profile, Movement start, int x, int y, int z, GoTo.Status expected) {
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
        assertEquals(expected, goTo.status(), profile.name());
        return expected == GoTo.Status.ARRIVED ? Optional.of(movement) : Optional.empty();
    }
}
