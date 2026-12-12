package com.ikalagaming.factory.server.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.networking.request.clientbound.DebugLines;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.BlockView;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.sim.MoveMode;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerSimulation;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkBlockView;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.MovementProfile;

import org.junit.jupiter.api.Test;

import java.util.Map;

/** Tests for a bot walking to a goal with navigation, through the real movement code. */
class TestGoTo {

    /** The most frames a walk may take. */
    private static final int FRAMES = 4000;

    /** The moves world. */
    private final Map<ChunkPos, Chunk> world = NavFixtures.world("moves.txt");

    /** Navigation over it, its builds and searches run at once on this thread. */
    private final Navigation navigation =
            new Navigation(NavFixtures.BLOCKS, Runnable::run, Runnable::run);

    /** The blocks, for movement. */
    private final BlockView blocks = new ChunkBlockView(world::get, NavFixtures.BLOCKS.shapes());

    /** Load the world, which builds the nav chunk at the origin. */
    TestGoTo() {
        world.forEach((pos, chunk) -> navigation.chunkLoaded(pos, chunk.copy()));
    }

    /**
     * A body standing in the middle of a place.
     *
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @return Its movement.
     */
    private Movement standingAt(int x, int y, int z) {
        final int feet = navigation.view().feet(x, y, z);
        return new Movement(
                MoveMode.WALKING,
                Fixed.ONE * x + Fixed.ONE / 2,
                (long) feet * Fixed.ONE / BlockShape.CELL,
                Fixed.ONE * z + Fixed.ONE / 2,
                0,
                0,
                0,
                0,
                0,
                true);
    }

    /**
     * Run a behavior until it is done or out of frames.
     *
     * @param goTo The behavior.
     * @param start Where the body starts.
     * @return Where the body ends.
     */
    private Movement run(GoTo goTo, Movement start) {
        Movement movement = start;
        for (int frame = 0; frame < FRAMES; ++frame) {
            final var input = goTo.input(frame, movement, name -> null);
            if (goTo.status() == GoTo.Status.ARRIVED || goTo.status() == GoTo.Status.GAVE_UP) {
                break;
            }
            movement = PlayerSimulation.step(movement, input, blocks, GameMode.SURVIVAL);
        }
        return movement;
    }

    /** From the far corner, a bot walks and jumps up onto the platform, and stops there. */
    @Test
    void testWalksThere() {
        assertTrue(navigation.chunk(new ChunkPos(0, 0, 0)).isPresent());
        final GoTo goTo = new GoTo(navigation, MovementProfile.PLAYER, 4, 2, 8);
        final Movement end = run(goTo, standingAt(15, 1, 15));
        assertEquals(GoTo.Status.ARRIVED, goTo.status());
        assertEquals(4, Math.floorDiv(end.x(), Fixed.ONE));
        assertEquals(8, Math.floorDiv(end.z(), Fixed.ONE));
        assertEquals(2, Math.floorDiv(end.y(), Fixed.ONE));
        assertTrue(goTo.path().moves().stream().anyMatch(m -> m.kind() == Move.Kind.JUMP_UP));
    }

    /** A goal nothing reaches: the bot walks as near as it can, tries again, and gives up. */
    @Test
    void testGivesUp() {
        final GoTo goTo = new GoTo(navigation, MovementProfile.PLAYER, 1, 5, 13);
        final Movement end = run(goTo, standingAt(4, 2, 13));
        assertEquals(GoTo.Status.GAVE_UP, goTo.status());
        assertFalse(goTo.path().reached());
        assertEquals(3, Math.floorDiv(end.x(), Fixed.ONE));
    }

    /** A bot outside the area navigation covers waits, tries again, and gives up. */
    @Test
    void testNowhereToStart() {
        final GoTo goTo = new GoTo(navigation, MovementProfile.PLAYER, 4, 2, 8);
        final Movement outside =
                new Movement(MoveMode.WALKING, -40 * Fixed.ONE, 0, 0, 0, 0, 0, 0, 0, true);
        int frames = 0;
        while (goTo.status() != GoTo.Status.GAVE_UP && frames < FRAMES) {
            goTo.input(frames++, outside, name -> null);
        }
        assertEquals(GoTo.Status.GAVE_UP, goTo.status());
        assertTrue(frames >= (GoTo.MAX_SEARCHES - 1) * GoTo.RETRY_FRAMES, String.valueOf(frames));
        assertNull(goTo.path());
    }

    /**
     * A path's debug lines: one a move, colored by kind, and one on to a goal it stops short of.
     */
    @Test
    void testPathLines() {
        final NavPath path =
                navigation.search(
                        MovementProfile.PLAYER,
                        standingAt(4, 2, 13).x(),
                        standingAt(4, 2, 13).y(),
                        standingAt(4, 2, 13).z(),
                        1,
                        5,
                        13,
                        PathSearch.DEFAULT_LIMIT);
        assertFalse(path.reached());
        final DebugLines lines = NavDebug.path(path, 1, 5, 13);
        assertEquals(path.moves().size(), lines.size());
        assertEquals(lines.size() * DebugLines.NUMBERS_PER_LINE, lines.getPoints().size());
        for (int i = 1; i < path.moves().size(); ++i) {
            assertEquals(
                    NavDebug.color(path.moves().get(i).kind()), (int) lines.getColors().get(i - 1));
        }
        assertEquals(NavDebug.SHORT_COLOR, (int) lines.getColors().getLast());

        final DebugLines places =
                NavDebug.places(navigation.view(), MovementProfile.PLAYER.size(), 4, 1, 4, 1);
        assertTrue(places.size() > 0);
    }
}
