package com.ikalagaming.graphics.input;

import com.ikalagaming.graphics.gui.enums.Key;

import lombok.NonNull;

import java.util.Locale;

/**
 * A key or mouse button, with the modifiers that must be held with it. A binding with no modifiers
 * matches whatever modifiers are held, so sprinting with Ctrl doesn't stop W from walking.
 *
 * <p>The mouse wheel binds by direction, each its own binding like a key: {@code "wheel_up"} and
 * {@code "wheel_down"}, which are {@link Key#MOUSE_WHEEL_Y} with a {@code wheel} of 1 or -1. Each
 * notch the wheel turns is a press.
 *
 * <p>Written as text like {@code "w"}, {@code "f3"}, {@code "mouse_right"}, {@code "wheel_up"} or
 * {@code "ctrl+shift+f3"}: the {@link Key} name in lower case, after any of {@code ctrl+}, {@code
 * shift+} and {@code alt+}. {@code "none"} is unbound.
 *
 * @param key The key, or {@link Key#NONE} for unbound.
 * @param ctrl Whether Ctrl must be held.
 * @param shift Whether Shift must be held.
 * @param alt Whether Alt must be held.
 * @param wheel For the wheel, which way it turns: 1 up, -1 down; 0 for every other key.
 */
public record KeyBinding(@NonNull Key key, boolean ctrl, boolean shift, boolean alt, int wheel) {

    /** Bound to nothing. */
    public static final KeyBinding NONE = new KeyBinding(Key.NONE, false, false, false);

    /** The text for {@link #NONE}. */
    public static final String NONE_TEXT = "none";

    private static final String CTRL = "ctrl";
    private static final String SHIFT = "shift";
    private static final String ALT = "alt";
    private static final String SEPARATOR = "+";

    /** The text of turning the wheel up. */
    public static final String WHEEL_UP_TEXT = "wheel_up";

    /** The text of turning the wheel down. */
    public static final String WHEEL_DOWN_TEXT = "wheel_down";

    /**
     * Check the key is one that can be bound.
     *
     * @param key The key.
     * @param ctrl Whether Ctrl must be held.
     * @param shift Whether Shift must be held.
     * @param alt Whether Alt must be held.
     * @param wheel For the wheel, 1 up or -1 down; 0 otherwise.
     * @throws IllegalArgumentException If the key is a merged modifier key or a gamepad key, if an
     *     unbound binding has modifiers, or if a wheel direction isn't 1 or -1 on {@link
     *     Key#MOUSE_WHEEL_Y}.
     */
    public KeyBinding {
        if (key.isModKey() || key.isGamepadKey()) {
            throw new IllegalArgumentException(key + " can't be bound");
        }
        if (key == Key.NONE && (ctrl || shift || alt)) {
            throw new IllegalArgumentException("An unbound binding has no modifiers");
        }
        if (wheel < -1 || wheel > 1 || (wheel != 0) != (key == Key.MOUSE_WHEEL_Y)) {
            throw new IllegalArgumentException(
                    "The wheel binds as up or down on " + Key.MOUSE_WHEEL_Y + ", not " + key);
        }
    }

    /**
     * A key, not the wheel.
     *
     * @param key The key.
     * @param ctrl Whether Ctrl must be held.
     * @param shift Whether Shift must be held.
     * @param alt Whether Alt must be held.
     */
    public KeyBinding(@NonNull Key key, boolean ctrl, boolean shift, boolean alt) {
        this(key, ctrl, shift, alt, 0);
    }

    /**
     * Turning the wheel one way.
     *
     * @param direction 1 for up, -1 for down.
     * @param ctrl Whether Ctrl must be held.
     * @param shift Whether Shift must be held.
     * @param alt Whether Alt must be held.
     * @return The binding.
     */
    public static KeyBinding wheel(int direction, boolean ctrl, boolean shift, boolean alt) {
        return new KeyBinding(Key.MOUSE_WHEEL_Y, ctrl, shift, alt, direction);
    }

    /**
     * A key with no modifiers.
     *
     * @param key The key.
     * @return The binding.
     */
    public static KeyBinding of(@NonNull Key key) {
        return new KeyBinding(key, false, false, false);
    }

    /**
     * Read a binding from its text.
     *
     * @param text The text, like {@code "ctrl+f3"}, in any case.
     * @return The binding.
     * @throws IllegalArgumentException If the text names no key, or a modifier twice.
     */
    public static KeyBinding parse(@NonNull String text) {
        final String[] parts = text.trim().toLowerCase(Locale.ROOT).split("\\+");
        boolean ctrl = false;
        boolean shift = false;
        boolean alt = false;
        for (int i = 0; i < parts.length - 1; ++i) {
            final String part = parts[i].trim();
            final boolean seen =
                    switch (part) {
                        case CTRL -> ctrl;
                        case SHIFT -> shift;
                        case ALT -> alt;
                        default ->
                                throw new IllegalArgumentException(
                                        "Unknown modifier " + part + " in " + text);
                    };
            if (seen) {
                throw new IllegalArgumentException("Modifier " + part + " twice in " + text);
            }
            ctrl |= CTRL.equals(part);
            shift |= SHIFT.equals(part);
            alt |= ALT.equals(part);
        }
        final String keyName = parts[parts.length - 1].trim();
        if (NONE_TEXT.equals(keyName)) {
            return new KeyBinding(Key.NONE, ctrl, shift, alt);
        }
        if (WHEEL_UP_TEXT.equals(keyName) || WHEEL_DOWN_TEXT.equals(keyName)) {
            return wheel(WHEEL_UP_TEXT.equals(keyName) ? 1 : -1, ctrl, shift, alt);
        }
        final Key key;
        try {
            key = Key.valueOf(keyName.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown key " + keyName + " in " + text, e);
        }
        return new KeyBinding(key, ctrl, shift, alt);
    }

    /**
     * Whether this is bound to nothing.
     *
     * @return True if unbound.
     */
    public boolean isNone() {
        return key == Key.NONE;
    }

    /**
     * How many modifiers this needs.
     *
     * @return From 0 to 3.
     */
    public int modifierCount() {
        return (ctrl ? 1 : 0) + (shift ? 1 : 0) + (alt ? 1 : 0);
    }

    /**
     * Whether this binding is held in a key state.
     *
     * @param state The keys held.
     * @return True if the key and every modifier this needs are down.
     */
    public boolean isHeld(@NonNull KeyState state) {
        return !isNone()
                && (wheel == 0 ? state.isDown(key) : state.wheel() == wheel)
                && (!ctrl || state.isDown(Key.MOD_CTRL))
                && (!shift || state.isDown(Key.MOD_SHIFT))
                && (!alt || state.isDown(Key.MOD_ALT));
    }

    /**
     * The binding as text to show a player, like {@code "Ctrl+F3"} or {@code "Mouse Right"}.
     *
     * @return The text, or blank when unbound.
     */
    public String displayName() {
        if (isNone()) {
            return "";
        }
        final StringBuilder text = new StringBuilder();
        if (ctrl) {
            text.append("Ctrl+");
        }
        if (shift) {
            text.append("Shift+");
        }
        if (alt) {
            text.append("Alt+");
        }
        final String[] words = keyText().split("_");
        for (int i = 0; i < words.length; ++i) {
            if (i > 0) {
                text.append(' ');
            }
            text.append(Character.toUpperCase(words[i].charAt(0))).append(words[i].substring(1));
        }
        return text.toString();
    }

    /**
     * The binding as text that {@link #parse} reads back.
     *
     * @return The text.
     */
    @Override
    public String toString() {
        if (isNone()) {
            return NONE_TEXT;
        }
        final StringBuilder text = new StringBuilder();
        if (ctrl) {
            text.append(CTRL).append(SEPARATOR);
        }
        if (shift) {
            text.append(SHIFT).append(SEPARATOR);
        }
        if (alt) {
            text.append(ALT).append(SEPARATOR);
        }
        return text.append(keyText()).toString();
    }

    /**
     * The key's part of the text, without modifiers.
     *
     * @return The key's name in lower case, or the wheel's direction.
     */
    private String keyText() {
        if (wheel != 0) {
            return wheel > 0 ? WHEEL_UP_TEXT : WHEEL_DOWN_TEXT;
        }
        return key.name().toLowerCase(Locale.ROOT);
    }
}
