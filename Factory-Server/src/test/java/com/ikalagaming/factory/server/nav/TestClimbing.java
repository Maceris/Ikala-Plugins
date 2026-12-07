package com.ikalagaming.factory.server.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.BlockView;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.sim.MoveMode;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerSimulation;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkBlockView;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.SizeClass;
import com.ikalagaming.factory.world.World;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Tests for climbing ladders: clinging places, the climbing moves and the movement code making
 * them, searches up and down a tower only a ladder reaches, and a bot climbing it.
 */
class TestClimbing {

    /** The most frames a bot's climb may take. */
    private static final int FRAMES = 4000;

    /** A person who doesn't climb. */
    private static final MovementProfile WALKER =
            new MovementProfile("t:walker", SizeClass.MEDIUM, 4.3, 5.6, 1.25, 2, 3, 12, 500);

    /** A person who climbs, and won't drop more than 3 m, so it climbs down too. */
    private static final MovementProfile CAREFUL =
            new MovementProfile(
                    "t:careful",
                    SizeClass.MEDIUM,
                    4.3,
                    5.6,
                    1.25,
                    2,
                    3,
                    3,
                    500,
                    MovementProfile.Climbing.CLIMBABLE,
                    2.35);

    /** The ladder to the top's x. */
    private static final int LADDER = 3;

    /** The row the ladders are in. */
    private static final int ROW = 5;

    /** The tower's top, where a body stands on it. */
    private static final int TOP = 6;

    /** Generated worlds' side, in chunks. */
    private static final int SIDE = 6;

    /** Trips per generated world. */
    private static final int TRIPS = 40;

    /** How likely each side of a pillar or the wall is to get a ladder. */
    private static final double LADDER_CHANCE = 0.3;

    /** The tower world. */
    private final Map<ChunkPos, Chunk> world = NavFixtures.world("tower.txt");

    /** The world as navigation sees it. */
    private final NavView view = NavFixtures.view(world);

    /**
     * The moves out of a place.
     *
     * @param profile How the body moves.
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @return The moves.
     */
    private List<Move> movesFrom(MovementProfile profile, int x, int y, int z) {
        final List<Move> moves = new ArrayList<>();
        new MoveGenerator(view, profile).moves(x, y, z, moves::add);
        return moves;
    }

    /**
     * The move of a kind to a place, if there is one.
     *
     * @param moves The moves.
     * @param kind The kind.
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @return The move, or null.
     */
    private static Move find(List<Move> moves, Move.Kind kind, int x, int y, int z) {
        for (Move move : moves) {
            if (move.kind() == kind && move.x() == x && move.y() == y && move.z() == z) {
                return move;
            }
        }
        return null;
    }

    /** Up a ladder a body clings, with its feet at each cell's bottom; at its foot it stands. */
    @Test
    void testClingingPlaces() {
        final SizeClass size = SizeClass.MEDIUM;
        assertTrue(view.fits(size, LADDER, 1, ROW));
        for (int y = 2; y < TOP; ++y) {
            assertFalse(view.fits(size, LADDER, y, ROW));
            assertTrue(view.clings(size, LADDER, y, ROW), String.valueOf(y));
            assertEquals(y * BlockShape.CELL, view.heldFeet(LADDER, y, ROW));
        }
        // Only climbers are held there
        assertFalse(view.holds(size, false, LADDER, 3, ROW));
        assertTrue(view.holds(size, true, LADDER, 3, ROW));
        // Not above the ladder, and not beside it
        assertFalse(view.clings(size, LADDER, TOP, ROW));
        assertFalse(view.clings(size, 2, 3, ROW));
        assertTrue(view.fits(size, LADDER, TOP, 4));
    }

    /** Up, down, across, over the top and on from it; nothing of the sort for a non-climber. */
    @Test
    void testClimbMoves() {
        final MovementProfile player = MovementProfile.PLAYER;
        assertTrue(
                find(movesFrom(player, LADDER, 1, ROW), Move.Kind.CLIMB_UP, LADDER, 2, ROW)
                        != null);
        final List<Move> middle = movesFrom(player, LADDER, 3, ROW);
        assertTrue(find(middle, Move.Kind.CLIMB_UP, LADDER, 4, ROW) != null);
        assertTrue(find(middle, Move.Kind.CLIMB_DOWN, LADDER, 2, ROW) != null);
        assertTrue(find(middle, Move.Kind.CLIMB_ON, LADDER + 1, 3, ROW) != null);
        // A clinging body doesn't jump
        assertTrue(middle.stream().noneMatch(move -> move.kind() == Move.Kind.JUMP_UP));
        // From the top rung over onto the tower, and back on from there
        final Move over =
                find(movesFrom(player, LADDER, 5, ROW), Move.Kind.CLIMB_UP, LADDER, TOP, 4);
        assertTrue(over != null);
        assertEquals(TOP * BlockShape.CELL, over.feet());
        final Move on = find(movesFrom(player, LADDER, TOP, 4), Move.Kind.CLIMB_ON, LADDER, 5, ROW);
        assertTrue(on != null);
        assertEquals(5 * BlockShape.CELL, on.feet());
        // Off the bottom
        assertTrue(
                find(movesFrom(player, LADDER, 2, ROW), Move.Kind.CLIMB_DOWN, LADDER, 1, ROW)
                        != null);
        // A non-climber walks past the ladder's foot, and that's all
        assertTrue(movesFrom(WALKER, LADDER, 1, ROW).stream().noneMatch(m -> m.kind().climbs()));
        assertTrue(movesFrom(WALKER, LADDER, TOP, 4).stream().noneMatch(m -> m.kind().climbs()));
        assertTrue(movesFrom(WALKER, LADDER, 3, ROW).isEmpty());
        // Climbing needs a climber's reach
        assertEquals(1, Reach.of(over, LADDER, ROW, 5 * BlockShape.CELL).climb());
        assertFalse(Reach.of(WALKER).covers(Reach.of(over, LADDER, ROW, 5 * BlockShape.CELL)));
    }

    /**
     * Every move a climber makes around the tower, replayed through the real movement code by the
     * path follower from its start place, standing or clinging, ends at its end place.
     */
    @Test
    void testEveryClimbWorks() {
        final BlockView blocks = new ChunkBlockView(world::get, NavFixtures.BLOCKS.shapes());
        final Map<Move.Kind, Integer> counts = new EnumMap<>(Move.Kind.class);
        final List<String> failed = new ArrayList<>();
        final SizeClass size = MovementProfile.PLAYER.size();
        for (int y = 1; y <= TOP; ++y) {
            for (int z = 2; z <= ROW + 2; ++z) {
                for (int x = 1; x <= 6; ++x) {
                    if (!view.holds(size, true, x, y, z)) {
                        continue;
                    }
                    final Move start =
                            new Move(Move.Kind.START, x, y, z, view.heldFeet(x, y, z), 0);
                    for (Move move : movesFrom(MovementProfile.PLAYER, x, y, z)) {
                        if (!move.kind().climbs() && !view.clings(size, x, y, z)) {
                            continue;
                        }
                        counts.merge(move.kind(), 1, Integer::sum);
                        final String result = TestMoves.replay(blocks, start, move);
                        if (result != null) {
                            failed.add(start + " -> " + move + ": " + result);
                        }
                    }
                }
            }
        }
        for (Move.Kind kind :
                List.of(Move.Kind.CLIMB_UP, Move.Kind.CLIMB_DOWN, Move.Kind.CLIMB_ON)) {
            assertTrue(counts.getOrDefault(kind, 0) > 0, kind.toString());
        }
        assertTrue(
                failed.isEmpty(),
                failed.size() + " of " + counts + " failed:\n" + String.join("\n", failed));
    }

    /**
     * A navigation over the tower world, its builds and searches run on this thread.
     *
     * @return The navigation.
     */
    private Navigation navigation() {
        final Navigation navigation =
                new Navigation(NavFixtures.BLOCKS, Runnable::run, Runnable::run);
        world.forEach((pos, chunk) -> navigation.chunkLoaded(pos, chunk.copy()));
        return navigation;
    }

    /**
     * A body standing or clinging in the middle of a place.
     *
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @return Its movement.
     */
    private Movement at(int x, int y, int z) {
        return new Movement(
                MoveMode.WALKING,
                Fixed.ONE * x + Fixed.ONE / 2,
                (long) view.heldFeet(x, y, z) * Fixed.ONE / BlockShape.CELL,
                Fixed.ONE * z + Fixed.ONE / 2,
                0,
                0,
                0,
                0,
                0,
                true);
    }

    /**
     * A search over the hierarchy from a place to another.
     *
     * @param navigation The navigation.
     * @param profile How the body moves.
     * @param from Where it starts, as x, y and z.
     * @param to Where it goes.
     * @return The path.
     */
    private NavPath search(Navigation navigation, MovementProfile profile, int[] from, int[] to) {
        final Movement start = at(from[0], from[1], from[2]);
        return navigation.search(
                profile,
                start.x(),
                start.y(),
                start.z(),
                to[0],
                to[1],
                to[2],
                PathSearch.DEFAULT_LIMIT);
    }

    /**
     * Up the tower only a climber goes; down it, one that won't drop that far climbs down, and a
     * path from halfway up the ladder goes on from there.
     */
    @Test
    void testPaths() {
        final Navigation navigation = navigation();
        final int[] ground = {1, 1, 8};
        final int[] top = {4, TOP, 3};
        final NavPath up = search(navigation, MovementProfile.PLAYER, ground, top);
        assertTrue(up.reached());
        assertTrue(up.moves().stream().anyMatch(m -> m.kind() == Move.Kind.CLIMB_UP));
        assertFalse(search(navigation, WALKER, ground, top).reached());
        assertEquals(
                Hierarchy.Answer.NO, navigation.reachable(WALKER, packed(ground), packed(top)));
        assertEquals(
                Hierarchy.Answer.YES,
                navigation.reachable(MovementProfile.PLAYER, packed(ground), packed(top)));
        final NavPath down = search(navigation, CAREFUL, top, ground);
        assertTrue(down.reached());
        assertTrue(down.moves().stream().anyMatch(m -> m.kind() == Move.Kind.CLIMB_DOWN));
        // On at the top, rather than off the tower's 5 m side
        assertTrue(down.moves().stream().anyMatch(m -> m.kind() == Move.Kind.CLIMB_ON));
        final NavPath fromLadder =
                search(navigation, MovementProfile.PLAYER, new int[] {LADDER, 3, ROW}, top);
        assertTrue(fromLadder.reached());
    }

    /**
     * Generated terrain with ladders up the sides of some pillars and both sides of the wall, each
     * as high as what it hangs on.
     *
     * @param seed The seed.
     * @return The world.
     */
    private static Map<ChunkPos, Chunk> laddered(long seed) {
        final Map<ChunkPos, Chunk> world = TestHierarchy.generated(seed, SIDE);
        final Random random = new Random(seed);
        final int size = SIDE * World.CHUNK_SIZE;
        final int floor = TestHierarchy.FLOOR;
        // Which way a ladder faces to hang on a block in each direction, as x, z and facing
        final Object[][] sides = {
            {0, 1, "north"}, {0, -1, "south"}, {1, 0, "west"}, {-1, 0, "east"}
        };
        for (int z = 1; z < size - 1; ++z) {
            for (int x = 1; x < size - 1; ++x) {
                if (!isStone(world, x, floor + 1, z)) {
                    continue;
                }
                int height = 1;
                while (isStone(world, x, floor + height + 1, z)) {
                    ++height;
                }
                for (Object[] side : sides) {
                    final int lx = x + (int) side[0];
                    final int lz = z + (int) side[1];
                    if (random.nextDouble() >= LADDER_CHANCE
                            || !isStone(world, lx, floor, lz)
                            || !World.AIR.equals(world(world, lx, floor + 1, lz))) {
                        continue;
                    }
                    for (int y = 1; y <= height; ++y) {
                        NavFixtures.set(
                                world, lx, floor + y, lz, NavFixtures.ladder((String) side[2]));
                    }
                }
            }
        }
        return world;
    }

    /**
     * The block at a place in a world.
     *
     * @param world The chunks.
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @return The block.
     */
    private static Block world(Map<ChunkPos, Chunk> world, int x, int y, int z) {
        return world.get(ChunkPos.containing(x, y, z))
                .getBlock(
                        Math.floorMod(x, World.CHUNK_SIZE),
                        Math.floorMod(y, World.CHUNK_SIZE),
                        Math.floorMod(z, World.CHUNK_SIZE));
    }

    /**
     * Whether a place holds stone.
     *
     * @param world The chunks.
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @return True if it does.
     */
    private static boolean isStone(Map<ChunkPos, Chunk> world, int x, int y, int z) {
        return NavFixtures.STONE.equals(world(world, x, y, z));
    }

    /**
     * Long trips over terrain with ladders, searched over the levels: each finds the goal exactly
     * when plain A* does, never cheaper, and the plain paths do climb.
     */
    @Test
    void testMatchesPlainSearch() {
        final MovementProfile player = MovementProfile.PLAYER;
        int climbs = 0;
        int found = 0;
        for (long seed = 1; seed <= 2; ++seed) {
            final Navigation navigation = TestHierarchy.navigation(laddered(seed));
            final List<Long> places = TestHierarchy.places(navigation, TestHierarchy.middle(SIDE));
            final Hierarchy hierarchy = navigation.hierarchy(player);
            final Random random = new Random(seed);
            int trips = 0;
            while (trips < TRIPS) {
                final long start = places.get(random.nextInt(places.size()));
                final long goal = places.get(random.nextInt(places.size()));
                if (LevelSearch.distance(start, goal) < LevelSearch.SHORT_TRIP) {
                    continue;
                }
                ++trips;
                final NavPath best =
                        PathSearch.search(navigation.view(), player, start, goal, 1_000_000);
                final TestLevelSearch.Trip trip =
                        TestLevelSearch.trip(
                                hierarchy, navigation.view(), start, goal, LevelSearch.NEAR);
                final String what = seed + ": " + start + " to " + goal;
                assertEquals(best.reached(), trip.reached(), what);
                final Hierarchy.Answer answer =
                        hierarchy.reachable(Reach.of(player), start, goal, Hierarchy.DEFAULT_LIMIT);
                if (answer != Hierarchy.Answer.UNKNOWN) {
                    assertEquals(best.reached(), answer == Hierarchy.Answer.YES, what);
                }
                if (best.reached()) {
                    ++found;
                    assertTrue(trip.cost() >= best.cost(), trip.cost() + " < " + best.cost());
                    climbs += (int) best.moves().stream().filter(m -> m.kind().climbs()).count();
                }
            }
        }
        assertTrue(found > 0);
        assertTrue(climbs > 0);
    }

    /**
     * A place packed.
     *
     * @param place The x, y and z.
     * @return The packed place.
     */
    private static long packed(int[] place) {
        return NavView.pack(place[0], place[1], place[2]);
    }

    /**
     * Run a bot to a place.
     *
     * @param profile How it moves.
     * @param start Where it starts.
     * @param goal Where it goes.
     * @param end Gets where the body ends.
     * @return The bot.
     */
    private GoTo run(MovementProfile profile, Movement start, int[] goal, Movement[] end) {
        final Navigation navigation = navigation();
        final BlockView blocks = new ChunkBlockView(world::get, NavFixtures.BLOCKS.shapes());
        final GoTo goTo = new GoTo(navigation, profile, goal[0], goal[1], goal[2]);
        Movement movement = start;
        for (int frame = 0; frame < FRAMES; ++frame) {
            final var input = goTo.input(frame, movement, name -> null);
            if (goTo.status() == GoTo.Status.ARRIVED || goTo.status() == GoTo.Status.GAVE_UP) {
                break;
            }
            movement = PlayerSimulation.step(movement, input, blocks, GameMode.SURVIVAL);
        }
        end[0] = movement;
        return goTo;
    }

    /** A bot climbs the ladder onto the tower, and climbs back down. */
    @Test
    void testBotClimbs() {
        final Movement[] end = new Movement[1];
        final GoTo up = run(MovementProfile.PLAYER, at(1, 1, 8), new int[] {4, TOP, 3}, end);
        assertEquals(GoTo.Status.ARRIVED, up.status());
        assertEquals(TOP, Math.floorDiv(end[0].y(), Fixed.ONE));
        assertEquals(4, Math.floorDiv(end[0].x(), Fixed.ONE));
        final GoTo down = run(CAREFUL, end[0], new int[] {1, 1, 8}, end);
        assertEquals(GoTo.Status.ARRIVED, down.status());
        assertEquals(1, Math.floorDiv(end[0].y(), Fixed.ONE));
        assertTrue(down.path().moves().stream().anyMatch(m -> m.kind() == Move.Kind.CLIMB_DOWN));
    }
}
