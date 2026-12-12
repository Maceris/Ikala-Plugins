package com.ikalagaming.factory.server.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.sim.Aim;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.BlockView;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.sim.MoveMode;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.sim.PlayerSimulation;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkBlockView;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.Medium;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.SizeClass;
import com.ikalagaming.factory.world.World;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Tests for doors and harmful places: their cells and marks, the moves a search makes into them for
 * each kind of profile, searches around them, groups that don't change when a door opens, and the
 * hierarchy agreeing with plain search on terrain with doors and harmful ground.
 */
class TestDoorsAndHarm {

    /** The most frames a bot's walk may take. */
    private static final int FRAMES = 3000;

    /** Generated worlds' side, in chunks. */
    private static final int SIDE = 6;

    /** Trips per generated world. */
    private static final int TRIPS = 30;

    /** How much dearer than the cheapest path the paths may be on average. */
    private static final double MEAN_RATIO = 1.025;

    /** How likely a floor block of a generated world is to be magma. */
    private static final double MAGMA_CHANCE = 0.08;

    /** Doesn't open doors, avoids harm at the default cost. */
    private static final MovementProfile WALKER = profile("t:walker", false, Harm.AVOID, 5000);

    /** Opens doors, walks through harm. */
    private static final MovementProfile OPENER = profile("t:opener", true, Harm.IGNORE, 0);

    /** Never goes into harm. */
    private static final MovementProfile REFUSER = profile("t:refuser", false, Harm.REFUSE, 0);

    /** Avoids harm, but only a little. */
    private static final MovementProfile BOLD = profile("t:bold", false, Harm.AVOID, 100);

    /** Avoids harm a great deal. */
    private static final MovementProfile TIMID = profile("t:timid", false, Harm.AVOID, 50_000);

    /** The door's place. */
    private static final long DOOR = NavView.pack(5, 1, 5);

    /** In front of the door. */
    private static final long FRONT = NavView.pack(5, 1, 4);

    /** Behind the door. */
    private static final long BEHIND = NavView.pack(5, 1, 6);

    /** Short for the profile's choices about harm. */
    private enum Harm {
        /** Ignore. */
        IGNORE,
        /** Avoid. */
        AVOID,
        /** Refuse. */
        REFUSE
    }

    /**
     * A medium walker's profile.
     *
     * @param name The name.
     * @param doors Whether it opens doors.
     * @param harm What it does about harm.
     * @param cost What going into harm costs it.
     * @return The profile.
     */
    private static MovementProfile profile(String name, boolean doors, Harm harm, double cost) {
        return new MovementProfile(
                name,
                SizeClass.MEDIUM,
                4.3,
                5.6,
                1.25,
                2,
                3,
                12,
                500,
                MovementProfile.Climbing.NONE,
                0,
                doors,
                MovementProfile.Harmful.valueOf(harm.name()),
                cost);
    }

    /**
     * The doors world, with its door open or not.
     *
     * @param open Whether the door is open.
     * @return The chunks.
     */
    private static Map<ChunkPos, Chunk> doors(boolean open) {
        final Map<ChunkPos, Chunk> world = NavFixtures.world("doors.txt");
        if (open) {
            NavFixtures.set(world, 5, 1, 5, NavFixtures.door("east", true));
            NavFixtures.set(world, 5, 2, 5, NavFixtures.door("east", true));
        }
        return world;
    }

    /**
     * The move a generator makes from a place to another, if any.
     *
     * @param generator The generator.
     * @param from The packed place it starts at.
     * @param to The packed place it ends at.
     * @return The move, or null.
     */
    private static Move move(MoveGenerator generator, long from, long to) {
        final List<Move> out = new ArrayList<>();
        generator.moves(
                NavView.unpackX(from), NavView.unpackY(from), NavView.unpackZ(from), out::add);
        return out.stream().filter(move -> move.place() == to).findFirst().orElse(null);
    }

    /**
     * Whether a path goes through a column.
     *
     * @param path The path.
     * @param x The column's x.
     * @return True if a move ends there.
     */
    private static boolean passes(NavPath path, int x) {
        return path.moves().stream().anyMatch(move -> move.x() == x);
    }

    /** A door's panels are left out in every state, and its marks say what it is. */
    @Test
    void testCells() {
        final NavCell closed = NavFixtures.BLOCKS.cell(NavFixtures.door("north", false));
        final NavCell open = NavFixtures.BLOCKS.cell(NavFixtures.door("east", true));
        assertEquals(0, closed.shape().boxCount());
        assertEquals(0, open.shape().boxCount());
        assertTrue(closed.door());
        assertTrue(closed.closedDoor());
        assertTrue(open.door());
        assertFalse(open.closedDoor());
        assertTrue(NavFixtures.BLOCKS.cell(NavFixtures.FIRE).harmful());
        assertTrue(NavFixtures.BLOCKS.cell(NavFixtures.MAGMA).harmful());
        assertFalse(NavFixtures.BLOCKS.cell(NavFixtures.STONE).harmful());

        // A panel deeper than a board stays, and only doors lose theirs
        final BlockShape thick = BlockShape.of(0, 0, 0, 16, 16, NavCell.BOARD_DEPTH + 1);
        assertEquals(1, NavCell.of(thick, Medium.AIR, 0, NavCell.DOOR).shape().boxCount());
        assertEquals(1, NavCell.of(NavFixtures.DOOR_SHAPE, Medium.AIR, 0, 0).shape().boxCount());
        // Only a door is open
        assertEquals(0, NavCell.of(BlockShape.EMPTY, Medium.AIR, 0, NavCell.OPEN).marks());
    }

    /** A place's marks come from the cells its body is in, and the one its feet are on. */
    @Test
    void testMarks() {
        final NavView shut = NavFixtures.view(doors(false));
        final SizeClass medium = SizeClass.MEDIUM;
        assertEquals(NavView.MARK_DOOR | NavView.MARK_CLOSED, shut.marks(medium, 5, 1, 5));
        assertEquals(0, shut.marks(medium, 5, 1, 4));
        // On top of a door is not in it
        assertEquals(0, shut.marks(medium, 5, 3, 5));
        assertEquals(NavView.MARK_DOOR, NavFixtures.view(doors(true)).marks(medium, 5, 1, 5));

        final NavView harm = NavFixtures.view(NavFixtures.world("harm.txt"));
        assertEquals(NavView.MARK_HARMFUL, harm.marks(medium, 3, 1, 5));
        assertEquals(0, harm.marks(medium, 3, 1, 4));
        assertEquals(0, harm.marks(medium, 11, 1, 5));
        assertEquals(NavView.MARK_HARMFUL, harm.marks(medium, 8, 1, 8));
        // Not a place
        assertEquals(0, harm.marks(medium, 3, 0, 5));
    }

    /** A closed door is a wall to a profile that doesn't open doors, and costs one that does. */
    @Test
    void testDoorMoves() {
        final NavView shut = NavFixtures.view(doors(false));
        final Move walk = move(new MoveGenerator(shut, WALKER), FRONT, DOOR);
        assertNotNull(walk);
        assertNull(move(MoveGenerator.forSearch(shut, WALKER), FRONT, DOOR));
        final Move opened = move(MoveGenerator.forSearch(shut, OPENER), FRONT, DOOR);
        assertNotNull(opened);
        assertEquals(walk.cost() + MoveGenerator.DOOR_COST, opened.cost());
        // Out of a closed door is always fine
        assertNotNull(move(MoveGenerator.forSearch(shut, WALKER), DOOR, BEHIND));

        final NavView open = NavFixtures.view(doors(true));
        final Move through = move(MoveGenerator.forSearch(open, WALKER), FRONT, DOOR);
        assertNotNull(through);
        assertEquals(walk.cost(), through.cost());
        assertEquals(walk.cost(), move(MoveGenerator.forSearch(open, OPENER), FRONT, DOOR).cost());
    }

    /** Going into harm costs what the profile says, or isn't made; going on inside it or out is. */
    @Test
    void testHarmMoves() {
        final NavView view = NavFixtures.view(NavFixtures.world("harm.txt"));
        final long before = NavView.pack(3, 1, 4);
        final long on = NavView.pack(3, 1, 5);
        final long along = NavView.pack(4, 1, 5);
        final long after = NavView.pack(3, 1, 6);
        final int walk = move(new MoveGenerator(view, WALKER), before, on).cost();
        assertEquals(walk + 5000, move(MoveGenerator.forSearch(view, WALKER), before, on).cost());
        assertEquals(walk, move(MoveGenerator.forSearch(view, OPENER), before, on).cost());
        assertNull(move(MoveGenerator.forSearch(view, REFUSER), before, on));
        final MoveGenerator refuser = MoveGenerator.forSearch(view, REFUSER);
        assertEquals(walk, move(refuser, on, along).cost());
        assertEquals(walk, move(refuser, on, after).cost());
    }

    /** Plain searches go through a door only when they may, and around harm as their cost says. */
    @Test
    void testSearches() {
        final int limit = PathSearch.DEFAULT_LIMIT;
        final long start = NavView.pack(2, 1, 2);
        final long goal = NavView.pack(8, 1, 8);
        final NavView shut = NavFixtures.view(doors(false));
        assertFalse(PathSearch.search(shut, WALKER, start, goal, limit).reached());
        final NavPath opened = PathSearch.search(shut, OPENER, start, goal, limit);
        assertTrue(opened.reached());
        assertTrue(opened.moves().stream().anyMatch(move -> move.place() == DOOR));
        assertTrue(
                PathSearch.search(NavFixtures.view(doors(true)), WALKER, start, goal, limit)
                        .reached());

        final NavView harm = NavFixtures.view(NavFixtures.world("harm.txt"));
        final long south = NavView.pack(2, 1, 8);
        final int gapX = 11;
        assertFalse(passes(PathSearch.search(harm, OPENER, start, south, limit), gapX));
        assertFalse(passes(PathSearch.search(harm, BOLD, start, south, limit), gapX));
        assertTrue(passes(PathSearch.search(harm, TIMID, start, south, limit), gapX));
        final NavPath refused = PathSearch.search(harm, REFUSER, start, south, limit);
        assertTrue(refused.reached());
        assertTrue(passes(refused, gapX));

        // Smoothing doesn't cut a corner across harm the search went around
        final int feet = BlockShape.CELL;
        final Move from = new Move(Move.Kind.WALK, 9, 1, 4, feet, 0);
        final Move to = new Move(Move.Kind.WALK, 11, 1, 6, feet, 0);
        assertFalse(PathSmoother.straight(harm, SizeClass.MEDIUM, from, to));
        final Move clear = new Move(Move.Kind.WALK, 11, 1, 3, feet, 0);
        assertTrue(PathSmoother.straight(harm, SizeClass.MEDIUM, from, clear));
    }

    /**
     * The hierarchy answers for doors as they are now, and opening a door doesn't change the
     * groups.
     */
    @Test
    void testHierarchy() {
        final Map<ChunkPos, Chunk> world = doors(false);
        final Navigation navigation = TestHierarchy.navigation(world);
        final long start = NavView.pack(2, 1, 2);
        final long goal = NavView.pack(8, 1, 8);
        assertEquals(Hierarchy.Answer.NO, navigation.reachable(WALKER, start, goal));
        assertEquals(Hierarchy.Answer.YES, navigation.reachable(OPENER, start, goal));
        // From inside the door, either way out
        assertEquals(Hierarchy.Answer.YES, navigation.reachable(WALKER, DOOR, goal));
        assertEquals(Hierarchy.Answer.YES, navigation.reachable(WALKER, DOOR, start));

        final ChunkPos origin = new ChunkPos(0, 0, 0);
        final Hierarchy hierarchy = navigation.hierarchy(WALKER);
        final ChunkGroups before = hierarchy.groups(origin).orElseThrow();
        final int door = ChunkGroups.index(5, 1, 5);
        assertNotEquals(before.level1(door), before.level1(ChunkGroups.index(5, 1, 4)));
        assertNotEquals(before.level1(door), before.level1(ChunkGroups.index(5, 1, 6)));

        NavFixtures.set(world, 5, 1, 5, NavFixtures.door("east", true));
        NavFixtures.set(world, 5, 2, 5, NavFixtures.door("east", true));
        navigation.blocksChanged(
                Map.of(origin, world.get(origin).copy()),
                List.of(new int[] {5, 1, 5}, new int[] {5, 2, 5}));
        assertEquals(Hierarchy.Answer.YES, navigation.reachable(WALKER, start, goal));
        assertTrue(hierarchy.groups(origin).orElseThrow().sameAs(before));
    }

    /**
     * A bot that opens doors walks up to the closed door, presses the place button at it once, as a
     * player would, and goes through; one that doesn't open doors never gets there.
     */
    @Test
    void testBotOpensDoor() {
        final Map<ChunkPos, Chunk> world = doors(false);
        final Navigation navigation = TestHierarchy.navigation(world);
        final BlockView blocks = new ChunkBlockView(world::get, NavFixtures.BLOCKS.shapes());
        final GoTo goTo = new GoTo(navigation, MovementProfile.PLAYER, 5, 1, 8);
        final int[] presses = {0};
        run(goTo, world, navigation, blocks, presses);
        assertEquals(GoTo.Status.ARRIVED, goTo.status());
        assertEquals(1, presses[0]);
        assertTrue(
                NavFixtures.BLOCKS.cell(world.get(new ChunkPos(0, 0, 0)).getBlock(5, 1, 5)).door());
        assertFalse(
                NavFixtures.BLOCKS
                        .cell(world.get(new ChunkPos(0, 0, 0)).getBlock(5, 1, 5))
                        .closedDoor());

        final Map<ChunkPos, Chunk> shut = doors(false);
        final Navigation again = TestHierarchy.navigation(shut);
        final GoTo walker = new GoTo(again, WALKER, 5, 1, 8);
        presses[0] = 0;
        run(
                walker,
                shut,
                again,
                new ChunkBlockView(shut::get, NavFixtures.BLOCKS.shapes()),
                presses);
        assertNotEquals(GoTo.Status.ARRIVED, walker.status());
        assertEquals(0, presses[0]);
    }

    /**
     * Run a bot from in front of the door until it arrives or gives up. Pressing the place button
     * at a door opens it, as the server does: both halves turn against the side, and navigation is
     * told.
     *
     * @param goTo The bot's behavior.
     * @param world The world, changed when the door opens.
     * @param navigation The navigation over it.
     * @param blocks The world as movement sees it.
     * @param presses Counts the presses.
     */
    private static void run(
            GoTo goTo,
            Map<ChunkPos, Chunk> world,
            Navigation navigation,
            BlockView blocks,
            int[] presses) {
        Movement movement =
                new Movement(
                        MoveMode.WALKING,
                        Fixed.ONE * 5 + Fixed.ONE / 2,
                        Fixed.ONE,
                        Fixed.ONE * 2 + Fixed.ONE / 2,
                        0,
                        0,
                        0,
                        0,
                        0,
                        true);
        final ChunkPos origin = new ChunkPos(0, 0, 0);
        for (int frame = 0; frame < FRAMES; ++frame) {
            final PlayerInput input = goTo.input(frame, movement, name -> null);
            if (goTo.status() == GoTo.Status.ARRIVED || goTo.status() == GoTo.Status.GAVE_UP) {
                return;
            }
            movement = PlayerSimulation.step(movement, input, blocks, GameMode.SURVIVAL);
            if (!input.held(PlayerInput.PLACE)) {
                continue;
            }
            ++presses[0];
            final Aim.Hit hit = Aim.from(blocks, movement, GameMode.SURVIVAL);
            if (hit == null
                    || !NavFixtures.BLOCKS
                            .cell(world.get(origin).getBlock(hit.x(), hit.y(), hit.z()))
                            .door()) {
                continue;
            }
            NavFixtures.set(world, hit.x(), 1, hit.z(), NavFixtures.door("east", true));
            NavFixtures.set(world, hit.x(), 2, hit.z(), NavFixtures.door("east", true));
            navigation.blocksChanged(
                    Map.of(origin, world.get(origin).copy()),
                    List.of(new int[] {hit.x(), 1, hit.z()}, new int[] {hit.x(), 2, hit.z()}));
        }
    }

    /**
     * Harmful ground is in groups of its own even when every profile goes into it, so a search over
     * groups sees what going in costs, and a stretch of it is one group, not one per place.
     */
    @Test
    void testHarmGroups() {
        final Navigation navigation = TestHierarchy.navigation(NavFixtures.world("harm.txt"));
        final ChunkGroups groups =
                navigation.hierarchy(WALKER).groups(new ChunkPos(0, 0, 0)).orElseThrow();
        final int magma = groups.level1(ChunkGroups.index(2, 1, 5));
        assertEquals(magma, groups.level1(ChunkGroups.index(3, 1, 5)));
        assertNotEquals(magma, groups.level1(ChunkGroups.index(3, 1, 4)));
        assertNotEquals(magma, groups.level1(ChunkGroups.index(3, 1, 6)));
        assertNotEquals(
                groups.parent(magma), groups.parent(groups.level1(ChunkGroups.index(3, 1, 4))));
    }

    /**
     * Long trips over seeded terrain with magma in the floor and a door in the wall's gap, for
     * profiles that open the door or not and go into harm or not: the hierarchy finds the goal
     * exactly when plain A* does, and never cheaper.
     */
    @Test
    void testMatchesPlainSearch() {
        int found = 0;
        int missed = 0;
        double ratios = 0;
        for (long seed = 1; seed <= 2; ++seed) {
            final Map<ChunkPos, Chunk> world = TestHierarchy.generated(seed, SIDE);
            final int size = SIDE * World.CHUNK_SIZE;
            final Random random = new Random(seed);
            for (int z = 0; z < size; ++z) {
                for (int x = 0; x < size; ++x) {
                    final int y = TestHierarchy.FLOOR;
                    final boolean floor =
                            NavFixtures.STONE.equals(
                                    world.get(ChunkPos.containing(x, y, z))
                                            .getBlock(
                                                    Math.floorMod(x, World.CHUNK_SIZE),
                                                    Math.floorMod(y, World.CHUNK_SIZE),
                                                    Math.floorMod(z, World.CHUNK_SIZE)));
                    if (floor && random.nextDouble() < MAGMA_CHANCE) {
                        NavFixtures.set(world, x, y, z, NavFixtures.MAGMA);
                    }
                }
            }
            // A door in the wall's gap, closed
            final int wall = size / 2 + 3;
            NavFixtures.set(
                    world,
                    wall,
                    TestHierarchy.FLOOR + 1,
                    size / 2,
                    NavFixtures.door("east", false));
            NavFixtures.set(
                    world,
                    wall,
                    TestHierarchy.FLOOR + 2,
                    size / 2,
                    NavFixtures.door("east", false));
            NavFixtures.set(world, wall, TestHierarchy.FLOOR + 3, size / 2, NavFixtures.STONE);
            final Navigation navigation = TestHierarchy.navigation(world);
            final List<Long> places = TestHierarchy.places(navigation, TestHierarchy.middle(SIDE));
            for (MovementProfile profile : List.of(WALKER, OPENER, REFUSER)) {
                final Hierarchy hierarchy = navigation.hierarchy(profile);
                int trips = 0;
                while (trips < TRIPS) {
                    final long start = places.get(random.nextInt(places.size()));
                    final long goal = places.get(random.nextInt(places.size()));
                    if (LevelSearch.distance(start, goal) < LevelSearch.SHORT_TRIP) {
                        continue;
                    }
                    ++trips;
                    final NavPath best =
                            PathSearch.search(navigation.view(), profile, start, goal, 1_000_000);
                    final TestLevelSearch.Trip trip =
                            TestLevelSearch.trip(
                                    hierarchy,
                                    navigation.view(),
                                    profile,
                                    start,
                                    goal,
                                    LevelSearch.NEAR);
                    final String what = profile.name() + " " + seed + ": " + start + " to " + goal;
                    assertEquals(best.reached(), trip.reached(), what);
                    final Hierarchy.Answer answer = navigation.reachable(profile, start, goal);
                    if (answer != Hierarchy.Answer.UNKNOWN) {
                        assertEquals(best.reached(), answer == Hierarchy.Answer.YES, what);
                    }
                    if (best.reached()) {
                        ++found;
                        assertTrue(trip.cost() >= best.cost(), what);
                        ratios += (double) trip.cost() / best.cost();
                    } else {
                        ++missed;
                    }
                }
            }
        }
        assertTrue(found > 0);
        assertTrue(missed > 0);
        assertTrue(ratios / found <= MEAN_RATIO, "mean ratio " + ratios / found);
    }
}
