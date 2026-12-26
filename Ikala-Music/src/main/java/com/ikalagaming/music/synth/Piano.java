package com.ikalagaming.music.synth;

import java.util.Arrays;
import java.util.Random;

/**
 * A piano note: strings struck by a felt hammer, with the overtones of a real one. Each overtone
 * comes from two or three strings that aren't quite in tune, so each one fades, wavers and sings on
 * in its own way. Listeners call that warmth, and without it a piano sounds like a toy.
 */
final class Piano extends Voice {
    /** The highest overtone worked out, in hertz. */
    private static final double HIGHEST = 9000;

    /** Overtones past this have one string, since nobody could tell. */
    private static final int WARM = 16;

    /** Tones each overtone has: a loud string, one that beats against it, and one that sings on. */
    private static final int STRINGS = 3;

    /** How loud it comes out. */
    private static final double LEVEL = 0.34;

    /** The pitch above which notes get quieter, as short strings hold less, and by how much. */
    private static final double SHORTER = 62;

    private static final double QUIETER = 0.12;

    /** How quiet a tone is once it is no longer worked out. */
    private static final double INAUDIBLE = 2e-5;

    /** Pitches at which how strings behave was measured, and what it was. */
    private static final double[] MEASURED = {21, 31, 43, 55, 67, 79, 91, 108};

    /** How stiff the strings are, which puts their overtones sharp. */
    private static final double[] STIFF = {
        0.000_53, 0.000_28, 0.000_15, 0.000_16, 0.0004, 0.0009, 0.0025, 0.009
    };

    /** How fast the loud strings die, each second. */
    private static final double[] DIES = {0.35, 0.45, 0.8, 1.3, 1.9, 4.5, 9, 14};

    /** How much of that speed the string that sings on has. */
    private static final double[] SLOWLY = {0.22, 0.22, 0.22, 0.22, 0.2, 0.16, 0.13, 0.13};

    /** How loud that string is, at least. High notes fall quickly to it, then hang on. */
    private static final double[] SINGS = {0.1, 0.1, 0.1, 0.1, 0.12, 0.17, 0.2, 0.2};

    /** How hard the knock is at each pitch. A high note is mostly hammer and wood at first. */
    private static final double[] KNOCKS = {0.02, 0.02, 0.03, 0.06, 0.25, 1.3, 2.6, 3};

    /** How much faster an overtone at 1000 hertz dies. */
    private static final double DIES_HIGHER = 0.7;

    /** Seconds the hammer stays on the string. */
    private static final double[] TOUCH = {
        0.005, 0.0045, 0.004, 0.0033, 0.0025, 0.0018, 0.0013, 0.001
    };

    private int tones;
    private final double[] now;
    private final double[] before;
    private final double[] turn;
    private final double[] keep;
    private final double[] sideLeft;
    private final double[] sideRight;
    private final double[] sumLeft = new double[Synth.BLOCK];
    private final double[] sumRight = new double[Synth.BLOCK];
    private final float toLeft;
    private final float toRight;
    private final float damper;
    private final double touch;
    private float level = 1;
    private int left;
    private int frame;
    private float peak = 1;
    private final Filter wood = Filter.lowPass(190, 0.9);
    private final Filter felt = Filter.lowPass(900, 0.8);
    private final Filter shell = Filter.highPass(280, 0.7);
    private double thump;
    private double knock;
    private final double thumpFade = fade(0.35);
    private final double knockFade = fade(0.2);
    private final Random random;

    /**
     * Strike a note.
     *
     * @param patch The instrument.
     * @param pitch The pitch.
     * @param seconds How long it is held.
     * @param velocity How hard it is struck.
     * @param bright How bright the music is.
     */
    Piano(Patch patch, double pitch, double seconds, double velocity, double bright) {
        final double hertz = hertz(pitch);
        final double stiff = measured(pitch, STIFF);
        final double slowly = measured(pitch, SLOWLY);
        final double lasts = patch.number("decay", 1);
        // The same every time a key is struck, but different for each key
        random = new Random(Double.doubleToLongBits(pitch) * 31);
        final double[] levels = Spectrum.named("piano").levels(pitch);
        int count = 1;
        while (count < levels.length && overtone(hertz, count + 1, stiff) < HIGHEST) {
            ++count;
        }
        final int most = Math.min(count, WARM) * STRINGS + Math.max(0, count - WARM);
        now = new double[most];
        before = new double[most];
        turn = new double[most];
        keep = new double[most];
        sideLeft = new double[most];
        sideRight = new double[most];
        // Hard strikes and bright music let more of the higher overtones through
        final double tilt =
                10 * (velocity - 0.7) + 6 * Math.log(bright * patch.number("top", 1)) / Math.log(2);
        final double quieter = Math.pow(10, -QUIETER * Math.max(0, pitch - SHORTER) / 20);
        final double[] sizes = new double[count];
        double power = 0;
        for (int i = 0; i < count; ++i) {
            final double decibels = levels[i] + tilt * Math.log(i + 1.0) / Math.log(2);
            sizes[i] = Math.pow(10, decibels / 20);
            power += sizes[i] * sizes[i];
        }
        final double even = LEVEL * velocity * velocity * 1.4 * quieter / Math.sqrt(power);
        for (int i = 0; i < count; ++i) {
            final double at = overtone(hertz, i + 1, stiff);
            final double size = sizes[i] * even;
            final double dies =
                    (measured(pitch, DIES) + DIES_HIGHER * Math.pow(at / 1000, 1.5))
                            * (0.75 + 0.5 * random.nextDouble())
                            / lasts;
            if (i >= WARM) {
                tone(at, size, dies);
                continue;
            }
            // Far enough apart to beat about once a second, faster for higher overtones
            final double beat = (0.15 + 0.6 * random.nextDouble()) * (1 + at / 2500);
            final double sings = measured(pitch, SINGS) + 0.16 * random.nextDouble();
            tone(at, size, dies);
            tone(at + beat, size * (0.25 + 0.35 * random.nextDouble()), dies * 0.75);
            tone(at - beat * 0.4, size * sings, dies * slowly);
        }
        touch = measured(pitch, TOUCH) * (1.4 - 0.6 * velocity) * RATE;
        left = Math.max(1, (int) (seconds * RATE));
        damper = fade(patch.number("release", 0.5) * (pitch > 88 ? 4 : 1));
        // The hammer thuds into the wood, which is most of what a high note starts with
        final double hit = patch.number("knock", 1) * velocity * velocity * quieter;
        thump = 0.7 * hit;
        knock = hit * measured(pitch, KNOCKS);
        final double side = Math.max(-0.5, Math.min(0.5, (pitch - 62) / 60));
        toLeft = (float) Math.sqrt(1 - side);
        toRight = (float) Math.sqrt(1 + side);
    }

    /** Adds one tone, somewhere on the soundboard. */
    private void tone(double hertz, double size, double dies) {
        final double step = TURN * hertz / RATE;
        final double fade = Math.exp(-dies / RATE);
        final double side = 0.45 * (random.nextDouble() * 2 - 1);
        now[tones] = 0;
        before[tones] = -size * Math.sin(step) / fade;
        turn[tones] = 2 * fade * Math.cos(step);
        keep[tones] = fade * fade;
        sideLeft[tones] = Math.sqrt(1 - side);
        sideRight[tones] = Math.sqrt(1 + side);
        ++tones;
    }

    /** Works out a value between, or past, the pitches it was measured at. */
    private static double measured(double pitch, double[] values) {
        int from = 0;
        while (from < MEASURED.length - 2 && pitch > MEASURED[from + 1]) {
            ++from;
        }
        final double between = (pitch - MEASURED[from]) / (MEASURED[from + 1] - MEASURED[from]);
        return values[from] * Math.pow(values[from + 1] / values[from], between);
    }

    private static double overtone(double hertz, int n, double stiff) {
        return hertz * n * Math.sqrt((1 + stiff * n * n) / (1 + stiff));
    }

    @Override
    boolean render(float[] outLeft, float[] outRight, int frames) {
        Arrays.fill(sumLeft, 0, frames, 0);
        Arrays.fill(sumRight, 0, frames, 0);
        for (int tone = 0; tone < tones; ++tone) {
            double one = now[tone];
            double two = before[tone];
            final double turning = turn[tone];
            final double keeping = keep[tone];
            final double leftBy = sideLeft[tone];
            final double rightBy = sideRight[tone];
            for (int i = 0; i < frames; ++i) {
                sumLeft[i] += one * leftBy;
                sumRight[i] += one * rightBy;
                final double next = turning * one - keeping * two;
                two = one;
                one = next;
            }
            now[tone] = one;
            before[tone] = two;
        }
        forgetDeadTones();
        for (int i = 0; i < frames; ++i) {
            if (--left < 0) {
                level *= damper;
            }
            final double struck = frame < touch ? 0.5 - 0.5 * Math.cos(Math.PI * frame / touch) : 1;
            ++frame;
            thump *= thumpFade;
            knock *= knockFade;
            final double hiss = random.nextDouble() * 2 - 1;
            final double hammer = wood.next(hiss * thump) + shell.next(felt.next(hiss * knock));
            final float gain = level * choked();
            final float l = (float) (sumLeft[i] * struck + hammer) * gain;
            final float r = (float) (sumRight[i] * struck + hammer) * gain;
            peak = Math.max(Math.abs(l) + Math.abs(r), peak * 0.9995f);
            outLeft[i] += l * toLeft;
            outRight[i] += r * toRight;
        }
        return peak > SILENT && !gone();
    }

    /** Both nearly zero means a tone has died, since it is never at zero twice running. */
    private void forgetDeadTones() {
        for (int tone = tones - 1; tone > 0; --tone) {
            if (Math.abs(now[tone]) < INAUDIBLE && Math.abs(before[tone]) < INAUDIBLE) {
                --tones;
                now[tone] = now[tones];
                before[tone] = before[tones];
                turn[tone] = turn[tones];
                keep[tone] = keep[tones];
                sideLeft[tone] = sideLeft[tones];
                sideRight[tone] = sideRight[tones];
            }
        }
    }
}
