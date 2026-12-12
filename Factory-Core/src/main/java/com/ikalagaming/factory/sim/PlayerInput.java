package com.ikalagaming.factory.sim;

import com.ikalagaming.factory.inventory.Hotbars;

/**
 * What a player did in one command frame: which buttons were held, and where they looked. This is
 * all the server takes from a client; everything else comes from the simulation.
 *
 * @param buttons The buttons held, from the constants here.
 * @param yaw The turn about the vertical axis, a 16-bit angle (see {@link Angle}).
 * @param pitch The tilt up or down, a 16-bit angle from -{@link Angle#QUARTER} to {@link
 *     Angle#QUARTER}.
 * @param slot The selected hotbar slot, numbered across every hotbar, which {@link #PLACE} places
 *     from.
 */
public record PlayerInput(int buttons, int yaw, int pitch, int slot) {

    /** Move forward. */
    public static final int FORWARD = 1;

    /** Move back. */
    public static final int BACK = 1 << 1;

    /** Move left. */
    public static final int LEFT = 1 << 2;

    /** Move right. */
    public static final int RIGHT = 1 << 3;

    /** Jump, or rise when flying. */
    public static final int UP = 1 << 4;

    /** Sneak, or sink when flying. */
    public static final int DOWN = 1 << 5;

    /** Move faster. */
    public static final int SPRINT = 1 << 6;

    /**
     * Fly instead of walking. The client holds this for as long as the player has flight toggled
     * on, so a lost input can't drop them out of the air.
     */
    public static final int FLY = 1 << 7;

    /**
     * Place a block from the selected hotbar slot. Unlike the other buttons this is a press, held
     * only in the frames where a place happens: the client sets it when the button goes down and
     * again every {@code Placing.REPEAT_FRAMES} while it stays down, and the server doesn't repeat
     * it into frames whose input was lost.
     */
    public static final int PLACE = 1 << 8;

    /**
     * Use what is held on what is aimed at; for now, break the block aimed at, over time while it
     * stays held.
     */
    public static final int USE = 1 << 9;

    /**
     * Throw the selected hotbar slot's item: one, or with {@link #DROP_ALL}, every one held. A
     * press, set only in the frame it happens.
     */
    public static final int DROP = 1 << 10;

    /** With {@link #DROP}, throw every one held instead of one. */
    public static final int DROP_ALL = 1 << 11;

    /**
     * Use the body's special move, for creatures that have one: on the ground a leaper leaps, and
     * in the air a leaper steers its leap and a glider glides. Held, like the movement keys.
     */
    public static final int ABILITY = 1 << 12;

    /** Every button there is. */
    public static final int ALL_BUTTONS = (1 << 13) - 1;

    /** Buttons that are presses rather than held, which a lost input mustn't repeat. */
    public static final int PRESSES = PLACE | DROP | DROP_ALL;

    /** How many hotbar slots there are to select, across every hotbar. */
    public static final int SLOTS = Hotbars.TOTAL;

    /** Nothing held, looking straight ahead along yaw 0. */
    public static final PlayerInput NONE = new PlayerInput(0, 0, 0);

    /**
     * An input with the first hotbar slot selected.
     *
     * @param buttons The buttons held.
     * @param yaw The yaw.
     * @param pitch The pitch.
     */
    public PlayerInput(int buttons, int yaw, int pitch) {
        this(buttons, yaw, pitch, 0);
    }

    /**
     * Whether a button is held.
     *
     * @param button The button.
     * @return True if it is.
     */
    public boolean held(int button) {
        return (buttons & button) != 0;
    }

    /**
     * This input with anything out of range brought in: unknown buttons dropped, the yaw wrapped,
     * the pitch clamped and a slot that doesn't exist made the first. The server does this to
     * everything a client sends.
     *
     * @return An input in range, this one if it already was.
     */
    public PlayerInput sanitized() {
        final int cleanButtons = buttons & ALL_BUTTONS;
        final int cleanYaw = Angle.wrap(yaw);
        final int cleanPitch = Math.clamp(pitch, -Angle.QUARTER, Angle.QUARTER);
        final int cleanSlot = slot >= 0 && slot < SLOTS ? slot : 0;
        if (cleanButtons == buttons
                && cleanYaw == yaw
                && cleanPitch == pitch
                && cleanSlot == slot) {
            return this;
        }
        return new PlayerInput(cleanButtons, cleanYaw, cleanPitch, cleanSlot);
    }

    /**
     * This input with the presses let go, for a frame whose own input never came.
     *
     * @return The input, this one if it has no presses.
     */
    public PlayerInput withoutPresses() {
        return (buttons & PRESSES) == 0
                ? this
                : new PlayerInput(buttons & ~PRESSES, yaw, pitch, slot);
    }
}
