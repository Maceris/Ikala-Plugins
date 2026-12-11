package com.ikalagaming.factory.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.Meters;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.SizeClass;

import org.junit.jupiter.api.Test;

/**
 * Tests for clinging: something that climbs any surface holds on to walls as to a ladder, hangs
 * from ceilings, and lets go of both; slick blocks can't be held, and nothing else clings.
 */
class TestClinging {

    /** A spider's movement: climbs any surface. */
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

    /** Its gait, which clings. */
    private static final Gait CLINGS = SPIDER.gait();

    /** The same speeds, but only for ladders. */
    private static final Gait LADDERS_ONLY =
            new Gait(
                    CLINGS.walkSpeed(),
                    CLINGS.sprintSpeed(),
                    CLINGS.jumpSpeed(),
                    CLINGS.climbSpeed(),
                    CLINGS.climbSlideSpeed(),
                    CLINGS.climbSideSpeed());

    /** A body half a block across and 0.6 m tall. */
    private static final Body BODY = Meters.body(0.5, 0.6, 0.45);

    /** Ground below y = 0 and a wall three blocks high from z = -3 on, with a flat top. */
    private static final BlockView WALL = BlockView.where((x, y, z) -> y < 0 || z <= -3 && y <= 2);

    /** Ground below y = 0 and a ceiling at y = 1, so a 1 m room open to the sides. */
    private static final BlockView CEILING = BlockView.where((x, y, z) -> y < 0 || y == 1);

    /** The ceiling room with a wall along z = -3. */
    private static final BlockView CORNER =
            BlockView.where((x, y, z) -> y < 0 || y == 1 || z == -3 && y < 1);

    /** Standing on the floor in the middle of a block. */
    private static final Movement STANDING =
            new Movement(MoveMode.WALKING, Fixed.ONE / 2, 0, Fixed.ONE / 2, 0, 0, 0, 0, 0, true);

    /**
     * A view of the same blocks where nothing can be held.
     *
     * @param blocks The blocks.
     * @return The slick view.
     */
    private static BlockView slick(BlockView blocks) {
        return new BlockView() {
            @Override
            public BlockShape shape(int x, int y, int z) {
                return blocks.shape(x, y, z);
            }

            @Override
            public boolean holds(int x, int y, int z) {
                return false;
            }
        };
    }

    /**
     * Walk for some frames with the same buttons, facing north (toward -z).
     *
     * @param from Where it starts.
     * @param gait Its gait.
     * @param buttons The buttons.
     * @param frames How many frames.
     * @param blocks The blocks.
     * @return Where it ends.
     */
    private static Movement walk(
            Movement from, Gait gait, int buttons, int frames, BlockView blocks) {
        Movement movement = from;
        final PlayerInput input = new PlayerInput(buttons, 0, 0);
        for (int i = 0; i < frames; ++i) {
            movement = PlayerSimulation.walk(movement, input, blocks, BODY, gait);
        }
        return movement;
    }

    /** Only profiles that climb any surface cling. */
    @Test
    void testWhoClings() {
        assertTrue(CLINGS.clings());
        assertFalse(Gait.PLAYER.clings());
        assertFalse(MovementProfile.PLAYER.gait().clings());
    }

    /**
     * Walking into a wall climbs it at the climbing speed and over the top onto it; without
     * clinging, or on a slick wall, the body stays at its foot.
     */
    @Test
    void testClimbsWall() {
        final Movement climbing = walk(STANDING, CLINGS, PlayerInput.FORWARD, 90, WALL);
        assertTrue(climbing.y() > Fixed.ONE, "climbing, at y " + (double) climbing.y() / Fixed.ONE);
        assertEquals(CLINGS.climbSpeed(), climbing.vy(), "at the climbing speed");
        final Movement over = walk(STANDING, CLINGS, PlayerInput.FORWARD, 200, WALL);
        assertEquals(3 * Fixed.ONE, over.y(), "on top of the wall");
        assertTrue(over.onGround());
        assertTrue(over.z() < -2 * Fixed.ONE, "walked onto it");

        final Movement plain = walk(STANDING, LADDERS_ONLY, PlayerInput.FORWARD, 200, WALL);
        assertEquals(0, plain.y(), "not clinging, it stays at the wall's foot");
        final Movement slipping = walk(STANDING, CLINGS, PlayerInput.FORWARD, 200, slick(WALL));
        assertEquals(0, slipping.y(), "a slick wall can't be held");
    }

    /**
     * On a wall, as on a ladder, sneaking holds the body where it is, and with nothing pressed it
     * slides down; standing beside a wall without pressing into it doesn't climb.
     */
    @Test
    void testWallHoldAndSlide() {
        final Movement up = walk(STANDING, CLINGS, PlayerInput.FORWARD, 90, WALL);
        final Movement held = walk(up, CLINGS, PlayerInput.DOWN, 30, WALL);
        assertEquals(up.y(), held.y(), "sneaking holds");
        final Movement slid = walk(up, CLINGS, 0, 30, WALL);
        assertTrue(slid.y() < up.y(), "nothing pressed slides down");
        assertTrue(slid.vy() >= -CLINGS.climbSlideSpeed(), "no faster than the slide");

        final Movement beside =
                walk(
                        new Movement(
                                MoveMode.WALKING,
                                Fixed.ONE / 2,
                                0,
                                -2 * Fixed.ONE + BODY.halfWidth(),
                                0,
                                0,
                                0,
                                0,
                                0,
                                true),
                        CLINGS,
                        PlayerInput.RIGHT,
                        30,
                        WALL);
        assertEquals(0, beside.y(), "walking along the wall stays on the ground");
        assertTrue(beside.onGround());
    }

    /**
     * A jump up to a ceiling hangs from it, the keys move it along the ceiling, and sneaking lets
     * go; without clinging the jump falls back.
     */
    @Test
    void testHangsFromCeiling() {
        // Jump once, then let go of jump
        final Movement jumped = walk(STANDING, CLINGS, PlayerInput.UP, 1, CEILING);
        final Movement hanging = walk(jumped, CLINGS, 0, 60, CEILING);
        assertEquals(Fixed.ONE - BODY.height(), hanging.y(), "its top against the ceiling");
        assertFalse(hanging.onGround());
        assertEquals(0, hanging.vy());

        final Movement crawled = walk(hanging, CLINGS, PlayerInput.FORWARD, 60, CEILING);
        assertEquals(hanging.y(), crawled.y(), "still hanging");
        assertTrue(crawled.z() < hanging.z() - Fixed.ONE, "crawled along the ceiling");
        assertTrue(-crawled.vz() <= CLINGS.climbSideSpeed(), "at most the climbing speed across");

        final Movement dropped = walk(crawled, CLINGS, PlayerInput.DOWN, 60, CEILING);
        assertEquals(0, dropped.y(), "sneaking lets go");
        assertTrue(dropped.onGround());

        final Movement plain =
                walk(
                        walk(STANDING, LADDERS_ONLY, PlayerInput.UP, 1, CEILING),
                        LADDERS_ONLY,
                        0,
                        60,
                        CEILING);
        assertEquals(0, plain.y(), "not clinging, the jump falls back");
        final Movement slipping =
                walk(
                        walk(STANDING, CLINGS, PlayerInput.UP, 1, slick(CEILING)),
                        CLINGS,
                        0,
                        60,
                        slick(CEILING));
        assertEquals(0, slipping.y(), "a slick ceiling can't be held");
    }

    /**
     * Climbing a wall up into a ceiling holds there while pressing into the wall; turning away
     * crawls off along the ceiling, and letting go in the corner slides down the wall.
     */
    @Test
    void testCorner() {
        final Movement top = walk(STANDING, CLINGS, PlayerInput.FORWARD, 120, CORNER);
        assertEquals(Fixed.ONE - BODY.height(), top.y(), "up the wall to the ceiling");
        final Movement away = walk(top, CLINGS, PlayerInput.BACK, 60, CORNER);
        assertEquals(top.y(), away.y(), "hanging from the ceiling, away from the wall");
        assertTrue(away.z() > top.z() + Fixed.ONE);
        final Movement slid = walk(top, CLINGS, 0, 20, CORNER);
        assertTrue(slid.y() < top.y(), "letting go in the corner slides down the wall");
    }
}
