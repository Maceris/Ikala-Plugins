package com.ikalagaming.factory.client;

import com.ikalagaming.factory.world.Placing;

/**
 * When holding the place button places: in the frame it goes down, then every {@link
 * Placing#REPEAT_FRAMES} while it stays down, and never closer together than that, so a quick
 * second click waits for the repeat. The server refuses anything faster. Main thread only.
 */
public final class PlacePresses {

    /** The frame of the last place. */
    private long last = Long.MIN_VALUE / 2;

    /**
     * Whether a frame places.
     *
     * @param held Whether the button is down for the frame.
     * @param frame The frame.
     * @return True if it places.
     */
    public boolean press(boolean held, long frame) {
        if (!held || frame - last < Placing.REPEAT_FRAMES) {
            return false;
        }
        last = frame;
        return true;
    }
}
