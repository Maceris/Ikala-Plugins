package com.ikalagaming.factory.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.sim.PlayerInput;

import org.junit.jupiter.api.Test;

import java.util.List;

/** Tests for a player's input buffer. */
class TestInputBuffer {

    /** An input to tell apart from the others. */
    private static PlayerInput input(int buttons) {
        return new PlayerInput(buttons, 0, 0);
    }

    /** Inputs are used on their frames, and a missing one repeats the last and counts. */
    @Test
    void testTakeAndMiss() {
        final InputBuffer buffer = new InputBuffer();
        // Nothing has arrived yet, so nothing is a miss
        assertEquals(PlayerInput.NONE, buffer.take(0));
        assertEquals(0, buffer.misses());
        assertTrue(buffer.offer(1, 1, input(1)));
        assertTrue(buffer.offer(1, 3, input(3)));
        assertEquals(2, buffer.buffered(0));
        assertEquals(input(1), buffer.take(1));
        assertEquals(input(1), buffer.take(2));
        assertEquals(1, buffer.misses());
        assertEquals(input(3), buffer.take(3));
        assertEquals(0, buffer.buffered(3));
    }

    /** A missing input repeats the held buttons but not a press, which happens only once. */
    @Test
    void testPressesDontRepeat() {
        final InputBuffer buffer = new InputBuffer();
        assertTrue(buffer.offer(0, 0, input(PlayerInput.FORWARD | PlayerInput.PLACE)));
        assertEquals(input(PlayerInput.FORWARD | PlayerInput.PLACE), buffer.take(0));
        assertEquals(input(PlayerInput.FORWARD), buffer.take(1));
        assertEquals(1, buffer.misses());
    }

    /** Late inputs and inputs too far ahead are dropped. */
    @Test
    void testLateAndEarly() {
        final InputBuffer buffer = new InputBuffer();
        assertFalse(buffer.offer(10, 9, input(1)));
        assertTrue(buffer.offer(10, 10, input(2)));
        assertTrue(buffer.offer(10, 10 + InputBuffer.MAX_AHEAD - 1, input(3)));
        assertFalse(buffer.offer(10, 10 + InputBuffer.MAX_AHEAD, input(4)));
        assertEquals(2, buffer.buffered(9));
        // A slot reused by a later frame doesn't answer for an earlier one
        assertEquals(input(2), buffer.take(10));
        assertEquals(input(2), buffer.take(10 + 64));
        assertEquals(1, buffer.misses());
    }

    /** A click that comes after its frame ran waits for the next, once however often it is sent. */
    @Test
    void testLateClick() {
        final InputBuffer buffer = new InputBuffer();
        buffer.offer(0, 0, input(PlayerInput.FORWARD));
        buffer.take(0);
        buffer.take(1);
        final PlayerInput click =
                new PlayerInput(
                        PlayerInput.FORWARD | PlayerInput.PLACE | PlayerInput.DOWN, 100, -200, 3);
        for (int i = 0; i < 3; ++i) {
            assertFalse(buffer.offer(2, 1, click));
        }
        assertEquals(input(PlayerInput.FORWARD), buffer.take(2));
        // Where the player looked, what they had selected and sneaking, but not walking
        assertEquals(
                List.of(
                        new InputBuffer.Press(
                                1,
                                new PlayerInput(
                                        PlayerInput.PLACE | PlayerInput.DOWN, 100, -200, 3))),
                buffer.duePresses(2));
        assertFalse(buffer.offer(3, 1, click));
        assertEquals(List.of(), buffer.duePresses(3));
    }

    /** A click used on its frame isn't used again when the client sends it once more. */
    @Test
    void testUsedClickIsntRepeated() {
        final InputBuffer buffer = new InputBuffer();
        buffer.offer(0, 0, input(PlayerInput.PLACE));
        buffer.take(0);
        assertFalse(buffer.offer(1, 0, input(PlayerInput.PLACE)));
        assertEquals(List.of(), buffer.duePresses(1));
    }

    /** Late holding of use counts only where the frame didn't hold it already. */
    @Test
    void testLateUse() {
        final InputBuffer buffer = new InputBuffer();
        buffer.offer(0, 0, input(PlayerInput.USE));
        buffer.take(0);
        // Repeats use
        buffer.take(1);
        buffer.offer(2, 1, input(PlayerInput.USE));
        buffer.offer(2, 2, input(0));
        buffer.take(2);
        buffer.take(3);
        assertEquals(List.of(), buffer.duePresses(3));
        buffer.offer(4, 3, input(PlayerInput.USE));
        assertEquals(
                List.of(new InputBuffer.Press(3, input(PlayerInput.USE))), buffer.duePresses(4));
    }

    /** A click in an input that is replaced before its frame still happens on it, and only once. */
    @Test
    void testReplacedClick() {
        final InputBuffer buffer = new InputBuffer();
        assertTrue(buffer.offer(0, 5, input(PlayerInput.DROP)));
        assertTrue(buffer.offer(0, 5, input(PlayerInput.LEFT)));
        // The first again, as when messages arrive out of order
        assertTrue(buffer.offer(0, 5, input(PlayerInput.DROP)));
        assertTrue(buffer.offer(0, 5, input(PlayerInput.LEFT)));
        assertEquals(List.of(), buffer.duePresses(4));
        assertEquals(input(PlayerInput.LEFT), buffer.take(5));
        assertEquals(
                List.of(new InputBuffer.Press(5, input(PlayerInput.DROP))), buffer.duePresses(5));
        assertEquals(List.of(), buffer.duePresses(6));
    }

    /** Late clicks come oldest first, and one too old to matter doesn't come at all. */
    @Test
    void testLateClickOrder() {
        final InputBuffer buffer = new InputBuffer();
        final int now = InputBuffer.MAX_LATE + 10;
        for (int frame = 0; frame < now; ++frame) {
            buffer.take(frame);
        }
        for (int frame : new int[] {now - 1, 9, 10, now - 20}) {
            buffer.offer(now, frame, input(PlayerInput.PLACE));
        }
        assertEquals(
                List.of(10L, now - 20L, now - 1L),
                buffer.duePresses(now).stream().map(InputBuffer.Press::frame).toList());
    }

    /** The same input offered twice, as the sliding window does, is used once. */
    @Test
    void testRepeats() {
        final InputBuffer buffer = new InputBuffer();
        for (int i = 0; i < 3; ++i) {
            buffer.offer(0, 0, input(1));
            buffer.offer(0, 1, input(2));
        }
        assertEquals(input(1), buffer.take(0));
        assertEquals(input(2), buffer.take(1));
        assertEquals(0, buffer.misses());
        assertEquals(0, buffer.buffered(1));
    }
}
