package com.ikalagaming.music.synth;

import java.util.Random;

/** The simpler ways of making a sound. */
final class OtherVoices {
    private OtherVoices() {}

    /** One wave bending another: bells, electric pianos and mallets. */
    static final class Fm extends Voice {
        private final Envelope envelope;
        private final double step;
        private final double bendStep;
        private double phase;
        private double bendPhase;
        private double bend;
        private final float bendFade;
        private final float loud;

        Fm(Patch patch, double pitch, double seconds, double velocity, double bright) {
            envelope = new Envelope(patch, seconds);
            step = hertz(pitch) / RATE;
            bendStep = step * patch.number("ratio", 1);
            // High notes bend less, or they turn harsh
            final double gentle = Math.min(1.2, Math.pow(440 / hertz(pitch), 0.4));
            bend = patch.number("bend", 1) * (0.5 + 0.7 * velocity) * gentle * Math.sqrt(bright);
            bendFade = fade(patch.number("bendTime", 0.5) * 3);
            loud = (float) (velocity * velocity * 0.6);
        }

        @Override
        boolean render(float[] left, float[] right, int frames) {
            for (int i = 0; i < frames; ++i) {
                bendPhase += bendStep;
                phase += step;
                bend *= bendFade;
                final double wave = Math.sin(TURN * phase + bend * Math.sin(TURN * bendPhase));
                final float sample = (float) wave * envelope.next() * loud * choked();
                left[i] += sample;
                right[i] += sample;
            }
            return !envelope.over() && !gone();
        }
    }

    /** A loop of noise that dulls a little each time around, which is how a plucked string acts. */
    private static final class Loop {
        private final float[] string;
        private final float damp;
        private final float tuneBy;
        private int at;
        private float last;
        private float tuneIn;
        private float tuneOut;
        private float older;
        private float newer;
        private double between = 1;

        Loop(double hertz, float damp, double partials, double position, long seed) {
            this.damp = damp;
            // The dulling delays the loop by about damp frames; the rest of a frame is made up by
            // an all-pass, so high notes stay in tune
            final double period = Voice.RATE / hertz - damp;
            final int whole = Math.max(2, (int) (period - 0.2));
            final double part = period - whole;
            tuneBy = (float) ((1 - part) / (1 + part));
            string = new float[whole];
            pluck(new Random(seed), hertz, partials, position);
        }

        /** Fills it with noise softened to so many overtones, plucked part way along. */
        private void pluck(Random random, double hertz, double partials, double position) {
            final float soft = (float) (1 - Math.exp(-Voice.TURN * hertz * partials / Voice.RATE));
            final float[] noise = new float[string.length];
            float one = 0;
            float two = 0;
            // Twice around, so the ends meet without a click
            for (int i = 0; i < noise.length * 2; ++i) {
                final int slot = i % noise.length;
                if (i < noise.length) {
                    noise[slot] = random.nextFloat() * 2 - 1;
                }
                one += (noise[slot] - one) * soft;
                two += (one - two) * soft;
                string[slot] = two;
            }
            final int apart = Math.max(1, (int) (string.length * position));
            float mean = 0;
            for (int i = 0; i < string.length; ++i) {
                noise[i] = string[i] - string[(i + apart) % string.length];
                mean += noise[i] / string.length;
            }
            float peak = 1e-6f;
            for (int i = 0; i < string.length; ++i) {
                noise[i] -= mean;
                peak = Math.max(peak, Math.abs(noise[i]));
            }
            for (int i = 0; i < string.length; ++i) {
                string[i] = noise[i] / peak * 0.6f;
            }
        }

        /** Runs the string slower or faster than time, which bends its pitch. */
        float next(float keep, double speed) {
            between += speed;
            while (between >= 1) {
                between -= 1;
                older = newer;
                newer = next(keep);
            }
            return (float) (older + (newer - older) * between);
        }

        float next(float keep) {
            final float out = string[at];
            final float dull = ((1 - damp) * out + damp * last) * keep;
            last = out;
            final float tuned = tuneBy * dull + tuneIn - tuneBy * tuneOut;
            tuneIn = dull;
            tuneOut = tuned;
            string[at] = tuned;
            at = at + 1 == string.length ? 0 : at + 1;
            return out;
        }
    }

    /** A plucked string, or the same note played twice, one on each side. */
    static final class Pluck extends Voice {
        /** Seconds a pluck takes to start, so it isn't a click. */
        private static final float SOFTEN = 0.002f;

        private final Loop near;
        private final Loop far;
        private float keep;
        private final float release;
        private int left;
        private int frame;
        private final float body;
        private final float mellow;
        private float bodyLow;
        private final float[] nearLow = new float[2];
        private final float[] farLow = new float[2];
        private float peak = 1;
        private final float drive;
        private final float loud;
        private final Glide glide;

        Pluck(
                Patch patch,
                double pitch,
                double seconds,
                double velocity,
                double bright,
                double bend) {
            glide = new Glide(bend, patch.number("vibrato", 0), 5.4, 0);
            final double hertz = hertz(pitch);
            final float damp = (float) Math.max(0.05, Math.min(0.95, patch.number("damp", 0.5)));
            final double partials =
                    patch.number("partials", 14) * (0.5 + 0.7 * velocity) * Math.sqrt(bright);
            final double position = patch.number("position", 0.2);
            final double apart = Math.pow(2, patch.number("twice", 0) / 2400);
            final long seed = Double.doubleToLongBits(pitch);
            near = new Loop(hertz * apart, damp, partials, position, seed);
            far = apart == 1 ? null : new Loop(hertz / apart, damp, partials, position, ~seed);
            keep = (float) Math.pow(0.001, 1 / (hertz * patch.number("decay", 2)));
            release = (float) Math.pow(0.001, 1 / (hertz * patch.number("release", 0.15)));
            left = (int) (seconds * RATE);
            body = (float) patch.number("body", 0.3);
            final double cutoff = Math.min(RATE * 0.4, patch.number("cutoff", 6000) * bright);
            mellow = (float) (1 - Math.exp(-TURN * cutoff / RATE));
            drive = (float) patch.number("drive", 0);
            loud = (float) (velocity * velocity * 1.3);
        }

        private float mellow(float[] low, float in) {
            low[0] += (in - low[0]) * mellow;
            low[1] += (low[0] - low[1]) * mellow;
            return low[1];
        }

        @Override
        boolean render(float[] outLeft, float[] outRight, int frames) {
            for (int i = 0; i < frames; ++i) {
                if (--left == 0) {
                    keep = Math.min(keep, release);
                }
                final float one = glide.moves() ? near.next(keep, glide.next()) : near.next(keep);
                final float two = far == null ? one : far.next(keep);
                peak = Math.max(Math.abs(one), peak * 0.9995f);
                bodyLow += ((one + two) / 2 - bodyLow) * 0.03f;
                final float in = Math.min(1, ++frame / (SOFTEN * RATE));
                final float level = loud * choked() * in;
                outLeft[i] += finish(nearLow, one) * level;
                outRight[i] += finish(farLow, two) * level;
            }
            return peak > SILENT * 5 && !gone();
        }

        private float finish(float[] low, float in) {
            final float sample = mellow(low, in) + bodyLow * body;
            return drive > 0 ? (float) Math.tanh(sample * (1 + drive)) * 0.6f : sample;
        }
    }

    /** A tone that drops quickly, with a click: kicks and toms. */
    static final class Thump extends Voice {
        private final double to;
        private double extra;
        private final float extraFade;
        private double phase;
        private float level = 1;
        private final float fade;
        private float click;
        private final float clickFade = fade(0.02);
        private final Random random = new Random(1);
        private final float drive;
        private final float loud;

        Thump(Patch patch, double pitch, double velocity) {
            // Kettledrums are tuned; other drums have a pitch of their own
            final double own = patch.number("to", 50);
            to = pitch > 0 ? hertz(pitch) : own;
            extra = (patch.number("from", 160) - own) * to / own;
            extraFade = fade(patch.number("drop", 0.04) * 3);
            fade = fade(patch.number("decay", 0.3) * 2);
            click = (float) patch.number("click", 0.3) * 0.4f;
            drive = (float) patch.number("drive", 0);
            loud = (float) velocity;
        }

        @Override
        boolean render(float[] left, float[] right, int frames) {
            for (int i = 0; i < frames; ++i) {
                phase += (to + extra) / RATE;
                extra *= extraFade;
                level *= fade;
                click *= clickFade;
                double wave = Math.sin(TURN * phase) * level;
                if (drive > 0) {
                    wave = Math.tanh(wave * (1 + drive)) * 0.9;
                }
                final float sample =
                        (float) (wave + (random.nextFloat() * 2 - 1) * click) * loud * choked();
                left[i] += sample;
                right[i] += sample;
            }
            return level > SILENT && !gone();
        }
    }

    /**
     * A kettledrum. Its skin rings in several ways at once, close to a note, the fifth above it and
     * the octave, which is what tells it from a piano's low strings.
     */
    static final class Kettledrum extends Voice {
        private static final double[] MODES = {1, 1.504, 1.99, 2.44, 2.89};
        private static final double[] LEVELS = {0.62, 0.42, 0.24, 0.12, 0.07};

        /** How long each rings, next to the lowest. */
        private static final double[] LASTS = {1, 0.75, 0.5, 0.35, 0.25};

        /** Seconds the felt stays on the skin, and the thud it makes lasts. */
        private static final double FELT = 0.005;

        private static final double THUD = 0.06;

        private final double[] phases = new double[MODES.length];
        private final double[] steps = new double[MODES.length];
        private final double[] levels = new double[MODES.length];
        private final double[] fades = new double[MODES.length];
        private final Filter skin;
        private final Random random;
        private double thud;
        private final double thudFade = fade(THUD);
        private final double loud;
        private int frame;

        Kettledrum(Patch patch, double pitch, double velocity, long hit) {
            random = new Random(hit * 7919);
            final double hertz = hertz(pitch > 0 ? pitch : 45);
            final double decay = patch.number("decay", 1.2) * 2;
            for (int i = 0; i < MODES.length; ++i) {
                steps[i] = hertz * MODES[i] / RATE;
                // The stick never lands on quite the same spot, and a hard stroke is brighter
                levels[i] =
                        LEVELS[i]
                                * (0.8 + 0.4 * random.nextDouble())
                                * Math.pow(0.55 + 0.6 * velocity, i);
                fades[i] = fade(decay * LASTS[i]);
            }
            skin = Filter.lowPass(patch.number("high", 500), 0.7);
            thud = patch.number("thud", 0.5);
            loud = velocity;
        }

        @Override
        boolean render(float[] left, float[] right, int frames) {
            for (int i = 0; i < frames; ++i) {
                double sum = skin.next((random.nextDouble() * 2 - 1) * thud);
                thud *= thudFade;
                for (int mode = 0; mode < MODES.length; ++mode) {
                    phases[mode] += steps[mode];
                    sum += Math.sin(TURN * phases[mode]) * levels[mode];
                    levels[mode] *= fades[mode];
                }
                final double pressed = Math.min(1, ++frame / (FELT * RATE));
                final float sample = (float) (sum * pressed * loud * choked());
                left[i] += sample;
                right[i] += sample;
            }
            return levels[0] > SILENT && !gone();
        }
    }

    /** Noise between two frequencies, with some tone or metal: snares, hats, cymbals and sweeps. */
    static final class Noise extends Voice {
        /** How loud noise is once filtered. */
        private static final float LEVEL = 0.24f;

        /** Frequencies the filters are checked at. */
        private static final int BANDS = 32;

        private final Random random;
        private final float lowBy;
        private final float highBy;
        private float smoothLow;
        private float smoothLow2;
        private float smoothHigh;
        private float smoothHigh2;
        private float level = 1;
        private final float fade;
        private final double toneStep;
        private double tonePhase;
        private final float toneLevel;
        private float tone = 1;
        private final float toneFade;
        private final Metal metal;
        private final float ring;
        private final float stick;
        private float struck = 1;
        private final float struckFade = fade(0.03);
        private final int rise;
        private int bursts;
        private int frame;
        private final float loud;
        private final float even;

        Noise(Patch patch, double seconds, double velocity, long hit) {
            random = new Random(hit);
            lowBy = by(patch.number("low", 1000));
            highBy = by(patch.number("high", 10_000));
            fade = fade(patch.number("decay", 0.1) * 2);
            toneStep = patch.number("tone", 0) / RATE;
            toneLevel = (float) patch.number("toneLevel", 0);
            toneFade = fade(Math.min(0.25, patch.number("decay", 0.1) * 1.5));
            ring = (float) patch.number("metal", 0) * LEVEL;
            metal =
                    ring > 0
                            ? new Metal(
                                    patch.name().hashCode(),
                                    patch.number("ringLow", 400),
                                    patch.number("ringHigh", 9000),
                                    patch.number("ring", patch.number("decay", 0.1) * 2),
                                    random)
                            : null;
            stick = (float) patch.number("stick", 0);
            rise = patch.number("rise", 0) > 0 ? (int) (seconds * RATE) : 0;
            bursts = (int) patch.number("bursts", 0);
            loud = (float) velocity;
            even = LEVEL / through(lowBy, highBy);
        }

        /**
         * How much noise gets through the filters, so narrow sounds aren't lost beside wide ones.
         */
        private static float through(float lowBy, float highBy) {
            double power = 0;
            for (int i = 0; i < BANDS; ++i) {
                final double turn = Math.PI * (i + 0.5) / BANDS;
                final double high = passes(highBy, turn);
                // What a low-pass takes out is what the matching high-pass keeps
                final double cut = (1 - lowBy) * (1 - lowBy) * (2 - 2 * Math.cos(turn));
                final double low = cut / (lowBy * lowBy) * passes(lowBy, turn);
                power += high * high * low * low / BANDS;
            }
            return (float) Math.sqrt(power / 3);
        }

        /** The power a one-step low-pass lets through at a frequency. */
        private static double passes(double by, double turn) {
            final double keep = 1 - by;
            return by * by / (1 + keep * keep - 2 * keep * Math.cos(turn));
        }

        private static float by(double hertz) {
            return (float) (1 - Math.exp(-TURN * hertz / RATE));
        }

        private float source() {
            return random.nextFloat() * 2 - 1;
        }

        @Override
        boolean render(float[] left, float[] right, int frames) {
            for (int i = 0; i < frames; ++i) {
                ++frame;
                if (bursts > 0 && frame % (int) (0.011 * RATE) == 0) {
                    // Several hands clapping nearly together
                    level = 1;
                    --bursts;
                }
                float open = highBy;
                if (rise > 0) {
                    final float done = Math.min(1, frame / (float) rise);
                    level = frame < rise ? done * done : level * 0.998f;
                    open = highBy * (0.03f + 0.97f * done * done);
                } else {
                    level *= bursts > 0 ? fade * 0.999f : fade;
                }
                smoothHigh += (source() - smoothHigh) * open;
                smoothHigh2 += (smoothHigh - smoothHigh2) * open;
                smoothLow += (smoothHigh2 - smoothLow) * lowBy;
                final float upper = smoothHigh2 - smoothLow;
                smoothLow2 += (upper - smoothLow2) * lowBy;
                tone *= toneFade;
                tonePhase += toneStep;
                float body =
                        toneLevel > 0 ? (float) Math.sin(TURN * tonePhase) * toneLevel * tone : 0;
                if (metal != null) {
                    body += metal.next() * ring;
                }
                struck *= struckFade;
                final float hiss = (upper - smoothLow2) * (level + stick * struck);
                final float sample = (hiss * even + body) * loud * choked();
                left[i] += sample;
                right[i] += sample;
            }
            return (frame < rise || level > SILENT || bursts > 0) && !gone();
        }
    }
}
