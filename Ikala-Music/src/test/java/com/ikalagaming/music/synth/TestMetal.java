package com.ikalagaming.music.synth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.Random;

/** Tests cymbals and the guitar amplifier, whose faults are easy to hear and hard to see. */
class TestMetal {
    private static final int SECOND = Synth.SAMPLE_RATE;

    private static double loudness(float[] samples, int from, int count) {
        double sum = 0;
        for (int i = from; i < from + count; ++i) {
            sum += samples[i] * samples[i];
        }
        return Math.sqrt(sum / count);
    }

    /** How much of a sound is one steady tone, from 0 to 1. */
    private static double share(float[] samples, double hertz) {
        double sine = 0;
        double cosine = 0;
        for (int i = 0; i < samples.length; ++i) {
            final double turn = 2 * Math.PI * hertz * i / SECOND;
            sine += samples[i] * Math.sin(turn);
            cosine += samples[i] * Math.cos(turn);
        }
        final double power = 2 * (sine * sine + cosine * cosine) / samples.length;
        final double all = loudness(samples, 0, samples.length);
        return power / (all * all * samples.length);
    }

    /** No tone sticks out, which would sound like a buzzer, and the ring dies away. */
    @Test
    void ringsWithoutATune() {
        final Metal metal = new Metal(1, 400, 8000, 1, new Random(2));
        final float[] samples = new float[SECOND];
        for (int i = 0; i < samples.length; ++i) {
            samples[i] = metal.next();
        }
        for (double hertz = 300; hertz < 9000; hertz += 2) {
            assertTrue(share(samples, hertz) < 0.25, "A tone sticks out at " + hertz);
        }
        assertTrue(loudness(samples, 0, 4800) > 10 * loudness(samples, 43_200, 4800));
    }

    /** Playing softly through the amplifier stays softer, instead of being squashed level. */
    @Test
    void keepsPlayingDynamics() {
        final double soft = throughAmp(0.1f);
        final double hard = throughAmp(0.4f);

        assertTrue(hard > 2 * soft, "Hard " + hard + " and soft " + soft);
        assertTrue(hard < 4 * soft, "Hard playing should growl, not only get louder");
        assertEquals(0, throughAmp(0), 1e-6);
    }

    private static double throughAmp(float level) {
        final float[] samples = new float[SECOND / 2];
        for (int i = 0; i < samples.length; ++i) {
            samples[i] = level * (float) Math.sin(2 * Math.PI * 220 * i / SECOND);
        }
        new Amp().render(samples, samples.length, 5);
        return loudness(samples, SECOND / 4, SECOND / 4);
    }
}
