package com.ikalagaming.graphics.gui.event;

import com.ikalagaming.graphics.gui.enums.GuiInputEventType;
import com.ikalagaming.graphics.gui.enums.GuiInputSource;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.gui.enums.MouseButton;

/**
 * Input events waiting to be processed, oldest first, in a ring of events that are reused once
 * taken off, so queuing input makes no objects once the ring is big enough. Not thread safe: the
 * caller locks.
 */
public final class GuiInputEventQueue {
    /** How many events there is room for at first. */
    private static final int INITIAL_CAPACITY = 32;

    /** The ring, with events made as slots are first used. */
    private GuiInputEvent[] events = new GuiInputEvent[INITIAL_CAPACITY];

    /** Where the oldest event is. */
    private int head;

    /** How many events are queued. */
    private int size;

    /**
     * Whether no events are queued.
     *
     * @return True if empty.
     */
    public boolean isEmpty() {
        return size == 0;
    }

    /**
     * How many events are queued.
     *
     * @return The count.
     */
    public int size() {
        return size;
    }

    /**
     * Queue a new event, to be filled in by the caller.
     *
     * @param type The event type.
     * @param source Where it came from.
     * @return The event, kept by the queue.
     */
    public GuiInputEvent add(GuiInputEventType type, GuiInputSource source) {
        if (size == events.length) {
            grow();
        }
        final int slot = (head + size) % events.length;
        GuiInputEvent event = events[slot];
        if (event == null) {
            event = new GuiInputEvent();
            events[slot] = event;
        }
        event.reset(type, source);
        ++size;
        return event;
    }

    /**
     * The oldest event, without taking it off.
     *
     * @return The event, or null if there is none.
     */
    public GuiInputEvent peek() {
        return size == 0 ? null : events[head];
    }

    /** Take the oldest event off, which the queue reuses later. */
    public void poll() {
        if (size == 0) {
            return;
        }
        head = (head + 1) % events.length;
        --size;
    }

    /** Take every event off. */
    public void clear() {
        head = 0;
        size = 0;
    }

    /**
     * The latest queued event of a type, to filter out duplicate events.
     *
     * @param type The event type.
     * @return The event, or null if none is queued.
     */
    public GuiInputEvent latest(GuiInputEventType type) {
        for (int i = size - 1; i >= 0; --i) {
            final GuiInputEvent event = events[(head + i) % events.length];
            if (event.type() == type) {
                return event;
            }
        }
        return null;
    }

    /**
     * The latest queued key event for a key.
     *
     * @param key The key.
     * @return The event, or null if none is queued.
     */
    public GuiInputEvent latestKey(Key key) {
        for (int i = size - 1; i >= 0; --i) {
            final GuiInputEvent event = events[(head + i) % events.length];
            if (event.type() == GuiInputEventType.KEY && event.key() == key) {
                return event;
            }
        }
        return null;
    }

    /**
     * The latest queued mouse button event for a button.
     *
     * @param button The button.
     * @return The event, or null if none is queued.
     */
    public GuiInputEvent latestButton(MouseButton button) {
        for (int i = size - 1; i >= 0; --i) {
            final GuiInputEvent event = events[(head + i) % events.length];
            if (event.type() == GuiInputEventType.MOUSE_BUTTON && event.button() == button) {
                return event;
            }
        }
        return null;
    }

    /** Make room for twice as many events, keeping them in order from the start. */
    private void grow() {
        final GuiInputEvent[] grown = new GuiInputEvent[events.length * 2];
        for (int i = 0; i < events.length; ++i) {
            grown[i] = events[(head + i) % events.length];
        }
        events = grown;
        head = 0;
    }
}
