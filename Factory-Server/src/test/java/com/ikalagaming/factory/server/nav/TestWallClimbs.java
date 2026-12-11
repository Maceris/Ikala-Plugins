package com.ikalagaming.factory.server.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.BlockView;
import com.ikalagaming.factory.sim.Body;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.Gait;
import com.ikalagaming.factory.sim.MoveMode;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerSimulation;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkBlockView;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.Meters;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.SizeClass;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Tests for wall climbs: something that climbs any surface plans a climb straight up a wall too
 * high to jump, onto the floor on top, and follows it; a slick wall gives none, and nothing else
 * climbs walls.
 */
class TestWallClimbs {

    /** The most frames a walk may take. */
    private static final int FRAMES = 3000;

    /** A spider: small, climbs any surface. */
    private static final MovementProfile SPIDER =
            new MovementProfile(
                    "t:spider",
                    SizeClass.SMALL,
                    3,
                    5,
                    1.1,
                    2,
                    4,
                    8,
                    500,
                    MovementProfile.Climbing.ANY,
                    2,
                    false,
                    MovementProfile.Harmful.AVOID,
                    5000);

    /** The same, climbing only ladders. */
    private static final MovementProfile CRAWLER =
            new MovementProfile("t:crawler", SizeClass.SMALL, 3, 5, 1.1, 2, 4, 8, 500);

    /** Its body. */
    private static final Body SPIDER_BODY = Meters.body(0.5, 0.5, 0.35);

    /** The cliff's top, where the floor on it is. */
    private static final int TOP = 5;

    /** The top block of the tall cliff. */
    private static final int TALL = 12;

    /** The cliff world. */
    private final Map<ChunkPos, Chunk> world = NavFixtures.world("cliff.txt");

    /** Navigation over it, its builds and searches run at once on this thread. */
    private final Navigation navigation =
            new Navigation(NavFixtures.BLOCKS, Runnable::run, Runnable::run);

    /** The blocks, for movement. */
    private final BlockView blocks = new ChunkBlockView(world::get, NavFixtures.BLOCKS.shapes());

    /** Load the world. */
    TestWallClimbs() {
        world.forEach((pos, chunk) -> navigation.chunkLoaded(pos, chunk.copy()));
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
        return moves(navigation, profile, x, y, z, kind);
    }

    /**
     * The moves of a kind out of a place.
     *
     * @param over The navigation.
     * @param profile Who moves.
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @param kind The kind.
     * @return The moves.
     */
    private static List<Move> moves(
            Navigation over, MovementProfile profile, int x, int y, int z, Move.Kind kind) {
        final List<Move> found = new ArrayList<>();
        new MoveGenerator(over.view(), profile)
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
     * At the foot of the stone face a spider climbs straight up onto the top, at its climbing speed
     * and a block's walk; at the glass face, or for something that only climbs ladders, there is no
     * climb.
     */
    @Test
    void testMoves() {
        final List<Move> up = moves(SPIDER, 2, 1, 5, Move.Kind.WALL_UP);
        assertEquals(1, up.size(), up.toString());
        final Move climb = up.getFirst();
        assertEquals(List.of(2, TOP, 4), List.of(climb.x(), climb.y(), climb.z()));
        assertEquals(TOP * BlockShape.CELL, climb.feet());
        assertEquals(Math.round(SPIDER.climbMillis(4) + SPIDER.walkMillis(1)), climb.cost(), 1);
        assertTrue(moves(SPIDER, 7, 1, 5, Move.Kind.WALL_UP).isEmpty(), "glass is too slick");
        assertTrue(moves(CRAWLER, 2, 1, 5, Move.Kind.WALL_UP).isEmpty(), "only ladder climbers");
        assertTrue(moves(SPIDER, 2, 1, 7, Move.Kind.WALL_UP).isEmpty(), "away from the wall, none");
        assertEquals(
                new Reach(0, 0, 0, 0, MovementProfile.Climbing.ANY.ordinal()),
                Reach.of(climb, 2, 5, BlockShape.CELL));
    }

    /**
     * Glazing a block high up a tall wall, far above the foot it is climbed from, takes away the
     * climb: the hierarchy built again matches a fresh one.
     */
    @Test
    void testEditHighUpWall() {
        raise();
        final Navigation tall = TestHierarchy.navigation(world);
        final List<ChunkPos> origin = List.of(new ChunkPos(0, 0, 0));
        final Hierarchy hierarchy = tall.hierarchy(SPIDER);
        assertTrue(hierarchy.groups(origin.getFirst()).isPresent());
        for (int level = GroupRef.CHUNK_LEVEL + 1; level <= hierarchy.top(); ++level) {
            hierarchy.upper(level, 0, 0, 0);
        }
        assertEquals(1, moves(tall, SPIDER, 2, 1, 5, Move.Kind.WALL_UP).size());
        final int[] hole = {2, TALL - 1, 4};
        NavFixtures.set(world, hole[0], hole[1], hole[2], NavFixtures.GLASS);
        final ChunkPos pos = ChunkPos.containing(hole[0], hole[1], hole[2]);
        tall.blocksChanged(Map.of(pos, world.get(pos).copy()), List.of(hole));
        assertTrue(moves(tall, SPIDER, 2, 1, 5, Move.Kind.WALL_UP).isEmpty(), "slick high up");
        TestEdits.assertMatchesFresh(tall, hierarchy, origin, 0);
    }

    /**
     * A spider on top of a cliff too high to drop from climbs down its stone face to a goal below;
     * one that only climbs ladders finds no way.
     */
    @Test
    void testSpiderClimbsDown() {
        raise();
        final Navigation tall = TestHierarchy.navigation(world);
        final List<Move> down = moves(tall, SPIDER, 2, TALL + 1, 4, Move.Kind.WALL_DOWN);
        assertEquals(1, down.size(), down.toString());
        assertEquals(
                List.of(2, 1, 5),
                List.of(down.getFirst().x(), down.getFirst().y(), down.getFirst().z()));
        final Movement start = standing(2, TALL + 1, 2);
        final Movement end = follow(tall, SPIDER, start, 2, 1, 9, GoTo.Status.ARRIVED);
        assertEquals(Fixed.ONE, end.y(), "at the foot");
        follow(tall, CRAWLER, start, 2, 1, 9, GoTo.Status.GAVE_UP);
    }

    /** Raise the whole cliff to {@link #TALL}, stone and glass as before. */
    private void raise() {
        for (int y = TOP; y <= TALL; ++y) {
            for (int z = 0; z < 5; ++z) {
                for (int x = 0; x < 10; ++x) {
                    NavFixtures.set(world, x, y, z, x < 5 ? NavFixtures.STONE : NavFixtures.GLASS);
                }
            }
        }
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
     * Send a spider-sized body to a goal and move it until it arrives or gives up.
     *
     * @param over The navigation.
     * @param profile How it moves.
     * @param start Where it starts.
     * @param x The goal's x.
     * @param y The goal's y.
     * @param z The goal's z.
     * @param expected How it should end.
     * @return Where it ended.
     */
    private Movement follow(
            Navigation over,
            MovementProfile profile,
            Movement start,
            int x,
            int y,
            int z,
            GoTo.Status expected) {
        final GoTo goTo = new GoTo(over, profile, SPIDER_BODY, x, y, z);
        final Gait gait = profile.gait();
        Movement movement = start;
        for (int frame = 0; frame < FRAMES; ++frame) {
            final var input = goTo.input(frame, movement, name -> null);
            if (goTo.status() == GoTo.Status.ARRIVED || goTo.status() == GoTo.Status.GAVE_UP) {
                break;
            }
            movement = PlayerSimulation.walk(movement, input, blocks, SPIDER_BODY, gait);
        }
        assertEquals(expected, goTo.status(), profile.name());
        return movement;
    }

    /**
     * A spider below the cliff goes to a goal on top by the stone face, following the climb through
     * movement; one that only climbs ladders finds no way.
     */
    @Test
    void testSpiderClimbsCliff() {
        final Gait gait = SPIDER.gait();
        final GoTo goTo = new GoTo(navigation, SPIDER, SPIDER_BODY, 7, TOP, 1);
        final Movement below =
                new Movement(
                        MoveMode.WALKING,
                        Fixed.ONE * 7 + Fixed.ONE / 2,
                        Fixed.ONE,
                        Fixed.ONE * 9 + Fixed.ONE / 2,
                        0,
                        0,
                        0,
                        0,
                        0,
                        true);
        Movement movement = below;
        for (int frame = 0; frame < FRAMES; ++frame) {
            final var input = goTo.input(frame, movement, name -> null);
            if (goTo.status() == GoTo.Status.ARRIVED || goTo.status() == GoTo.Status.GAVE_UP) {
                break;
            }
            movement = PlayerSimulation.walk(movement, input, blocks, SPIDER_BODY, gait);
        }
        assertEquals(GoTo.Status.ARRIVED, goTo.status());
        assertEquals(TOP * Fixed.ONE, movement.y(), "on top");
        assertTrue(
                goTo.path().moves().stream()
                        .anyMatch(move -> move.kind() == Move.Kind.WALL_UP && move.x() < 5),
                "up the stone face");

        final GoTo crawler = new GoTo(navigation, CRAWLER, SPIDER_BODY, 7, TOP, 1);
        for (int frame = 0; frame < FRAMES; ++frame) {
            crawler.input(frame, below, name -> null);
            if (crawler.status() == GoTo.Status.GAVE_UP) {
                break;
            }
        }
        assertEquals(GoTo.Status.GAVE_UP, crawler.status());
    }
}
