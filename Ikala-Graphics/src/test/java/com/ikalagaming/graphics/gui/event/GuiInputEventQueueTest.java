package com.ikalagaming.graphics.gui.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.gui.enums.GuiInputEventType;
import com.ikalagaming.graphics.gui.enums.GuiInputSource;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.gui.enums.MouseButton;
import com.ikalagaming.graphics.gui.enums.MouseSource;

import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;

/** The input event ring: order, lookups, growth and reuse. */
class GuiInputEventQueueTest {
    /** Events stay in order while the ring wraps around and grows. */
    @Test
    void keepsOrderAcrossWrapAndGrowth() {
        final GuiInputEventQueue queue = new GuiInputEventQueue();
        int next = 0;
        int expected = 0;
        // Wrap the ring a few times with a few events in flight
        for (int round = 0; round < 100; ++round) {
            for (int i = 0; i < 5; ++i) {
                queue.add(GuiInputEventType.MOUSE_VIEWPORT, GuiInputSource.NONE).viewport(next++);
            }
            for (int i = 0; i < 4; ++i) {
                assertEquals(expected++, queue.peek().viewportID());
                queue.poll();
            }
        }
        // Then grow it while it is wrapped
        for (int i = 0; i < 200; ++i) {
            queue.add(GuiInputEventType.MOUSE_VIEWPORT, GuiInputSource.NONE).viewport(next++);
        }
        while (!queue.isEmpty()) {
            assertEquals(expected++, queue.peek().viewportID());
            queue.poll();
        }
        assertEquals(next, expected);
        assertNull(queue.peek());
    }

    /** The lookups find the newest matching event, and nothing once it is taken off. */
    @Test
    void findsLatestEvents() {
        final GuiInputEventQueue queue = new GuiInputEventQueue();
        queue.add(GuiInputEventType.KEY, GuiInputSource.KEYBOARD).keyPress(Key.A, true, 1);
        queue.add(GuiInputEventType.KEY, GuiInputSource.KEYBOARD).keyPress(Key.B, true, 1);
        queue.add(GuiInputEventType.KEY, GuiInputSource.KEYBOARD).keyPress(Key.A, false, 0);
        queue.add(GuiInputEventType.MOUSE_BUTTON, GuiInputSource.MOUSE)
                .mouseButton(MouseButton.LEFT, true, MouseSource.MOUSE);

        assertFalse(queue.latestKey(Key.A).down());
        assertTrue(queue.latestKey(Key.B).down());
        assertNull(queue.latestKey(Key.C));
        assertTrue(queue.latestButton(MouseButton.LEFT).down());
        assertNull(queue.latestButton(MouseButton.RIGHT));
        assertSame(
                queue.latestButton(MouseButton.LEFT), queue.latest(GuiInputEventType.MOUSE_BUTTON));

        queue.clear();
        assertNull(queue.latestKey(Key.A));
        // A reused event starts over, keeping nothing from its last use
        final GuiInputEvent reused =
                queue.add(GuiInputEventType.MOUSE_POSITION, GuiInputSource.MOUSE);
        assertNull(reused.key());
        assertFalse(reused.down());
    }

    /** Once the ring is big enough, queuing and taking events makes no objects. */
    @Test
    void reusesEvents() {
        final var threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        final GuiInputEventQueue queue = new GuiInputEventQueue();
        final Runnable frame =
                () -> {
                    for (int i = 0; i < 10; ++i) {
                        queue.add(GuiInputEventType.MOUSE_POSITION, GuiInputSource.MOUSE)
                                .mouse(i, i, MouseSource.MOUSE);
                        queue.latest(GuiInputEventType.MOUSE_POSITION);
                    }
                    while (!queue.isEmpty()) {
                        queue.poll();
                    }
                };
        for (int i = 0; i < 1000; ++i) {
            frame.run();
        }
        long best = Long.MAX_VALUE;
        for (int run = 0; run < 5; ++run) {
            final long before = threads.getCurrentThreadAllocatedBytes();
            for (int i = 0; i < 1000; ++i) {
                frame.run();
            }
            best = Math.min(best, threads.getCurrentThreadAllocatedBytes() - before);
        }
        assertEquals(0, best);
    }
}
