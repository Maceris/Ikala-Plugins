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

import java.util.Map;

/** Tests for the follower driving bodies other than a player's, with their own gaits. */
class TestCreatureGoTo {

    /** The most frames a walk may take. */
    private static final int FRAMES = 2000;

    /** A small animal: quick, a block's jump, no doors or ladders. */
    private static final MovementProfile CRITTER =
            new MovementProfile("t:critter", SizeClass.SMALL, 3, 7, 1.1, 2, 4, 8, 500);

    /** Its body: half a block wide and 0.6 m tall. */
    private static final Body CRITTER_BODY = Meters.body(0.5, 0.6, 0.45);

    /** The goal's z, past the wall. */
    private static final int GOAL_Z = 7;

    /** The crawl world. */
    private final Map<ChunkPos, Chunk> world = NavFixtures.world("crawl.txt");

    /** Navigation over it, its builds and searches run at once on this thread. */
    private final Navigation navigation =
            new Navigation(NavFixtures.BLOCKS, Runnable::run, Runnable::run);

    /** The blocks, for movement. */
    private final BlockView blocks = new ChunkBlockView(world::get, NavFixtures.BLOCKS.shapes());

    /** Load the world. */
    TestCreatureGoTo() {
        world.forEach((pos, chunk) -> navigation.chunkLoaded(pos, chunk.copy()));
    }

    /**
     * Walk a body to the far side of the wall with the follower.
     *
     * @param profile How it moves.
     * @param body Its body.
     * @param end Gets where it ends.
     * @return The follower.
     */
    private GoTo run(MovementProfile profile, Body body, Movement[] end) {
        final GoTo goTo = new GoTo(navigation, profile, body, 5, 1, GOAL_Z);
        final Gait gait = profile.gait();
        Movement movement =
                new Movement(
                        MoveMode.WALKING,
                        Fixed.ONE * 5 + Fixed.ONE / 2,
                        (long) navigation.view().feet(5, 1, 1) * Fixed.ONE / BlockShape.CELL,
                        Fixed.ONE + Fixed.ONE / 2,
                        0,
                        0,
                        0,
                        0,
                        0,
                        true);
        for (int frame = 0; frame < FRAMES; ++frame) {
            final var input = goTo.input(frame, movement, name -> null);
            if (goTo.status() == GoTo.Status.ARRIVED || goTo.status() == GoTo.Status.GAVE_UP) {
                break;
            }
            movement = PlayerSimulation.walk(movement, input, blocks, body, gait);
        }
        end[0] = movement;
        return goTo;
    }

    /**
     * A small creature crawls through the low opening in the wall to the goal, at its own speed; a
     * person-sized one finds no way.
     */
    @Test
    void testSmallCrawlsThrough() {
        final Movement[] end = new Movement[1];
        final GoTo critter = run(CRITTER, CRITTER_BODY, end);
        assertEquals(GoTo.Status.ARRIVED, critter.status());
        assertEquals(GOAL_Z, Math.floorDiv(end[0].z(), Fixed.ONE));

        final GoTo person = run(MovementProfile.PLAYER, Body.PLAYER, end);
        assertEquals(GoTo.Status.GAVE_UP, person.status());
        assertTrue(Math.floorDiv(end[0].z(), Fixed.ONE) < 4, "still on the near side");
    }
}
