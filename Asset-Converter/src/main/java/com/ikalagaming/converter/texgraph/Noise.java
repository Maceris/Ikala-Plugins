package com.ikalagaming.converter.texgraph;

import com.ikalagaming.converter.noise.Noise.Kind;

/**
 * Noise images that tile, made from the shared kernel's 2D noise ({@link
 * com.ikalagaming.converter.noise.Noise}) on a lattice whose cells fit the tile a whole number of
 * times, so the noise wraps at its edges. Octaves double the cells each time, for fBm.
 */
final class Noise {
    /** Not made. */
    private Noise() {}

    /**
     * Make noise.
     *
     * @param kind Which noise.
     * @param width Pixels across.
     * @param height Pixels down.
     * @param size How big the features are, in pixels, at the first octave.
     * @param octaves How many octaves, each with twice the cells.
     * @param persistence How much each octave counts, compared to the one before.
     * @param seed The node's seed.
     * @return The noise, one channel, 0 to 1.
     */
    static Plane make(
            Kind kind,
            int width,
            int height,
            float size,
            int octaves,
            float persistence,
            long seed) {
        return make(kind, width, height, size, octaves, persistence, 0, seed);
    }

    /**
     * Make noise, its lookups pushed around by two smoother gradient noises first (domain warp).
     *
     * @param kind Which noise.
     * @param width Pixels across.
     * @param height Pixels down.
     * @param size How big the features are, in pixels, at the first octave.
     * @param octaves How many octaves, each with twice the cells.
     * @param persistence How much each octave counts, compared to the one before.
     * @param warp How far lookups move, in first-octave cells; 0 for none.
     * @param seed The node's seed.
     * @return The noise, one channel, 0 to 1.
     */
    static Plane make(
            Kind kind,
            int width,
            int height,
            float size,
            int octaves,
            float persistence,
            float warp,
            long seed) {
        final float feature = Math.max(1, size);
        final int cellsX = Math.max(1, Math.round(width / feature));
        final int cellsY = Math.max(1, Math.round(height / feature));
        final Plane out = new Plane(width, height, 1);
        float total = 0;
        float amplitude = 1;
        for (int octave = 0; octave < octaves; ++octave) {
            total += amplitude;
            amplitude *= persistence;
        }
        for (int y = 0; y < height; ++y) {
            for (int x = 0; x < width; ++x) {
                float sum = 0;
                amplitude = 1;
                float shiftU = 0;
                float shiftV = 0;
                if (warp != 0) {
                    final float u0 = (x + 0.5f) / width * cellsX;
                    final float v0 = (y + 0.5f) / height * cellsY;
                    final long warpSeed = Evaluator.mix(seed ^ 0x5741_5250L);
                    shiftU =
                            warp
                                    * (com.ikalagaming.converter.noise.Noise.sample(
                                                    Kind.GRADIENT, u0, v0, cellsX, cellsY, warpSeed)
                                            - 0.5f);
                    shiftV =
                            warp
                                    * (com.ikalagaming.converter.noise.Noise.sample(
                                                    Kind.GRADIENT,
                                                    u0,
                                                    v0,
                                                    cellsX,
                                                    cellsY,
                                                    Evaluator.mix(warpSeed))
                                            - 0.5f);
                }
                for (int octave = 0; octave < octaves; ++octave) {
                    final int cx = cellsX << octave;
                    final int cy = cellsY << octave;
                    final float u = ((x + 0.5f) / width + shiftU / cellsX) * cx;
                    final float v = ((y + 0.5f) / height + shiftV / cellsY) * cy;
                    final long octaveSeed = Evaluator.mix(seed + octave);
                    sum +=
                            amplitude
                                    * com.ikalagaming.converter.noise.Noise.sample(
                                            kind, u, v, cx, cy, octaveSeed);
                    amplitude *= persistence;
                }
                out.set(x, y, 0, total == 0 ? 0 : sum / total);
            }
        }
        return out;
    }
}
