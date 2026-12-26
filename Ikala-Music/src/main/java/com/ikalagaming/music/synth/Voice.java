package com.ikalagaming.music.synth;

/** One sounding note. */
abstract class Voice {
    /** Frames in a second. */
    static final float RATE = Synth.SAMPLE_RATE;

    /** A full turn, in radians. */
    static final double TURN = 2 * Math.PI;

    /** Quieter than this is over. */
    static final float SILENT = 1e-4f;

    /** Seconds a voice cut off early takes to fade, so it doesn't click. */
    private static final float CHOKE = 0.02f;

    /** Loudness left while being cut off, from 1. */
    private float choke = 1;

    /** Whether it is being cut off. */
    private boolean choking;

    /**
     * Add the next audio to a mix.
     *
     * @param left The left side.
     * @param right The right side.
     * @param frames How many frames.
     * @return Whether there is more to come.
     */
    abstract boolean render(float[] left, float[] right, int frames);

    /** End it now, quickly. */
    void choke() {
        choking = true;
    }

    /** The loudness of the next frame from being cut off, 1 unless it is. */
    final float choked() {
        if (choking) {
            choke = Math.max(0, choke - 1 / (CHOKE * RATE));
        }
        return choke;
    }

    /** Whether it was cut off and has faded. */
    final boolean gone() {
        return choke <= 0;
    }

    /**
     * How much is left each frame of something that fades.
     *
     * @param seconds The time to fall to a thousandth.
     * @return The factor.
     */
    static float fade(double seconds) {
        return (float) Math.pow(0.001, 1 / (Math.max(0.001, seconds) * RATE));
    }

    /**
     * A pitch's frequency.
     *
     * @param pitch The pitch, where 69 is the A at 440 hertz.
     * @return Hertz.
     */
    static double hertz(double pitch) {
        return 440 * Math.pow(2, (pitch - 69) / 12);
    }

    /** The rise, fall and end of a held note's loudness. */
    static final class Envelope {
        private final float attackStep;
        private final float decay;
        private final float sustain;
        private final float release;
        private int left;
        private float level;
        private boolean rising = true;

        /**
         * Start a note.
         *
         * @param patch The instrument.
         * @param seconds How long it is held.
         */
        Envelope(Patch patch, double seconds) {
            this(patch, seconds, 1);
        }

        /**
         * Start a note.
         *
         * @param patch The instrument.
         * @param seconds How long it is held.
         * @param slower What to multiply the time it takes to speak by.
         */
        Envelope(Patch patch, double seconds, double slower) {
            final double attack = Math.max(0.001, patch.number("attack", 0.005) * slower);
            attackStep = (float) (1 / (attack * RATE));
            decay = fade(patch.number("decay", 0.5));
            sustain = (float) patch.number("sustain", 0.7);
            release = fade(patch.number("release", 0.2));
            left = (int) (seconds * RATE);
        }

        /** The next frame's loudness. */
        float next() {
            if (left > 0) {
                --left;
                if (rising) {
                    level += attackStep;
                    if (level >= 1) {
                        level = 1;
                        rising = false;
                    }
                } else {
                    level = sustain + (level - sustain) * decay;
                }
            } else {
                level *= release;
            }
            return level;
        }

        /** Whether it has faded away. */
        boolean over() {
            return !rising && level < SILENT || left <= 0 && level < SILENT;
        }
    }
}
