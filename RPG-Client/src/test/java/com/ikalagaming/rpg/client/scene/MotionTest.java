package com.ikalagaming.rpg.client.scene;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/** Tests getting from one place to the next. */
class MotionTest {

    private static final double NEAR = 1e-6;
    private static final double FRAME = 1 / 60.0;

    private final Motion motion = new Motion();

    /** Walk along x, told where to be 20 times a second. */
    private double walk(double from, double to, double yaw) {
        double highest = 0;
        for (int i = 1; i <= 20; ++i) {
            motion.goTo(new Vector3d(from + (to - from) * i / 20, 0, 0));
            for (int j = 0; j < 3; ++j) {
                motion.update(FRAME, yaw);
                highest = Math.max(highest, motion.hop());
            }
        }
        return highest;
    }

    private void rest(double yaw) {
        for (int i = 0; i < 60; ++i) {
            motion.update(FRAME, yaw);
        }
    }

    @Test
    void theFirstPlaceIsReachedAtOnce() {
        motion.goTo(new Vector3d(7, 0, 3));
        assertEquals(new Vector3d(7, 0, 3), motion.getAt());
    }

    @Test
    void stepsAreSmooth() {
        motion.goTo(new Vector3d());
        double before = 0;
        for (int i = 1; i <= 20; ++i) {
            motion.goTo(new Vector3d(i * 0.075, 0, 0));
            for (int j = 0; j < 3; ++j) {
                motion.update(FRAME, 0);
                final double step = motion.getAt().x - before;
                assertTrue(step > 0 && step < 0.06, () -> "It went " + step);
                before = motion.getAt().x;
            }
        }
        rest(0);
        assertEquals(1.5, motion.getAt().x, NEAR);
    }

    @Test
    void walkersHopAndComeDown() {
        motion.goTo(new Vector3d());
        assertTrue(walk(0, 1.5, 0) > 0.03);
        rest(0);
        assertEquals(0, motion.hop(), NEAR);
    }

    @Test
    void leapsAreNotWalked() {
        motion.goTo(new Vector3d());
        motion.goTo(new Vector3d(30, 0, 0));
        assertEquals(30, motion.getAt().x, NEAR);
        assertEquals(0, motion.hop(), NEAR);
    }

    @Test
    void goingLeftShowsTheBack() {
        motion.goTo(new Vector3d());
        rest(0);
        assertEquals(0, motion.side(), NEAR);
        walk(0, -1.5, 0);
        rest(0);
        assertEquals(Math.PI, motion.side(), NEAR);
        walk(-1.5, 0, 0);
        rest(0);
        assertEquals(0, motion.side(), NEAR);
        // The same way is left for a camera on the other side
        walk(0, 1.5, 180);
        rest(180);
        assertEquals(Math.PI, motion.side(), NEAR);
    }
}
