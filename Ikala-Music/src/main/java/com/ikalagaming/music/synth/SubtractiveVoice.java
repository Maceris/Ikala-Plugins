package com.ikalagaming.music.synth;

/** Two detuned waves, one a side, through a low-pass filter that opens and closes. */
final class SubtractiveVoice extends Voice {
    /** Frames between filter changes, which are slow to work out. */
    private static final int FILTER_EVERY = 16;

    /** How fast vibrato shakes, in hertz. */
    private static final double VIBRATO_RATE = 5.2;

    /** Seconds before vibrato is at full strength. */
    private static final double VIBRATO_IN = 0.5;

    /** Middle C's frequency, where filters track from. */
    private static final double MIDDLE = 261.6;

    /** Cents in an octave. */
    private static final double CENTS = 1200;

    /** The shapes of wave there are. */
    private enum Wave {
        SAW,
        SINE,
        TRIANGLE,
        SQUARE;

        /** The shape an instrument asks for, a saw if there is none by that name. */
        static Wave named(String name) {
            return switch (name) {
                case "sine" -> SINE;
                case "triangle" -> TRIANGLE;
                case "square" -> SQUARE;
                default -> SAW;
            };
        }
    }

    private final Wave wave;
    private final Envelope envelope;
    private final double[] phase = new double[3];
    private final double[] step = new double[3];
    private final float subLevel;
    private final float noise;
    private final double cutoff;
    private final double damping;
    private final double sweep;
    private final float sweepFade;
    private double swept = 1;
    private final float drive;
    private final double vibrato;
    private final double wobble;
    private final double wobbleStep;
    private double wobblePhase;
    private final float loud;
    private long frame;
    private double bend = 1;
    private int noiseState = 0x1234567;
    // Filter state for each side
    private final float[] first = new float[2];
    private final float[] second = new float[2];
    private float g;
    private float a1;
    private float a2;
    private float a3;

    /**
     * Start a note.
     *
     * @param patch The instrument.
     * @param pitch The pitch.
     * @param seconds How long it is held.
     * @param velocity How hard it is played.
     * @param bright How bright the music is, 1 being as the instrument is.
     * @param bpm The tempo, for wobbles.
     */
    SubtractiveVoice(
            Patch patch, double pitch, double seconds, double velocity, double bright, double bpm) {
        wave = Wave.named(patch.text("wave", ""));
        envelope = new Envelope(patch, seconds);
        final double hertz = hertz(pitch);
        final double detune = Math.pow(2, patch.number("detune", 0) / CENTS);
        step[0] = hertz * detune / RATE;
        step[1] = hertz / detune / RATE;
        step[2] = hertz / 2 / RATE;
        // Start apart, or the two waves cancel and swell together on every note
        phase[1] = detune == 1 ? 0 : 0.37;
        subLevel = (float) patch.number("sub", 0);
        noise = (float) patch.number("noise", 0);
        final double track = Math.pow(hertz / MIDDLE, patch.number("track", 0.5));
        cutoff = patch.number("cutoff", 1500) * track * bright * (0.75 + 0.35 * velocity);
        damping = 1 / Math.max(0.5, patch.number("resonance", 0.7));
        sweep = patch.number("sweep", 0);
        sweepFade = fade(patch.number("sweepTime", 0.3) * 3);
        drive = (float) patch.number("drive", 0);
        vibrato = patch.number("vibrato", 0) / CENTS;
        wobble = patch.number("wobble", 0);
        wobbleStep = patch.number("wobbleRate", 1) * bpm / 60 / RATE;
        loud = (float) (velocity * velocity * 0.5);
    }

    @Override
    boolean render(float[] left, float[] right, int frames) {
        for (int i = 0; i < frames; ++i) {
            if (frame % FILTER_EVERY == 0) {
                tune();
            }
            ++frame;
            swept *= sweepFade;
            final float level = envelope.next() * loud * choked();
            float low = 0;
            if (subLevel > 0) {
                advance(2);
                low = (float) Math.sin(TURN * phase[2]) * subLevel;
            }
            if (noise > 0) {
                low += hiss() * noise;
            }
            advance(0);
            advance(1);
            left[i] += filter(0, shape(0) + low) * level;
            right[i] += filter(1, shape(1) + low) * level;
        }
        return !envelope.over() && !gone();
    }

    private void advance(int wave) {
        phase[wave] += step[wave] * bend;
        if (phase[wave] >= 1) {
            phase[wave] -= 1;
        }
    }

    private float shape(int side) {
        final double at = phase[side];
        final double by = step[side] * bend;
        return (float)
                switch (wave) {
                    case SINE -> Math.sin(TURN * at);
                    case TRIANGLE -> 4 * Math.abs(at - 0.5) - 1;
                    case SQUARE ->
                            ((at < 0.5 ? 1 : -1) + smooth(at, by) - smooth((at + 0.5) % 1, by))
                                    * 0.7;
                    case SAW -> 2 * at - 1 - smooth(at, by);
                };
    }

    /** Rounds off a wave's jump, which would otherwise add notes that aren't there. */
    static double smooth(double at, double by) {
        if (at < by) {
            final double t = at / by;
            return t + t - t * t - 1;
        }
        if (at > 1 - by) {
            final double t = (at - 1) / by;
            return t * t + t + t + 1;
        }
        return 0;
    }

    private float hiss() {
        noiseState ^= noiseState << 13;
        noiseState ^= noiseState >>> 17;
        noiseState ^= noiseState << 5;
        return noiseState / (float) Integer.MAX_VALUE;
    }

    /** Sets the filter and the vibrato for the next few frames. */
    private void tune() {
        final double seconds = frame / (double) RATE;
        if (vibrato > 0) {
            final double depth = vibrato * Math.min(1, seconds / VIBRATO_IN);
            bend = Math.pow(2, depth * Math.sin(TURN * VIBRATO_RATE * seconds));
        }
        double octaves = sweep * swept;
        if (wobble > 0) {
            octaves += wobble * (0.5 - 0.5 * Math.cos(TURN * wobblePhase));
            wobblePhase += wobbleStep * FILTER_EVERY;
        }
        final double hertz = Math.min(RATE * 0.42, Math.max(30, cutoff * Math.pow(2, octaves)));
        g = (float) Math.tan(Math.PI * hertz / RATE);
        a1 = (float) (1 / (1 + g * (g + damping)));
        a2 = g * a1;
        a3 = g * a2;
    }

    private float filter(int side, float in) {
        final float v3 = in - second[side];
        final float v1 = a1 * first[side] + a2 * v3;
        final float v2 = second[side] + a2 * first[side] + a3 * v3;
        first[side] = 2 * v1 - first[side];
        second[side] = 2 * v2 - second[side];
        return drive > 0 ? (float) Math.tanh(v2 * (1 + drive)) * 0.6f : v2;
    }
}
