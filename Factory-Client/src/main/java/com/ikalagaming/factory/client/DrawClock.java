package com.ikalagaming.factory.client;

/**
 * The time things the server moves are drawn at: a little in the past, so there is a place sent for
 * after it to move toward. It trails the newest update by {@link #DELAY_FRAMES}, measured against
 * the client's own frames so it moves smoothly even when updates arrive in bunches, and never goes
 * back.
 */
final class DrawClock {

    /** How many frames behind the newest update things are drawn. */
    static final double DELAY_FRAMES = 2;

    /** How quickly the measured lead follows new measurements. */
    private static final double LEAD_SMOOTHING = 0.05;

    /** A jump in the lead bigger than this many frames is taken at once. */
    private static final double LEAD_RESET_FRAMES = 8;

    /** How far the client's frames run ahead of the server's updates, or NaN before any. */
    private double lead = Double.NaN;

    /** The time last drawn. */
    private double drawn = Double.NEGATIVE_INFINITY;

    /**
     * Measure how far ahead the client runs, when an update arrives.
     *
     * @param frame The update's frame.
     * @param clientFrame The client's frame when it arrived.
     */
    void onUpdate(long frame, long clientFrame) {
        final double measured = (double) clientFrame - frame;
        if (Double.isNaN(lead) || Math.abs(measured - lead) > LEAD_RESET_FRAMES) {
            lead = measured;
        } else {
            lead += (measured - lead) * LEAD_SMOOTHING;
        }
    }

    /**
     * Whether any update has arrived, without which there is no time to draw at.
     *
     * @return True once one has.
     */
    boolean isKnown() {
        return !Double.isNaN(lead);
    }

    /**
     * Move on to the time to draw at.
     *
     * @param clientFrame The client's frame being drawn, with how far into the next one it is.
     * @return The time, in the server's frames.
     */
    double advance(double clientFrame) {
        drawn = Math.max(drawn, clientFrame - lead - DELAY_FRAMES);
        return drawn;
    }

    /** Start over, as when leaving the world. */
    void reset() {
        lead = Double.NaN;
        drawn = Double.NEGATIVE_INFINITY;
    }
}
