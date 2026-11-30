package com.ikalagaming.graphics.gui.event;

import com.ikalagaming.graphics.gui.enums.*;

/**
 * A queued input event. Events are kept and reused by {@link GuiInputEventQueue}, so one is only
 * valid until it is taken off the queue, and nothing should keep it. Which fields mean anything
 * depends on the {@link #type()}.
 */
public final class GuiInputEvent {
    /** What kind of event this is. */
    private GuiInputEventType type = GuiInputEventType.NONE;

    /** Where it came from. */
    private GuiInputSource source = GuiInputSource.NONE;

    /** The mouse position or wheel amount along x, or a key's analog value. */
    private float x;

    /** The mouse position or wheel amount along y. */
    private float y;

    /** What kind of mouse sent a mouse event. */
    private MouseSource mouseSource = MouseSource.MOUSE;

    /** The mouse button of a button event. */
    private com.ikalagaming.graphics.gui.enums.MouseButton button;

    /** The key of a key event. */
    private Key key;

    /** Whether a button or key went down, or the app gained focus. */
    private boolean down;

    /** The UTF-16 character of a text event. */
    private char character;

    /** The hovered viewport of a viewport event. */
    private int viewportID;

    /** Made only by the queue. */
    GuiInputEvent() {}

    /**
     * Start the event over as a new one, clearing what an earlier use left.
     *
     * @param type The event type.
     * @param source Where it came from.
     */
    void reset(GuiInputEventType type, GuiInputSource source) {
        this.type = type;
        this.source = source;
        x = 0;
        y = 0;
        mouseSource = MouseSource.MOUSE;
        button = null;
        key = null;
        down = false;
        character = 0;
        viewportID = 0;
    }

    /**
     * What kind of event this is.
     *
     * @return The type.
     */
    public GuiInputEventType type() {
        return type;
    }

    /**
     * Where the event came from.
     *
     * @return The source.
     */
    public GuiInputSource source() {
        return source;
    }

    /**
     * The mouse position along x, for a mouse position event.
     *
     * @return The position.
     */
    public float posX() {
        return x;
    }

    /**
     * The mouse position along y, for a mouse position event.
     *
     * @return The position.
     */
    public float posY() {
        return y;
    }

    /**
     * The horizontal wheel amount, for a mouse wheel event.
     *
     * @return The amount.
     */
    public float wheelX() {
        return x;
    }

    /**
     * The vertical wheel amount, for a mouse wheel event.
     *
     * @return The amount.
     */
    public float wheelY() {
        return y;
    }

    /**
     * The analog value, for a key event.
     *
     * @return The value, from 0 to 1.
     */
    public float analogValue() {
        return x;
    }

    /**
     * What kind of mouse sent a mouse event.
     *
     * @return The mouse source.
     */
    public MouseSource mouseSource() {
        return mouseSource;
    }

    /**
     * The button, for a mouse button event.
     *
     * @return The button.
     */
    public com.ikalagaming.graphics.gui.enums.MouseButton button() {
        return button;
    }

    /**
     * The key, for a key event.
     *
     * @return The key.
     */
    public Key key() {
        return key;
    }

    /**
     * Whether a button or key went down, for button and key events.
     *
     * @return True if it went down.
     */
    public boolean down() {
        return down;
    }

    /**
     * Whether the app gained focus, for a focus event.
     *
     * @return True if focused.
     */
    public boolean focused() {
        return down;
    }

    /**
     * The typed character, for a text event: a UTF-16 char, so a code point outside the basic plane
     * comes as two events, one per surrogate.
     *
     * @return The character.
     */
    public char character() {
        return character;
    }

    /**
     * The hovered viewport, for a mouse viewport event.
     *
     * @return The viewport ID.
     */
    public int viewportID() {
        return viewportID;
    }

    /**
     * Set a mouse position or wheel amount.
     *
     * @param x The x value.
     * @param y The y value.
     * @param mouseSource What kind of mouse sent it.
     * @return This.
     */
    public GuiInputEvent mouse(float x, float y, MouseSource mouseSource) {
        this.x = x;
        this.y = y;
        this.mouseSource = mouseSource;
        return this;
    }

    /**
     * Set a mouse button change.
     *
     * @param button The button.
     * @param down Whether it went down.
     * @param mouseSource What kind of mouse sent it.
     * @return This.
     */
    public GuiInputEvent mouseButton(
            com.ikalagaming.graphics.gui.enums.MouseButton button,
            boolean down,
            MouseSource mouseSource) {
        this.button = button;
        this.down = down;
        this.mouseSource = mouseSource;
        return this;
    }

    /**
     * Set a key change.
     *
     * @param key The key.
     * @param down Whether it went down.
     * @param analogValue The analog value, from 0 to 1.
     * @return This.
     */
    public GuiInputEvent keyPress(Key key, boolean down, float analogValue) {
        this.key = key;
        this.down = down;
        x = analogValue;
        return this;
    }

    /**
     * Set a typed character.
     *
     * @param character The UTF-16 character.
     * @return This.
     */
    public GuiInputEvent text(char character) {
        this.character = character;
        return this;
    }

    /**
     * Set a focus change.
     *
     * @param focused Whether the app gained focus.
     * @return This.
     */
    public GuiInputEvent focus(boolean focused) {
        down = focused;
        return this;
    }

    /**
     * Set the hovered viewport.
     *
     * @param viewportID The viewport ID.
     * @return This.
     */
    public GuiInputEvent viewport(int viewportID) {
        this.viewportID = viewportID;
        return this;
    }
}
