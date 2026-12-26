package com.ikalagaming.music.synth;

/**
 * A piano's other strings. With the pedal down every string is free, and those that share an
 * overtone with what is played ring along quietly, which is what fills the space between notes.
 */
final class Ringing {
    /** The lowest pitch of the strings, one for each note of an octave. */
    private static final int LOWEST = 36;

    private static final int COUNT = 12;

    /** Seconds they ring. */
    private static final double RINGS = 2.4;

    /** How much duller they get each time around. */
    private static final float DULL = 0.35f;

    /** How much of what is played reaches them. */
    private static final float IN = 0.09f;

    private final float[][] strings = new float[COUNT][];
    private final int[] at = new int[COUNT];
    private final float[] low = new float[COUNT];
    private final float[] keep = new float[COUNT];

    /** Makes the strings, each still. */
    Ringing() {
        for (int i = 0; i < COUNT; ++i) {
            final double turn = Voice.RATE / Voice.hertz(LOWEST + i);
            // The dulling adds about half a frame of its own
            strings[i] = new float[(int) Math.round(turn - DULL)];
            keep[i] = (float) Math.pow(0.001, turn / (RINGS * Voice.RATE));
        }
    }

    /**
     * Ring along with some audio.
     *
     * @param left The left side, added to.
     * @param right The right side, added to.
     * @param frames How many frames.
     * @param amount How much, from 0 to 1.
     */
    void render(float[] left, float[] right, int frames, float amount) {
        for (int i = 0; i < frames; ++i) {
            final float in = (left[i] + right[i]) * IN;
            float l = 0;
            float r = 0;
            for (int string = 0; string < COUNT; ++string) {
                final float[] loop = strings[string];
                final int place = at[string];
                final float heard = loop[place];
                low[string] += (heard - low[string]) * (1 - DULL);
                loop[place] = in + low[string] * keep[string];
                at[string] = place + 1 == loop.length ? 0 : place + 1;
                // Low strings to the left, as the player sits
                final float side = string / (COUNT - 1f);
                l += heard * (1 - side * 0.7f);
                r += heard * (0.3f + side * 0.7f);
            }
            left[i] += l * amount;
            right[i] += r * amount;
        }
    }
}
