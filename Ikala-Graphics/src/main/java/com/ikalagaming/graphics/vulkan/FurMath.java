package com.ikalagaming.graphics.vulkan;

import lombok.NonNull;
import org.joml.Vector3dc;

/**
 * The fur layer's strand field as {@code scene_fur.frag} marches it; keep them in step with this.
 *
 * <p>One strand grows in each cell of a grid in texture coordinates, {@code furDensity} cells to a
 * unit of texture. The cell's hash places the strand in its cell, sets its length, 0.75 to 1 of the
 * fur's, and decides whether it grows at all against the fur map's cover. A strand is a disc that
 * shrinks from its root to nothing at its tip and leans along the comb, more toward its tip. A ray
 * from the eye steps down through the layer from its top and stops in the first strand it meets.
 *
 * <p>This mirrors the march on a flat surface with no fur map: the comb runs along the texture's u,
 * and texture coordinates change the same amount a meter in every direction.
 */
public final class FurMath {

    /** How many steps a ray takes down through the layer. */
    public static final int STEPS = 8;

    /** The steepest a ray is taken to cross the layer at, the sine of its angle to the surface. */
    public static final double MIN_CROSSING = 0.25;

    /** The shortest a strand is, against the fur's length. */
    public static final double SHORTEST = 0.75;

    /** Converts an unsigned 32-bit hash to 0 up to 1. */
    private static final double UNIT = 4294967296.0;

    /** The third word of a cell's hash, the golden ratio's bits. */
    private static final int CELL_SALT = 0x9E3779B9;

    /**
     * The PCG hash of three words, after Jarzynski and Olano ("Hash Functions for GPU Rendering",
     * 2020), unsigned arithmetic in Java's ints.
     *
     * @param x The first word.
     * @param y The second word.
     * @param z The third word.
     * @return Three hashed words.
     */
    public static int[] pcg3d(int x, int y, int z) {
        x = x * 1664525 + 1013904223;
        y = y * 1664525 + 1013904223;
        z = z * 1664525 + 1013904223;
        x += y * z;
        y += z * x;
        z += x * y;
        x ^= x >>> 16;
        y ^= y >>> 16;
        z ^= z >>> 16;
        x += y * z;
        y += z * x;
        z += x * y;
        return new int[] {x, y, z};
    }

    /**
     * A cell's strand: its place in the cell along u and v, its length against the fur's, and
     * whether it grows, each 0 up to 1. It grows where the last is under the fur map's cover.
     *
     * @param cellU The cell's column.
     * @param cellV The cell's row.
     * @return The four values.
     */
    public static double[] strand(int cellU, int cellV) {
        final int[] h = pcg3d(cellU, cellV, CELL_SALT);
        final int[] g = pcg3d(h[0], h[1], h[2]);
        return new double[] {unit(h[0]), unit(h[1]), unit(h[2]), unit(g[0])};
    }

    /**
     * Where a ray meets the strands, on a flat surface.
     *
     * @param u The texture's u where the ray enters the layer's top.
     * @param v The texture's v there.
     * @param ray The unit direction of the ray in the surface's frame, x along u, y along v, z out of
     *     the surface; z must be below zero.
     * @param depth The fur's length, in meters.
     * @param uvPerMeter How much the texture coordinates change a meter along the surface.
     * @param density The strands a unit of texture, along each of u and v.
     * @param thickness The strands' width at the root, against their cell.
     * @param lean How far strands lean along the comb at their tips, against the fur's length.
     * @param jitter Where along the first step to start, 0 up to 1.
     * @return The height the ray met a strand at, above 0 at the skin up to 1 at the top, or -1 if
     *     it met none.
     */
    public static double hitHeight(
            double u,
            double v,
            @NonNull Vector3dc ray,
            double depth,
            double uvPerMeter,
            double density,
            double thickness,
            double lean,
            double jitter) {
        final double crossing = Math.max(-ray.z(), MIN_CROSSING);
        final double stepLength = depth / crossing / STEPS;
        final double leanLength = lean * depth;
        double t = stepLength * jitter;
        for (int i = 0; i < STEPS; ++i, t += stepLength) {
            final double h = 1 + ray.z() * t / depth;
            if (h <= 0 || h > 1) {
                break;
            }
            final double rootU = u + uvPerMeter * (ray.x() * t - leanLength * h * h);
            final double rootV = v + uvPerMeter * ray.y() * t;
            final double cellU = rootU * density;
            final double cellV = rootV * density;
            final int cu = (int) Math.floor(cellU);
            final int cv = (int) Math.floor(cellV);
            final double[] strand = strand(cu, cv);
            final double strandLength = SHORTEST + (1 - SHORTEST) * strand[2];
            if (h >= strandLength) {
                continue;
            }
            final double radius = 0.5 * thickness * (1 - h / strandLength);
            final double centerU = 0.5 + (strand[0] - 0.5) * (1 - thickness);
            final double centerV = 0.5 + (strand[1] - 0.5) * (1 - thickness);
            if (Math.hypot(cellU - cu - centerU, cellV - cv - centerV) < radius) {
                return h;
            }
        }
        return -1;
    }

    /** An unsigned 32-bit word as 0 up to 1. */
    private static double unit(int word) {
        return Integer.toUnsignedLong(word) / UNIT;
    }

    private FurMath() {}
}
