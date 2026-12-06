package com.ikalagaming.factory.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Tests for {@link Breaking}. */
class TestBreaking {

    /** About a second of frames. */
    private static final int ONE_SECOND = 1000 / Frames.FRAME_MILLIS;

    /** Ground below y 0, nothing above. */
    private static final BlockView GROUND = BlockView.where((x, y, z) -> y < 0);

    /** Standing on the ground in the middle of block 0, 0, looking straight down. */
    private static final Movement LOOKING_DOWN =
            new Movement(
                    MoveMode.WALKING,
                    Fixed.ONE / 2,
                    0,
                    Fixed.ONE / 2,
                    0,
                    0,
                    0,
                    0,
                    Angle.QUARTER,
                    true);

    /** Holding use. */
    private static final PlayerInput USING = new PlayerInput(PlayerInput.USE, 0, Angle.QUARTER);

    /** Not holding anything. */
    private static final PlayerInput IDLE = new PlayerInput(0, 0, Angle.QUARTER);

    /**
     * Step frames with the same input.
     *
     * @param state The state to start from.
     * @param input The input.
     * @param times How long blocks take.
     * @param frames How many frames.
     * @return The state after them.
     */
    private static Breaking.State run(
            Breaking.State state, PlayerInput input, Breaking.Times times, int frames) {
        Breaking.State now = state;
        for (int i = 0; i < frames; ++i) {
            now = Breaking.step(now, input, LOOKING_DOWN, GROUND, times, GameMode.SURVIVAL);
        }
        return now;
    }

    /** A 160 ms block breaks on the tenth frame of holding, counting up before. */
    @Test
    void testOverTime() {
        final Breaking.Times times = (x, y, z, mode) -> 160;
        Breaking.State state = run(Breaking.State.NONE, USING, times, 9);
        assertTrue(state.active());
        assertFalse(state.broke());
        assertEquals(0, state.x());
        assertEquals(-1, state.y());
        assertEquals(144, state.progressMillis());
        assertEquals(160, state.requiredMillis());
        assertEquals(9, state.stage(10));
        state = run(state, USING, times, 1);
        assertTrue(state.broke());
    }

    /** Letting go starts over, and so does a block that can't be broken. */
    @Test
    void testStartsOver() {
        final Breaking.Times times = (x, y, z, mode) -> 160;
        Breaking.State state = run(Breaking.State.NONE, USING, times, 5);
        state = run(state, IDLE, times, 1);
        assertFalse(state.active());
        assertEquals(-1, state.stage(10));
        state = run(state, USING, times, 9);
        assertFalse(state.broke());
        state = run(Breaking.State.NONE, USING, (x, y, z, mode) -> Breaking.Times.CANNOT, 100);
        assertFalse(state.active());
        assertFalse(state.broke());
    }

    /**
     * Breaking at once still comes at most 20 times a second: 20 breaks in 63 frames, about a
     * second, and the first frame breaks right away.
     */
    @Test
    void testCap() {
        final Breaking.Times times = (x, y, z, mode) -> 0;
        Breaking.State state = Breaking.State.NONE;
        int breaks = 0;
        for (int frame = 0; frame < ONE_SECOND; ++frame) {
            state = run(state, USING, times, 1);
            if (state.broke()) {
                ++breaks;
                if (breaks == 1) {
                    assertEquals(0, frame);
                }
            }
        }
        assertTrue(breaks <= Breaking.MAX_PER_SECOND + 1, "breaks " + breaks);
        assertTrue(breaks >= Breaking.MAX_PER_SECOND - 1, "breaks " + breaks);
    }

    /** Creative breaks at once, but only every 0.3 s: four breaks in about a second. */
    @Test
    void testCreative() {
        final Breaking.Times times = (x, y, z, mode) -> 0;
        Breaking.State state = Breaking.State.NONE;
        int breaks = 0;
        for (int frame = 0; frame < ONE_SECOND; ++frame) {
            state = Breaking.step(state, USING, LOOKING_DOWN, GROUND, times, GameMode.CREATIVE);
            if (state.broke()) {
                ++breaks;
            }
        }
        assertEquals(4, breaks);
    }

    /** A pause doesn't bank breaks beyond one frame. */
    @Test
    void testNoBanking() {
        final Breaking.Times times = (x, y, z, mode) -> 0;
        Breaking.State state = run(Breaking.State.NONE, IDLE, times, 100);
        assertTrue(state.waitMicros() >= -Breaking.FRAME_MICROS);
        state = run(state, USING, times, 1);
        assertTrue(state.broke());
        state = run(state, USING, times, 1);
        assertFalse(state.broke());
    }
}
