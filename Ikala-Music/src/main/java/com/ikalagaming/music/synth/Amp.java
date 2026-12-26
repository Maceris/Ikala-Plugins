package com.ikalagaming.music.synth;

/**
 * A guitar amplifier and its speaker. The whole chord goes through together, because the growl of a
 * distorted chord comes from its notes bending each other, and the speaker takes off the fizz.
 */
final class Amp {
    /** Below this the strings are thinned before distorting, or chords turn to mud, in hertz. */
    private static final double TIGHTEN = 140;

    /** How lopsided the distortion is, which adds warmth. */
    private static final float LEAN = 0.18f;

    /** How loud it comes out. */
    private static final float OUT = 0.36f;

    /** Steps between samples, since distortion makes notes too high for the usual rate. */
    private static final int FINER = 4;

    private static final float TIGHT =
            (float) (1 - Math.exp(-2 * Math.PI * TIGHTEN / Synth.SAMPLE_RATE));

    private float thinned;
    private float before;

    /** The speaker: no deep bass, less box, some bite, and little above it. */
    private final Filter[] speaker = {
        Filter.highPass(90, 0.8),
        Filter.bell(450, 0.8, -3),
        Filter.bell(2400, 1, 3),
        Filter.lowPass(3900, 0.6),
        Filter.lowPass(4600, 1)
    };

    /**
     * Run audio through it. Pushed gently, soft notes stay clean and only hard ones growl.
     *
     * @param samples One side, replaced with the result.
     * @param frames How many frames.
     * @param drive How hard it is pushed.
     */
    void render(float[] samples, int frames, float drive) {
        // Quieter amps are turned up to match, so drive changes the sound and not the loudness
        final float out = OUT * (1 + 1.6f / drive);
        for (int i = 0; i < frames; ++i) {
            thinned += (samples[i] - thinned) * TIGHT;
            final float in = (samples[i] - thinned * 0.7f) * drive;
            float bent = 0;
            for (int step = 1; step <= FINER; ++step) {
                bent += bend(before + (in - before) * step / FINER);
            }
            before = in;
            double sample = bent / FINER;
            for (Filter filter : speaker) {
                sample = filter.next(sample);
            }
            samples[i] = (float) sample * out;
        }
    }

    private static float bend(float in) {
        return (float) (Math.tanh(in + LEAN) - Math.tanh(LEAN));
    }
}
