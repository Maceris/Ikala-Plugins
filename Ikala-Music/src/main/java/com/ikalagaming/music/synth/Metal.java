package com.ikalagaming.music.synth;

import java.util.Random;

/**
 * A struck cymbal's ring. A thin plate has a great many tones, spread evenly and in tune with
 * nothing, and the high ones die first. A few loud tones instead sound like a buzzer.
 */
final class Metal {
    /** How many tones ring. */
    private static final int TONES = 90;

    /** How much sooner the highest tone dies than the lowest. */
    private static final double SOONER = 3;

    private final double[] now = new double[TONES];
    private final double[] before = new double[TONES];
    private final double[] turn = new double[TONES];
    private final double[] keep = new double[TONES];

    /**
     * Strike a cymbal.
     *
     * @param cymbal Which cymbal, since each keeps its own tones from hit to hit.
     * @param low Its lowest tone, in hertz.
     * @param high Its highest tone, in hertz.
     * @param decay Seconds the lowest tone takes to all but vanish.
     * @param strike Where the stick lands, which changes how loud each tone is.
     */
    Metal(long cymbal, double low, double high, double decay, Random strike) {
        final Random made = new Random(cymbal);
        final double loud = Math.sqrt(2.0 / TONES);
        for (int i = 0; i < TONES; ++i) {
            final double up = (i + made.nextDouble()) / TONES;
            final double step = 2 * Math.PI * (low + (high - low) * up) / Synth.SAMPLE_RATE;
            final double fade = Voice.fade(decay / (1 + (SOONER - 1) * up));
            final double level = loud * (0.4 + 1.2 * strike.nextDouble()) * (1 - 0.5 * up);
            final double phase = 2 * Math.PI * strike.nextDouble();
            now[i] = level * Math.sin(phase);
            before[i] = level * Math.sin(phase - step) / fade;
            turn[i] = 2 * fade * Math.cos(step);
            keep[i] = fade * fade;
        }
    }

    /**
     * The next sample.
     *
     * @return All the tones together.
     */
    float next() {
        double sum = 0;
        for (int i = 0; i < TONES; ++i) {
            sum += now[i];
            final double next = turn[i] * now[i] - keep[i] * before[i];
            before[i] = now[i];
            now[i] = next;
        }
        return (float) sum;
    }
}
