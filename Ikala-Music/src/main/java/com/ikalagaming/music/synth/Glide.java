package com.ikalagaming.music.synth;

/** How a note's pitch moves while it sounds: pulled up to pitch as it starts, then shaken. */
final class Glide {
    /** Frames between changes, which are slow to work out. */
    static final int EVERY = 16;

    /** Seconds a bend takes. */
    private static final double BENDING = 0.16;

    /** Seconds before a held note is shaken, and until it is shaken fully. */
    private static final double STEADY = 0.25;

    private static final double SHAKING = 0.5;

    /** Cents in an octave. */
    private static final double CENTS = 1200;

    private final double bend;
    private final double depth;
    private final double rate;
    private final double start;
    private final double uneven;
    private long frame;
    private double now = 1;

    /**
     * Start a note.
     *
     * @param bend How far below its pitch it starts, in semitones.
     * @param depth How far it is shaken each way, in cents.
     * @param rate How fast it is shaken, in hertz.
     * @param start Where in its turn the shaking starts, from 0 to 1.
     */
    Glide(double bend, double depth, double rate, double start) {
        this(bend, depth, rate, start, 0);
    }

    /**
     * Start a note.
     *
     * @param bend How far below its pitch it starts, in semitones.
     * @param depth How far it is shaken each way, in cents.
     * @param rate How fast it is shaken, in hertz.
     * @param start Where in its turn the shaking starts, from 0 to 1.
     * @param uneven How much the shaking comes and goes, as a hand's does, from 0 to 1.
     */
    Glide(double bend, double depth, double rate, double start, double uneven) {
        this.bend = bend;
        this.depth = depth;
        this.rate = rate;
        this.start = start;
        this.uneven = uneven;
    }

    /**
     * Move on by a frame.
     *
     * @return What to multiply the pitch's frequency by.
     */
    double next() {
        if (frame % EVERY == 0) {
            final double seconds = frame / (double) Voice.RATE;
            // Fast, then easing into the pitch
            final double left = Math.max(0, 1 - seconds / BENDING);
            final double shaken = Math.max(0, Math.min(1, (seconds - STEADY) / SHAKING));
            // Two slow waves that don't line up, so no two shakes match
            final double slow = Math.sin(Voice.TURN * (0.43 * seconds + 3 * start));
            final double slower = Math.sin(Voice.TURN * (0.29 * seconds + 7 * start));
            final double deep = depth * shaken * (1 - uneven * (0.5 + 0.5 * slow));
            final double turn = rate * seconds + start + 0.35 * uneven * slower;
            final double cents = -bend * 100 * left * left + deep * Math.sin(Voice.TURN * turn);
            now = Math.pow(2, cents / CENTS);
        }
        ++frame;
        return now;
    }

    /**
     * Whether it does anything.
     *
     * @return True if the pitch moves.
     */
    boolean moves() {
        return bend != 0 || depth != 0;
    }
}
