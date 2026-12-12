package com.ikalagaming.converter.noise;

import lombok.NonNull;

/**
 * The noise kernel texture graphs and model fields share: value, gradient, cell, simplex, ridged
 * and white noise. In two dimensions it tiles, on a lattice whose cells fit the tile a whole number
 * of times, which texture graphs use; in three it doesn't wrap, since a rock doesn't tile, which
 * model fields use. Every value comes from hashing a lattice point with a seed ({@link Hash}), so
 * it is the same every run.
 */
public final class Noise {
    /** The kinds of noise. */
    public enum Kind {
        /** Random values at the lattice points, smoothly blended. */
        VALUE("Value Noise"),
        /** Random slopes at the lattice points, Perlin's noise. */
        GRADIENT("Gradient Noise"),
        /** Distance to the nearest of one random point per cell, Worley's noise. */
        CELLS("Cell Noise"),
        /** Simplex noise; in two dimensions made on a torus in four so it wraps like the others. */
        SIMPLEX("Simplex Noise"),
        /** Gradient noise folded at its middle into sharp ridges, for veins and cracks. */
        RIDGED("Ridged Noise"),
        /**
         * One random value per cell, unblended: at a size of 1, a different value for every pixel,
         * the speckle pixel art is shaded with.
         */
        WHITE("White Noise");

        /** The texture node's title. */
        private final String title;

        /**
         * Make a kind.
         *
         * @param title The texture node's title.
         */
        Kind(String title) {
            this.title = title;
        }

        /**
         * The texture node's title.
         *
         * @return The title.
         */
        public String title() {
            return title;
        }
    }

    /** Gradient noise reaches about this far from zero, to scale it to 0..1. */
    private static final float GRADIENT_REACH = (float) Math.sqrt(0.5);

    /** The 12 gradient directions of 3D gradient noise: the cube's edge midpoints. */
    private static final int[][] GRADIENTS_3D = {
        {1, 1, 0}, {-1, 1, 0}, {1, -1, 0}, {-1, -1, 0},
        {1, 0, 1}, {-1, 0, 1}, {1, 0, -1}, {-1, 0, -1},
        {0, 1, 1}, {0, -1, 1}, {0, 1, -1}, {0, -1, -1}
    };

    /** Not made. */
    private Noise() {}

    /**
     * One octave's tiling noise at a point of the plane.
     *
     * @param kind Which noise.
     * @param u Across, in cells.
     * @param v Down, in cells.
     * @param cellsX Cells across the tile, where it wraps.
     * @param cellsY Cells down the tile.
     * @param seed The octave's seed.
     * @return The noise, 0 to 1.
     */
    public static float sample(
            @NonNull Kind kind, float u, float v, int cellsX, int cellsY, long seed) {
        final int ix = (int) Math.floor(u);
        final int iy = (int) Math.floor(v);
        final float fx = u - ix;
        final float fy = v - iy;
        return switch (kind) {
            case VALUE -> {
                final float a = Hash.unit(lattice(ix, iy, cellsX, cellsY, seed));
                final float b = Hash.unit(lattice(ix + 1, iy, cellsX, cellsY, seed));
                final float c = Hash.unit(lattice(ix, iy + 1, cellsX, cellsY, seed));
                final float d = Hash.unit(lattice(ix + 1, iy + 1, cellsX, cellsY, seed));
                final float sx = fade(fx);
                final float sy = fade(fy);
                yield lerp(lerp(a, b, sx), lerp(c, d, sx), sy);
            }
            case GRADIENT -> {
                final float a = slope(ix, iy, cellsX, cellsY, seed, fx, fy);
                final float b = slope(ix + 1, iy, cellsX, cellsY, seed, fx - 1, fy);
                final float c = slope(ix, iy + 1, cellsX, cellsY, seed, fx, fy - 1);
                final float d = slope(ix + 1, iy + 1, cellsX, cellsY, seed, fx - 1, fy - 1);
                final float value = lerp(lerp(a, b, fade(fx)), lerp(c, d, fade(fx)), fade(fy));
                yield Math.clamp(value / GRADIENT_REACH * 0.5f + 0.5f, 0, 1);
            }
            case CELLS -> {
                float nearest = Float.MAX_VALUE;
                for (int dy = -1; dy <= 1; ++dy) {
                    for (int dx = -1; dx <= 1; ++dx) {
                        final long bits = lattice(ix + dx, iy + dy, cellsX, cellsY, seed);
                        final float px = dx + Hash.unit(bits) - fx;
                        final float py = dy + Hash.unit(Hash.mix(bits)) - fy;
                        nearest = Math.min(nearest, px * px + py * py);
                    }
                }
                yield Math.min(1, (float) Math.sqrt(nearest));
            }
            case SIMPLEX -> Simplex.torus(u, v, cellsX, cellsY, seed);
            case WHITE -> Hash.unit(lattice(ix, iy, cellsX, cellsY, seed));
            case RIDGED -> {
                final float g = sample(Kind.GRADIENT, u, v, cellsX, cellsY, seed);
                final float ridge = 1 - Math.abs(g * 2 - 1);
                yield ridge * ridge;
            }
        };
    }

    /**
     * One octave's noise at a point in space, not wrapping. Cell noise here is the distance to the
     * nearest point; {@link #cells} also gives edges.
     *
     * @param kind Which noise.
     * @param x Along x, in cells.
     * @param y Along y, in cells.
     * @param z Along z, in cells.
     * @param seed The octave's seed.
     * @return The noise, 0 to 1.
     */
    public static float sample(@NonNull Kind kind, double x, double y, double z, long seed) {
        final int ix = (int) Math.floor(x);
        final int iy = (int) Math.floor(y);
        final int iz = (int) Math.floor(z);
        final float fx = (float) (x - ix);
        final float fy = (float) (y - iy);
        final float fz = (float) (z - iz);
        return switch (kind) {
            case VALUE -> {
                final float sx = fade(fx);
                final float sy = fade(fy);
                final float sz = fade(fz);
                final float[] corner = new float[8];
                for (int c = 0; c < 8; ++c) {
                    corner[c] =
                            Hash.unit(
                                    lattice(ix + (c & 1), iy + (c >> 1 & 1), iz + (c >> 2), seed));
                }
                yield lerp(
                        lerp(lerp(corner[0], corner[1], sx), lerp(corner[2], corner[3], sx), sy),
                        lerp(lerp(corner[4], corner[5], sx), lerp(corner[6], corner[7], sx), sy),
                        sz);
            }
            case GRADIENT -> gradient3(ix, iy, iz, fx, fy, fz, seed);
            case CELLS -> cells(x, y, z, seed, false);
            case SIMPLEX -> (float) Math.clamp(Simplex.noise(x, y, z, 0, seed) * 0.5 + 0.5, 0, 1);
            case WHITE -> Hash.unit(lattice(ix, iy, iz, seed));
            case RIDGED -> {
                final float g = gradient3(ix, iy, iz, fx, fy, fz, seed);
                final float ridge = 1 - Math.abs(g * 2 - 1);
                yield ridge * ridge;
            }
        };
    }

    /**
     * Noise in space summed over octaves, each with twice the cells, scaled back to 0..1.
     *
     * @param kind Which noise.
     * @param x Along x, in first-octave cells.
     * @param y Along y.
     * @param z Along z.
     * @param octaves How many octaves.
     * @param persistence How much each octave counts, compared to the one before.
     * @param seed The noise's seed.
     * @return The noise, 0 to 1.
     */
    public static float fractal(
            @NonNull Kind kind,
            double x,
            double y,
            double z,
            int octaves,
            float persistence,
            long seed) {
        float sum = 0;
        float total = 0;
        float amplitude = 1;
        for (int octave = 0; octave < octaves; ++octave) {
            final double scale = 1L << octave;
            sum +=
                    amplitude
                            * sample(
                                    kind, x * scale, y * scale, z * scale, Hash.mix(seed + octave));
            total += amplitude;
            amplitude *= persistence;
        }
        return total == 0 ? 0 : sum / total;
    }

    /**
     * 3D cell noise: the distance to the nearest random point, one per cell, or the second-nearest
     * minus the nearest, which is small along the edges between cells, for cracks and facets.
     *
     * @param x Along x, in cells.
     * @param y Along y.
     * @param z Along z.
     * @param seed The seed.
     * @param edges Whether to give second-nearest minus nearest.
     * @return The distance in cells, at most 1.
     */
    public static float cells(double x, double y, double z, long seed, boolean edges) {
        final int ix = (int) Math.floor(x);
        final int iy = (int) Math.floor(y);
        final int iz = (int) Math.floor(z);
        double nearest = Double.MAX_VALUE;
        double second = Double.MAX_VALUE;
        for (int dz = -1; dz <= 1; ++dz) {
            for (int dy = -1; dy <= 1; ++dy) {
                for (int dx = -1; dx <= 1; ++dx) {
                    final long bits = lattice(ix + dx, iy + dy, iz + dz, seed);
                    final long more = Hash.mix(bits);
                    final double px = ix + dx + Hash.unit(bits) - x;
                    final double py = iy + dy + Hash.unit(more) - y;
                    final double pz = iz + dz + Hash.unit(Hash.mix(more)) - z;
                    final double distance = px * px + py * py + pz * pz;
                    if (distance < nearest) {
                        second = nearest;
                        nearest = distance;
                    } else if (distance < second) {
                        second = distance;
                    }
                }
            }
        }
        final double value = edges ? Math.sqrt(second) - Math.sqrt(nearest) : Math.sqrt(nearest);
        return (float) Math.min(1, value);
    }

    /**
     * 3D gradient noise, scaled to 0..1.
     *
     * @param ix The cell along x.
     * @param iy The cell along y.
     * @param iz The cell along z.
     * @param fx Where in the cell along x, 0 to 1.
     * @param fy Along y.
     * @param fz Along z.
     * @param seed The seed.
     * @return The noise.
     */
    private static float gradient3(
            int ix, int iy, int iz, float fx, float fy, float fz, long seed) {
        final float[] corner = new float[8];
        for (int c = 0; c < 8; ++c) {
            final int cx = c & 1;
            final int cy = c >> 1 & 1;
            final int cz = c >> 2;
            final int[] g =
                    GRADIENTS_3D[(int) ((lattice(ix + cx, iy + cy, iz + cz, seed) >>> 33) % 12)];
            corner[c] = g[0] * (fx - cx) + g[1] * (fy - cy) + g[2] * (fz - cz);
        }
        final float sx = fade(fx);
        final float sy = fade(fy);
        final float sz = fade(fz);
        final float value =
                lerp(
                        lerp(lerp(corner[0], corner[1], sx), lerp(corner[2], corner[3], sx), sy),
                        lerp(lerp(corner[4], corner[5], sx), lerp(corner[6], corner[7], sx), sy),
                        sz);
        return Math.clamp(value * 0.5f + 0.5f, 0, 1);
    }

    /**
     * Random bits for a lattice point, wrapping at the tile.
     *
     * @param x The point across.
     * @param y The point down.
     * @param cellsX Where it wraps across.
     * @param cellsY Where it wraps down.
     * @param seed The seed.
     * @return The bits.
     */
    private static long lattice(int x, int y, int cellsX, int cellsY, long seed) {
        final long wrapped = Math.floorMod(x, cellsX) * 0x1F1F1F1FL + Math.floorMod(y, cellsY);
        return Hash.mix(seed ^ Hash.mix(wrapped));
    }

    /** What {@link #voronoi} gives, by index in its output. */
    public static final int F1 = 0;

    /** The distance to the second nearest point. */
    public static final int F2 = 1;

    /** The distance to the nearest cell border. */
    public static final int BORDER = 2;

    /** A random value for the nearest point's cell. */
    public static final int CELL_ID = 3;

    /**
     * Tiling Voronoi (Worley) cells at a point of the plane: the distances to the nearest and
     * second nearest scattered points, the exact distance to the border between the nearest cell
     * and its neighbors, and a random value per cell. Distances are in cells.
     *
     * @param u Across, in cells.
     * @param v Down, in cells.
     * @param cellsX Cells across the tile, where it wraps.
     * @param cellsY Cells down the tile.
     * @param seed The seed.
     * @param jitter How far points stray from their cell's middle, 0 (a grid) to 1 (anywhere in
     *     it).
     * @param out Gets F1, F2, the border distance and the cell's value, at {@link #F1}, {@link
     *     #F2}, {@link #BORDER} and {@link #CELL_ID}.
     */
    public static void voronoi(
            float u,
            float v,
            int cellsX,
            int cellsY,
            long seed,
            float jitter,
            float @NonNull [] out) {
        final int ix = (int) Math.floor(u);
        final int iy = (int) Math.floor(v);
        final float fx = u - ix;
        final float fy = v - iy;
        final float spread = Math.clamp(jitter, 0, 1);
        final int reach = 2;
        final int across = reach * 2 + 1;
        final float[] pointsX = new float[across * across];
        final float[] pointsY = new float[across * across];
        final long[] bits = new long[across * across];
        float first = Float.MAX_VALUE;
        float second = Float.MAX_VALUE;
        int nearest = 0;
        for (int dy = -reach; dy <= reach; ++dy) {
            for (int dx = -reach; dx <= reach; ++dx) {
                final int at = (dy + reach) * across + dx + reach;
                final long cell = lattice(ix + dx, iy + dy, cellsX, cellsY, seed);
                bits[at] = cell;
                pointsX[at] = dx + 0.5f + spread * (Hash.unit(cell) - 0.5f) - fx;
                pointsY[at] = dy + 0.5f + spread * (Hash.unit(Hash.mix(cell)) - 0.5f) - fy;
                final float distance = pointsX[at] * pointsX[at] + pointsY[at] * pointsY[at];
                if (distance < first) {
                    second = first;
                    first = distance;
                    nearest = at;
                } else if (distance < second) {
                    second = distance;
                }
            }
        }
        // The border with each neighbor is the line halfway between the two points
        float border = Float.MAX_VALUE;
        for (int at = 0; at < pointsX.length; ++at) {
            final float toX = pointsX[at] - pointsX[nearest];
            final float toY = pointsY[at] - pointsY[nearest];
            final float length = (float) Math.sqrt(toX * toX + toY * toY);
            if (length < 1e-6f) {
                continue;
            }
            final float midX = (pointsX[at] + pointsX[nearest]) * 0.5f;
            final float midY = (pointsY[at] + pointsY[nearest]) * 0.5f;
            border = Math.min(border, (midX * toX + midY * toY) / length);
        }
        out[F1] = (float) Math.sqrt(first);
        out[F2] = (float) Math.sqrt(second);
        out[BORDER] = Math.max(0, border);
        out[CELL_ID] = Hash.unit(Hash.mix(bits[nearest] ^ 0x1D1DL));
    }

    /**
     * Random bits for a point of the lattice in space.
     *
     * @param x The point along x.
     * @param y Along y.
     * @param z Along z.
     * @param seed The seed.
     * @return The bits.
     */
    private static long lattice(int x, int y, int z, long seed) {
        long h = Hash.mix(seed ^ 0x3D3D_3D3DL);
        h = Hash.mix(h ^ x);
        h = Hash.mix(h ^ y);
        return Hash.mix(h ^ z);
    }

    /**
     * A lattice point's slope toward a point.
     *
     * @param x The lattice point across.
     * @param y The lattice point down.
     * @param cellsX Where it wraps across.
     * @param cellsY Where it wraps down.
     * @param seed The seed.
     * @param dx How far across the point is from it.
     * @param dy How far down the point is from it.
     * @return The slope's value there.
     */
    private static float slope(
            int x, int y, int cellsX, int cellsY, long seed, float dx, float dy) {
        final double angle = Hash.unit(lattice(x, y, cellsX, cellsY, seed)) * 2 * Math.PI;
        return (float) (Math.cos(angle) * dx + Math.sin(angle) * dy);
    }

    /**
     * Perlin's fade curve.
     *
     * @param t 0 to 1.
     * @return The eased value.
     */
    private static float fade(float t) {
        return t * t * t * (t * (t * 6 - 15) + 10);
    }

    /**
     * Linear interpolation.
     *
     * @param a At 0.
     * @param b At 1.
     * @param t Where.
     * @return The value.
     */
    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }
}
