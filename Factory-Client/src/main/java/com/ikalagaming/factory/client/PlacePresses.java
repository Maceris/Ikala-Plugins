package com.ikalagaming.factory.client;

import com.ikalagaming.factory.sim.Frames;
import com.ikalagaming.factory.world.Placing;

/**
 * When the place button places: in the frame it goes down, then every {@link Placing#REPEAT_FRAMES}
 * while it stays down, and never closer together than that. The server refuses anything faster. A
 * click is remembered until it places, so one over before the next frame is sampled, or too soon
 * after the last, isn't lost.
 *
 * <p>The frames since the last place are counted as they are sampled, since their numbers jump when
 * the frame clock resyncs. The time counts too, since after a hitch many frames are sampled at
 * once, and a click would last long enough to repeat. Main thread only.
 */
public final class PlacePresses {

    /** The least time between places: a frame less than the repeat, as sampling isn't even. */
    private static final long GAP_NANOS = (Placing.REPEAT_FRAMES - 1) * Frames.FRAME_NANOS;

    /** Whether the button went down and hasn't placed for it yet. */
    private boolean clicked;

    /** Frames sampled since the last place, up to {@link Placing#REPEAT_FRAMES}. */
    private int frames = Placing.REPEAT_FRAMES;

    /** When the last place was; only means something while {@link #placed}. */
    private long placedNanos;

    /** Whether anything was placed yet. */
    private boolean placed;

    /** Note the button going down. */
    public void click() {
        clicked = true;
    }

    /** Forget a click that hasn't placed, as when a menu opens. */
    public void forget() {
        clicked = false;
    }

    /**
     * Whether a frame places. Call once for each frame sampled.
     *
     * @param held Whether the button is down for the frame.
     * @param now The time, from {@link System#nanoTime()}.
     * @return True if it places.
     */
    public boolean press(boolean held, long now) {
        frames = Math.min(frames + 1, Placing.REPEAT_FRAMES);
        if (!(held || clicked)
                || frames < Placing.REPEAT_FRAMES
                || (placed && now - placedNanos < GAP_NANOS)) {
            return false;
        }
        clicked = false;
        placed = true;
        placedNanos = now;
        frames = 0;
        return true;
    }
}
