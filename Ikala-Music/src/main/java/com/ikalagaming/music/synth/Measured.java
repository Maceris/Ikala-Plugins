package com.ikalagaming.music.synth;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;

/**
 * One or more players holding the same note on a bowed or blown instrument, with the overtones of a
 * real one. Nothing about a real note holds still, so its loudness swells and tapers, its pitch
 * drifts, each overtone wavers on its own, and vibrato moves the overtones through the peaks and
 * dips of the instrument's body.
 */
final class Measured extends Voice {
    /** Most seconds players start apart. */
    private static final double APART = 0.035;

    /** Points in one turn of the wave. */
    private static final int POINTS = 1024;

    /** The highest overtone worked out, in hertz. */
    private static final double HIGHEST = 15_000;

    /**
     * Versions of the wave kept side by side: as measured, duller, how it changes with pitch, and
     * two ways for overtones to waver.
     */
    private static final int WAVES = 5;

    private static final int PLAIN = 0;
    private static final int DULL = 1;
    private static final int SLOPE = 2;
    private static final int WAVER = 3;

    /** Decibels each octave of overtones loses in the dull version. */
    private static final double DULLER = 9;

    /** The most an overtone's level changes over a semitone, in decibels. */
    private static final double STEEPEST = 4;

    /** Turns decibels into a share of the level, for small changes. */
    private static final double SHARE = Math.log(10) / 20;

    /** How loud a wave is on average. */
    private static final double EVEN = 0.45;

    /** Seconds a note takes to settle on its pitch. */
    private static final double SETTLES = 0.03;

    /** Frames between new goals for a player's hand and for the overtones' wavering. */
    private static final int WANDER = 2400;

    private static final int WAVERING = 1600;

    /** The most of a note its string spends getting going, so that quick tunes still speak. */
    private static final double BLOOMS_BY = 0.12;

    /** Seconds until a bow's hair has bitten and is scraping steadily. */
    private static final double BITES = 0.01;

    /** Seconds overtones take to settle, and how much further out they are before that. */
    private static final double GATHERS = 0.12;

    private static final double SCATTERED = 2;

    /** How fast scraping stops once the bow has left the string, each frame. */
    private static final double LIFTS = 0.9985;

    /** How much a short stroke of a bow eases off by its end. */
    private static final double EASES = 0.25;

    /** How dull a bowed string gets as it rings on alone, since its high overtones die first. */
    private static final double DULLS = 0.8;

    /** Notes shorter than this are one stroke with no time to swell. */
    private static final double SHORT = 0.3;

    private final int players;
    private final float[] waves;
    private final double[] phase;
    private final double[] step;
    private final double[] rate;
    private final int[] late;
    private final Glide[] glides;
    private final double[] drift;
    private final double[] driftTo;
    private final float[] weight;
    private final float[] waver;
    private final float[] waverTo;
    private final float[] toLeft;
    private final float[] toRight;
    private final double seconds;
    private final double attack;
    private final double bloom;
    private final boolean bowed;

    /** Whether its noise is all there before its tone is, as with a bow or a reed. */
    private final boolean rough;

    private final double swell;
    private final double peak;
    private final float release;
    private final double follows;
    private final double hard;
    private final double scoop;
    private final double noise;
    private final double burst;
    private final Filter[][] hiss = new Filter[2][2];
    private final double tremolo;
    private final double tremoloDepth;
    private final double loud;
    private final Random random;
    private double level;
    private double scrape;
    private double leftAt = 1;
    private double hands = 1;
    private double press = 1;
    private double pressTo = 1;
    private int frame;

    /**
     * Start a note.
     *
     * @param patch The instrument.
     * @param pitch The pitch.
     * @param seconds How long it is held.
     * @param velocity How hard it is played.
     * @param bright How bright the music is.
     * @param bend How far below its pitch it starts, in semitones.
     * @param note A number that differs from note to note.
     * @param tables The waves worked out for earlier notes.
     */
    Measured(
            Patch patch,
            double pitch,
            double seconds,
            double velocity,
            double bright,
            double bend,
            long note,
            Tables tables) {
        random = new Random(note * 7919);
        this.seconds = seconds;
        players = Math.max(1, (int) patch.number("players", 1));
        phase = new double[players];
        step = new double[players];
        rate = new double[players];
        late = new int[players];
        drift = new double[players];
        driftTo = new double[players];
        glides = new Glide[players];
        weight = new float[players * WAVES];
        waver = new float[players * 2];
        waverTo = new float[players * 2];
        toLeft = new float[players];
        toRight = new float[players];
        final double hertz = hertz(pitch);
        final double spread = patch.number("spread", 0);
        final double vibrato = patch.number("vibrato", 0);
        for (int i = 0; i < players; ++i) {
            phase[i] = random.nextDouble();
            step[i] = hertz * Math.pow(2, random.nextGaussian() * spread / 2400) / RATE;
            rate[i] = step[i];
            late[i] =
                    i == 0 ? 0 : (int) (random.nextDouble() * patch.number("apart", APART) * RATE);
            glides[i] =
                    new Glide(
                            bend,
                            vibrato * (0.7 + 0.6 * random.nextDouble()),
                            4.9 + 1.1 * random.nextDouble(),
                            random.nextDouble(),
                            0.6);
            final double side = players == 1 ? 0 : 1.2 * i / (players - 1) - 0.6;
            toLeft[i] = (float) Math.sqrt((1 - side) / players);
            toRight[i] = (float) Math.sqrt((1 + side) / players);
        }
        waves = tables.waves(patch.text("spectrum", ""), pitch, patch.number("shimmer", 0.15));
        attack = Math.max(0.005, patch.number("attack", 0.08) * (1.5 - velocity));
        bowed = patch.number("bloom", 0) > 0;
        rough = bowed || patch.number("breathy", 0) > 0;
        // A bow drags a string into motion slowly at first, sooner when it is pressed harder
        bloom = Math.min(patch.number("bloom", 0) * (1.7 - velocity), seconds * BLOOMS_BY);
        // Some strokes hardly swell and others bloom, early or late
        swell =
                seconds < SHORT
                        ? 0
                        : patch.number("swell", 0.4) * (0.5 + 0.7 * random.nextDouble());
        peak = 0.35 + 0.35 * random.nextDouble();
        release = fade(patch.number("release", 0.25));
        follows = patch.number("follows", 0.5);
        hard = 1 + follows * (velocity - 0.75) + 0.4 * Math.log(bright);
        scoop = patch.number("scoop", 18);
        noise = patch.number("noise", 0.02);
        // Breath bursts as a note starts, but a bow scrapes evenly while the string wakes up
        burst = patch.number("bite", rough ? 0.5 : 5);
        for (Filter[] side : hiss) {
            side[0] = Filter.highPass(patch.number("noiseLow", 400), 0.6);
            side[1] = Filter.lowPass(patch.number("noiseHigh", 4000), 0.6);
        }
        for (int i = 0; i < waver.length; ++i) {
            waver[i] = rough ? (float) random.nextGaussian() : 0;
        }
        tremolo = patch.number("tremolo", 0);
        tremoloDepth = patch.number("tremoloDepth", 0.35);
        // No two strokes of a bow are equally strong
        final double uneven =
                bowed ? Math.max(-0.2, Math.min(0.2, 0.09 * random.nextGaussian())) : 0;
        loud = velocity * velocity * (1 + uneven);
    }

    /** The waves of the notes played lately, as music keeps coming back to the same few. */
    static final class Tables {
        /** Waves kept, each taking 20 KB. */
        private static final int KEPT = 128;

        /** What a wave depends on. */
        private record Kind(String spectrum, double pitch, double shimmer) {}

        /** The waves, the one used longest ago first. */
        private final Map<Kind, float[]> made = new LinkedHashMap<>(KEPT, 0.75f, true);

        /** One turn of a note's wave, in each version, which nobody may change. */
        private float[] waves(String spectrum, double pitch, double shimmer) {
            final Kind kind = new Kind(spectrum, pitch, shimmer);
            float[] waves = made.get(kind);
            if (waves == null) {
                waves = Measured.waves(Spectrum.named(spectrum), pitch, shimmer);
                made.put(kind, waves);
                if (made.size() > KEPT) {
                    made.remove(made.keySet().iterator().next());
                }
            }
            return waves;
        }
    }

    /** Adds up one turn of the wave, in each version. */
    private static float[] waves(Spectrum spectrum, double pitch, double shimmer) {
        final double hertz = hertz(pitch);
        final double[] levels = spectrum.levels(pitch);
        final double[] slopes = spectrum.slopes(pitch, STEEPEST);
        final float[] waves = new float[(POINTS + 1) * WAVES];
        double power = 0;
        // The same for every note of an instrument, as its body doesn't change
        final Random body = new Random(17);
        for (int i = 0; i < levels.length; ++i) {
            final double start = body.nextDouble() * TURN;
            final double one = body.nextGaussian() * shimmer;
            final double two = body.nextGaussian() * shimmer;
            final int number = i + 1;
            if (levels[i] <= -Spectrum.NOTHING || number * hertz > HIGHEST) {
                continue;
            }
            final double size = Math.pow(10, levels[i] / 20);
            power += size * size / 2;
            final double[] sizes = {
                size,
                size * Math.pow(10, -DULLER * Math.log(number) / Math.log(2) / 20),
                size * slopes[i] * SHARE,
                size * one,
                size * two
            };
            // Turning a point around a circle is much quicker than working out each sine
            final double by = TURN * number / POINTS;
            final double cos = Math.cos(by);
            final double sin = Math.sin(by);
            double x = Math.cos(start);
            double y = Math.sin(start);
            for (int at = 0; at <= POINTS; ++at) {
                for (int wave = 0; wave < WAVES; ++wave) {
                    waves[at * WAVES + wave] += (float) (y * sizes[wave]);
                }
                final double turned = x * cos - y * sin;
                y = x * sin + y * cos;
                x = turned;
            }
        }
        final float even = (float) (EVEN / Math.sqrt(Math.max(1e-9, power)));
        for (int i = 0; i < waves.length; ++i) {
            waves[i] *= even;
        }
        return waves;
    }

    /** How far a bowed string has got going. */
    private double woken(double time) {
        return 1 - Math.exp(-time / bloom);
    }

    /** How hard the player drives the note a while into it. */
    private double stroke(double time) {
        final double rise = Math.min(1, time / attack);
        final double curve = Math.sin(rise * Math.PI / 2);
        final double grown = bowed && seconds >= SHORT ? woken(time) : curve * curve;
        if (seconds < SHORT && rough) {
            // The bow keeps pushing until it stops. Dying away at once is what a plucked string
            // does
            final double along = Math.min(1, time / seconds);
            return grown * (1 - EASES * along * along);
        }
        if (seconds < SHORT) {
            return grown * Math.exp(-1.3 * Math.max(0, time - attack) / seconds);
        }
        final double done = Math.min(1, time / seconds);
        // Rises to its peak, then falls away as the bow or breath runs out
        final double arc =
                done < peak
                        ? Math.sin(Math.PI / 2 * done / peak)
                        : Math.cos(Math.PI / 2 * (done - peak) / (1 - peak));
        return grown * (1 - swell + swell * arc);
    }

    @Override
    boolean render(float[] outLeft, float[] outRight, int frames) {
        for (int i = 0; i < frames; ++i) {
            final double time = frame / (double) RATE;
            if (frame % WANDER == 0) {
                pressTo = 1 + 0.08 * random.nextGaussian();
                for (int player = 0; player < players; ++player) {
                    driftTo[player] = 3.5 * random.nextGaussian();
                }
            }
            if (frame % WAVERING == 0) {
                for (int each = 0; each < waverTo.length; ++each) {
                    waverTo[each] = (float) random.nextGaussian();
                }
            }
            if (time < seconds) {
                // Eased, so that a stroke's shape never has corners
                level += (stroke(time) - level) * 0.006;
                scrape = rough ? Math.min(1, time / BITES) : level;
                leftAt = level;
            } else {
                level *= release;
                // The hair has left the string, so only the string is heard
                scrape *= release * (bowed ? LIFTS : 1);
            }
            if (frame % Glide.EVERY == 0) {
                wander(time);
            }
            double left = 0;
            double right = 0;
            double grip = 0;
            for (int player = 0; player < players; ++player) {
                final double glide = glides[player].next();
                if (frame % Glide.EVERY == 0) {
                    slope(player, glide);
                }
                if (frame < late[player]) {
                    continue;
                }
                phase[player] += rate[player] * glide;
                if (phase[player] >= 1) {
                    phase[player] -= 1;
                }
                final double at = phase[player];
                final float sample = sample(player, at);
                // The bow slips, or the reed opens, once each turn, which is when it is noisiest
                grip += at < 0.2 ? 1 : 0.3;
                left += sample * toLeft[player];
                right += sample * toRight[player];
            }
            final double hissing =
                    noise * scrape * (1 + burst * Math.exp(-time / SETTLES)) * grip / players;
            left = left * level + scratch(0, hissing);
            right = right * level + scratch(1, hissing);
            ++frame;
            final double gain = press * hands * loud * choked();
            outLeft[i] += (float) (left * gain);
            outRight[i] += (float) (right * gain);
        }
        return !(frame / (double) RATE > seconds && level < SILENT) && !gone();
    }

    private double scratch(int side, double rough) {
        final double raw = (random.nextDouble() * 2 - 1) * rough;
        return hiss[side][1].next(hiss[side][0].next(raw));
    }

    private float sample(int player, double at) {
        final double place = at * POINTS;
        final int point = (int) place;
        final float between = (float) (place - point);
        final int from = point * WAVES;
        final int of = player * WAVES;
        float sum = 0;
        for (int wave = 0; wave < WAVES; ++wave) {
            final float one = waves[from + wave];
            sum += (one + (waves[from + wave + WAVES] - one) * between) * weight[of + wave];
        }
        return sum;
    }

    /** Vibrato's part in the overtones. A bend is a change of note, not of the body. */
    private void slope(int player, double glide) {
        final double semitones = 12 * Math.log(glide) / Math.log(2) + drift[player] / 100;
        weight[player * WAVES + SLOPE] = (float) Math.max(-0.4, Math.min(0.4, semitones));
    }

    private void wander(double time) {
        final double ease = 0.012;
        press += (pressTo - press) * ease;
        double shut = 0;
        if (tremolo > 0) {
            // Hands open and close around the instrument once the note has settled
            final double settled = Math.min(1, time / 0.35);
            shut = tremoloDepth * settled * (0.5 - 0.5 * Math.cos(TURN * tremolo * time));
        }
        hands = 1 - 0.7 * shut;
        // Notes start dull and open up as they are driven harder
        // A bowed string has all its overtones from the start, and only its loudness grows
        final double pushed = bowed ? level / Math.max(1e-6, Math.max(level, woken(time))) : level;
        final double open = hard - follows * (1 - Math.min(1, pushed)) - shut;
        final double alone =
                bowed && time > seconds ? DULLS * (1 - level / Math.max(1e-6, leftAt)) : 0;
        // At first each overtone goes its own way
        final double scattered = rough ? 1 + SCATTERED * Math.exp(-time / GATHERS) : 1;
        final double fall = -scoop * Math.exp(-time / SETTLES);
        for (int player = 0; player < players; ++player) {
            drift[player] += (driftTo[player] - drift[player]) * ease;
            // A little of the roughness is in the pitch itself
            final double jitter = 1.2 * random.nextGaussian();
            rate[player] = step[player] * Math.pow(2, (drift[player] + fall + jitter) / 1200);
            final int of = player * WAVES;
            final float plain = (float) Math.max(0, Math.min(1.5, open - alone));
            weight[of + PLAIN] = plain;
            weight[of + DULL] = 1 - Math.min(1, plain);
            for (int each = 0; each < 2; ++each) {
                final int which = player * 2 + each;
                waver[which] += (waverTo[which] - waver[which]) * 0.02f;
                weight[of + WAVER + each] = (float) (waver[which] * plain * scattered);
            }
        }
    }
}
