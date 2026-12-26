package com.ikalagaming.music.synth;

/** Effects shared by every instrument. */
final class Effects {
    private Effects() {}

    /** A room: echoes too close together to hear apart. After Freeverb, by Jezar at Dreampoint. */
    static final class Reverb {
        /** Lengths of the loops, in frames, chosen to not line up. */
        private static final int[] LOOPS = {1214, 1293, 1390, 1476, 1548, 1623, 1695, 1760};

        /** Lengths of the smearing stages, in frames. */
        private static final int[] SMEARS = {605, 480, 371, 245};

        /** Extra length on the right, so the sides differ. */
        private static final int SPREAD = 25;

        /** How much of each loop comes back around. */
        private static final float ROOM = 0.86f;

        /** How much the loops dull. */
        private static final float DULL = 0.3f;

        /** How much goes in. */
        private static final float IN = 0.03f;

        private final float[][][] loops = new float[2][LOOPS.length][];
        private final int[][] loopAt = new int[2][LOOPS.length];
        private final float[][] loopLow = new float[2][LOOPS.length];
        private final float[][][] smears = new float[2][SMEARS.length][];
        private final int[][] smearAt = new int[2][SMEARS.length];

        Reverb() {
            for (int side = 0; side < 2; ++side) {
                for (int i = 0; i < LOOPS.length; ++i) {
                    loops[side][i] = new float[LOOPS[i] + side * SPREAD];
                }
                for (int i = 0; i < SMEARS.length; ++i) {
                    smears[side][i] = new float[SMEARS[i] + side * SPREAD];
                }
            }
        }

        /** Adds the room's sound to a mix. */
        void render(float[] sent, float[] left, float[] right, int frames) {
            for (int i = 0; i < frames; ++i) {
                left[i] += side(0, sent[i] * IN);
                right[i] += side(1, sent[i] * IN);
            }
        }

        private float side(int side, float in) {
            float out = 0;
            for (int i = 0; i < LOOPS.length; ++i) {
                final float[] loop = loops[side][i];
                final int at = loopAt[side][i];
                final float heard = loop[at];
                out += heard;
                loopLow[side][i] += (heard - loopLow[side][i]) * (1 - DULL);
                loop[at] = in + loopLow[side][i] * ROOM;
                loopAt[side][i] = at + 1 == loop.length ? 0 : at + 1;
            }
            for (int i = 0; i < SMEARS.length; ++i) {
                final float[] smear = smears[side][i];
                final int at = smearAt[side][i];
                final float heard = smear[at];
                smear[at] = out + heard * 0.5f;
                out = heard - out;
                smearAt[side][i] = at + 1 == smear.length ? 0 : at + 1;
            }
            return out;
        }
    }

    /** Echoes in time with the beat, swapping sides. */
    static final class Echo {
        /** The longest gap, in frames. */
        private static final int LONGEST = Synth.SAMPLE_RATE * 2;

        /** The gap between echoes, in beats. */
        private static final double GAP = 0.75;

        /** How much of each echo makes the next. */
        private static final float BACK = 0.42f;

        /** How much each echo dulls. */
        private static final float DULL = 0.45f;

        private final float[] near = new float[LONGEST];
        private final float[] far = new float[LONGEST];
        private int at;
        private float nearLow;
        private float farLow;

        /** Adds the echoes to a mix. */
        void render(float[] sent, float[] left, float[] right, int frames, double bpm) {
            final int gap =
                    (int) Math.min(LONGEST - 1, Math.max(1, GAP * 60 / bpm * Synth.SAMPLE_RATE));
            for (int i = 0; i < frames; ++i) {
                final int from = Math.floorMod(at - gap, LONGEST);
                nearLow += (near[from] - nearLow) * (1 - DULL);
                farLow += (far[from] - farLow) * (1 - DULL);
                near[at] = sent[i] + farLow * BACK;
                far[at] = nearLow * BACK / 0.6f;
                left[i] += nearLow * 0.5f;
                right[i] += farLow * 0.5f;
                at = at + 1 == LONGEST ? 0 : at + 1;
            }
        }
    }
}
