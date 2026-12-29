package com.ikalagaming.factory.server.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.BlockView;
import com.ikalagaming.factory.sim.Body;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.Gait;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerSimulation;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.Meters;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.SizeClass;

import org.junit.jupiter.api.Test;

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

    /** Navigation over it. */
    private final Navigation navigation = TestHierarchy.navigation(world);

    /** The blocks, for movement. */
    private final BlockView blocks = NavFixtures.blocks(world);

    /**
     * At the foot of the stone face a spider climbs straight up onto the top, at its climbing speed
     * and a block's walk; at the glass face, or for something that only climbs ladders, there is no
     * climb.
     */
    @Test
    void testMoves() {
        final NavView view = navigation.view();
        final List<Move> up = NavFixtures.moves(view, SPIDER, 2, 1, 5, Move.Kind.WALL_UP);
        assertEquals(1, up.size(), up.toString());
        final Move climb = up.getFirst();
        assertEquals(List.of(2, TOP, 4), List.of(climb.x(), climb.y(), climb.z()));
        assertEquals(TOP * BlockShape.CELL, climb.feet());
        assertEquals(Math.round(SPIDER.climbMillis(4) + SPIDER.walkMillis(1)), climb.cost(), 1);
        assertTrue(
                NavFixtures.moves(view, SPIDER, 7, 1, 5, Move.Kind.WALL_UP).isEmpty(),
                "glass is too slick");
        assertTrue(
                NavFixtures.moves(view, CRAWLER, 2, 1, 5, Move.Kind.WALL_UP).isEmpty(),
                "only ladder climbers");
        assertTrue(
                NavFixtures.moves(view, SPIDER, 2, 1, 7, Move.Kind.WALL_UP).isEmpty(),
                "away from the wall, none");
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
        assertEquals(1, NavFixtures.moves(tall.view(), SPIDER, 2, 1, 5, Move.Kind.WALL_UP).size());
        final int[] hole = {2, TALL - 1, 4};
        NavFixtures.edit(tall, world, NavFixtures.GLASS, hole);
        assertTrue(
                NavFixtures.moves(tall.view(), SPIDER, 2, 1, 5, Move.Kind.WALL_UP).isEmpty(),
                "slick high up");
        TestEdits.assertMatchesFresh(tall, hierarchy, origin, "glazing the wall");
    }

    /**
     * A spider on top of a cliff too high to drop from climbs down its stone face to a goal below;
     * one that only climbs ladders finds no way.
     */
    @Test
    void testSpiderClimbsDown() {
        raise();
        final Navigation tall = TestHierarchy.navigation(world);
        final List<Move> down =
                NavFixtures.moves(tall.view(), SPIDER, 2, TALL + 1, 4, Move.Kind.WALL_DOWN);
        assertEquals(1, down.size(), down.toString());
        assertEquals(
                List.of(2, 1, 5),
                List.of(down.getFirst().x(), down.getFirst().y(), down.getFirst().z()));
        final Movement start = NavFixtures.standing(2, TALL + 1, 2);
        final Movement end =
                follow(
                        new GoTo(tall, SPIDER, SPIDER_BODY, 2, 1, 9),
                        SPIDER,
                        start,
                        GoTo.Status.ARRIVED);
        assertEquals(Fixed.ONE, end.y(), "at the foot");
        follow(new GoTo(tall, CRAWLER, SPIDER_BODY, 2, 1, 9), CRAWLER, start, GoTo.Status.GAVE_UP);
    }

    /** Raise the whole cliff to {@link #TALL}, stone and glass as before. */
    private void raise() {
        NavFixtures.fill(world, 0, 4, TOP, TALL, 0, 4, NavFixtures.STONE);
        NavFixtures.fill(world, 5, 9, TOP, TALL, 0, 4, NavFixtures.GLASS);
    }

    /**
     * Send a spider-sized body on its way and move it until it arrives or gives up.
     *
     * @param goTo Where it goes.
     * @param profile How it moves.
     * @param start Where it starts.
     * @param expected How it should end.
     * @return Where it ended.
     */
    private Movement follow(
            GoTo goTo, MovementProfile profile, Movement start, GoTo.Status expected) {
        final Gait gait = profile.gait();
        final Movement end =
                NavFixtures.follow(
                        goTo,
                        start,
                        FRAMES,
                        (before, input) ->
                                PlayerSimulation.walk(before, input, blocks, SPIDER_BODY, gait));
        assertEquals(expected, goTo.status(), profile.name());
        return end;
    }

    /**
     * A spider below the cliff goes to a goal on top by the stone face, following the climb through
     * movement; one that only climbs ladders finds no way.
     */
    @Test
    void testSpiderClimbsCliff() {
        final GoTo goTo = new GoTo(navigation, SPIDER, SPIDER_BODY, 7, TOP, 1);
        final Movement below = NavFixtures.standing(7, 1, 9);
        final Movement end = follow(goTo, SPIDER, below, GoTo.Status.ARRIVED);
        assertEquals(TOP * Fixed.ONE, end.y(), "on top");
        assertTrue(
                goTo.path().moves().stream()
                        .anyMatch(move -> move.kind() == Move.Kind.WALL_UP && move.x() < 5),
                "up the stone face");

        follow(
                new GoTo(navigation, CRAWLER, SPIDER_BODY, 7, TOP, 1),
                CRAWLER,
                below,
                GoTo.Status.GAVE_UP);
    }
}
