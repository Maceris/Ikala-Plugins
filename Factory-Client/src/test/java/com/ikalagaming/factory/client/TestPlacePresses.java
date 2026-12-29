package com.ikalagaming.factory.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.sim.Frames;
import com.ikalagaming.factory.world.Placing;

import org.junit.jupiter.api.Test;

/** Tests for when the place button places. */
class TestPlacePresses {

    /**
     * When a frame is sampled if the game runs evenly.
     *
     * @param frame The frame.
     * @return The time.
     */
    private static long at(int frame) {
        return frame * Frames.FRAME_NANOS;
    }

    /** Holding places at once and then on every repeat. */
    @Test
    void testHolding() {
        final PlacePresses presses = new PlacePresses();
        assertFalse(presses.press(false, 0));
        for (int frame = 0; frame < 3 * Placing.REPEAT_FRAMES; ++frame) {
            assertEquals(
                    frame % Placing.REPEAT_FRAMES == 0,
                    presses.press(true, at(frame)),
                    "frame " + frame);
        }
    }

    /** A click over before a frame is sampled places once. */
    @Test
    void testShortClick() {
        final PlacePresses presses = new PlacePresses();
        presses.click();
        assertTrue(presses.press(false, 0));
        for (int frame = 1; frame < 3 * Placing.REPEAT_FRAMES; ++frame) {
            assertFalse(presses.press(false, at(frame)), "frame " + frame);
        }
    }

    /** A quick second click waits for the repeat, even if it is over by then. */
    @Test
    void testQuickSecondClick() {
        final PlacePresses presses = new PlacePresses();
        presses.click();
        assertTrue(presses.press(true, 0));
        presses.click();
        for (int frame = 1; frame < Placing.REPEAT_FRAMES; ++frame) {
            assertFalse(presses.press(false, at(frame)), "frame " + frame);
        }
        assertTrue(presses.press(false, at(Placing.REPEAT_FRAMES)));
        assertFalse(presses.press(false, at(2 * Placing.REPEAT_FRAMES)));
    }

    /** Catching up after a hitch samples many frames at once, which isn't holding the button. */
    @Test
    void testHitch() {
        final PlacePresses presses = new PlacePresses();
        presses.click();
        assertTrue(presses.press(true, 0));
        for (int frame = 1; frame < 3 * Placing.REPEAT_FRAMES; ++frame) {
            assertFalse(presses.press(true, Frames.FRAME_NANOS), "frame " + frame);
        }
        assertTrue(presses.press(true, at(Placing.REPEAT_FRAMES)));
    }

    /** A click forgotten, as when a menu opens, doesn't place later. */
    @Test
    void testForgotten() {
        final PlacePresses presses = new PlacePresses();
        presses.click();
        presses.forget();
        assertFalse(presses.press(false, 0));
        assertTrue(presses.press(true, at(1)));
    }
}
