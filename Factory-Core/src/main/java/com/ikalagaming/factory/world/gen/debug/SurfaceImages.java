package com.ikalagaming.factory.world.gen.debug;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.gen.WorldType;
import com.ikalagaming.factory.world.gen.density.DensityNode;
import com.ikalagaming.factory.world.gen.density.EvalCache;

import lombok.NonNull;

import java.util.Map;

/**
 * Top-down pictures of the ground: each pixel looks down from the slice's height to the first solid
 * terrain, and is colored by the biome there, shaded by slope, with water drawn over it darkening
 * with depth. Landforms show as relief and biomes as colors, at any scale, without generating
 * chunks. The terrain is the world type's density sampled exactly, not interpolated, so it can
 * differ from generated blocks by a block or two.
 */
public final class SurfaceImages {

    /** The ID a pixel gets where nothing solid lies within reach below it. */
    public static final String NOTHING = "nothing";

    /** How far below the slice's height the search reaches, in blocks. */
    public static final int DEPTH = 4096;

    /** How far apart the first, coarse samples down a column are, in blocks. */
    private static final int STEP = 8;

    /** How far up water is followed to find its surface, in blocks. */
    private static final int MAX_WATER = 4096;

    /** How far apart the samples up through water are, in blocks. */
    private static final int WATER_STEP = 16;

    /** Water's color. */
    private static final int WATER = 0x2f6fb0;

    /** Water's color where it is deepest. */
    private static final int DEEP_WATER = 0x0b1f45;

    /** Water at least this deep gets the deepest color, in blocks. */
    private static final double DEEPEST = 1200;

    /** How strongly slopes shade. */
    private static final double SHADE_STRENGTH = 1.5;

    /** The darkest a slope is shaded. */
    private static final double SHADE_MIN = 0.45;

    /** The brightest a slope is shaded. */
    private static final double SHADE_MAX = 1.35;

    /** Contour lines every this many blocks of height. */
    private static final double CONTOUR = 250;

    /** How much a contour line darkens. */
    private static final double CONTOUR_SHADE = 0.8;

    /** The largest value of a color channel. */
    private static final int CHANNEL_MAX = 255;

    /** Bits to shift for red. */
    private static final int RED_SHIFT = 16;

    /** Bits to shift for green. */
    private static final int GREEN_SHIFT = 8;

    /**
     * One pixel of a surface picture.
     *
     * @param ground The first open position above the ground, or NaN where there is none.
     * @param water How deep water stands over it, in blocks; 0 for none.
     * @param biome The biome at the open position, or {@link #NOTHING}.
     */
    public record Pixel(double ground, double water, @NonNull String biome) {}

    /**
     * Look down a column for the ground.
     *
     * @param debug The world generation.
     * @param x The column's x.
     * @param top The height to look down from.
     * @param z The column's z.
     * @param cache A cache for this column, or null.
     * @return What lies there.
     */
    public static Pixel sample(
            @NonNull WorldgenDebug debug, double x, double top, double z, EvalCache cache) {
        final WorldType type = debug.getGenerator().getWorldType();
        final DensityNode terrain = type.density();
        final double bx = Math.floor(x);
        final double bz = Math.floor(z);
        double ground = Double.NaN;
        double y = Math.floor(top);
        if (terrain.value(bx, y, bz, cache) > 0) {
            ground = y + 1;
        } else {
            for (double probe = y - STEP; probe >= y - DEPTH; probe -= STEP) {
                if (terrain.value(bx, probe, bz, cache) > 0) {
                    double solid = probe;
                    double open = probe + STEP;
                    while (open - solid > 1) {
                        final double middle = Math.floor((solid + open) / 2);
                        if (terrain.value(bx, middle, bz, cache) > 0) {
                            solid = middle;
                        } else {
                            open = middle;
                        }
                    }
                    ground = open;
                    break;
                }
            }
        }
        if (Double.isNaN(ground)) {
            return new Pixel(Double.NaN, 0, NOTHING);
        }
        final long lx = (long) bx;
        final long lz = (long) bz;
        double water = 0;
        if (isFluid(type, lx, (long) ground, lz, cache)) {
            double surface = ground;
            while (surface - ground < MAX_WATER
                    && isFluid(type, lx, (long) surface + WATER_STEP, lz, cache)) {
                surface += WATER_STEP;
            }
            water = Math.max(1, surface - ground + 1);
        }
        return new Pixel(ground, water, debug.biomeAt(bx, ground, bz).chosen());
    }

    /**
     * Whether a position fills with fluid.
     *
     * @param type The world type.
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @param cache A cache, or null.
     * @return True if open space there would hold fluid.
     */
    private static boolean isFluid(WorldType type, long x, long y, long z, EvalCache cache) {
        final Block fluid = type.fluids().fluidAt(x, y, z, cache);
        return fluid != null;
    }

    /**
     * Color a whole picture.
     *
     * @param width The width in pixels.
     * @param height The height in pixels.
     * @param ground Each pixel's ground height, NaN where there is none.
     * @param water How deep water stands at each pixel; 0 for none.
     * @param biomes Each pixel's biome.
     * @param scale Blocks per pixel.
     * @param palette Packed RGB colors for biomes; others get hashed colors.
     * @return Packed RGB colors.
     */
    public static int[] colorize(
            int width,
            int height,
            double @NonNull [] ground,
            double @NonNull [] water,
            @NonNull String @NonNull [] biomes,
            double scale,
            @NonNull Map<String, Integer> palette) {
        final int[] rgb = new int[width * height];
        for (int row = 0; row < height; ++row) {
            for (int column = 0; column < width; ++column) {
                final int index = row * width + column;
                final double h = ground[index];
                if (Double.isNaN(h)) {
                    rgb[index] = Colormaps.AIR;
                    continue;
                }
                if (water[index] > 0) {
                    final double t = Math.min(1, water[index] / DEEPEST);
                    rgb[index] = mix(WATER, DEEP_WATER, Math.sqrt(t));
                    continue;
                }
                // Light from the north-west: ground rising toward it is lit
                final double west = at(ground, width, height, column - 1, row, h);
                final double east = at(ground, width, height, column + 1, row, h);
                final double north = at(ground, width, height, column, row - 1, h);
                final double south = at(ground, width, height, column, row + 1, h);
                final double slope = ((west - east) + (north - south)) / (2 * scale);
                double shade = Math.clamp(1 + SHADE_STRENGTH * slope / 2, SHADE_MIN, SHADE_MAX);
                if (Math.floor(h / CONTOUR) != Math.floor(east / CONTOUR)
                        || Math.floor(h / CONTOUR) != Math.floor(south / CONTOUR)) {
                    shade *= CONTOUR_SHADE;
                }
                final String biome = biomes[index];
                rgb[index] =
                        shade(palette.getOrDefault(biome, Colormaps.categorical(biome)), shade);
            }
        }
        return rgb;
    }

    /**
     * A neighbor's ground height, or a fallback off the edge or where there is none.
     *
     * @param ground The heights.
     * @param width The width.
     * @param height The height.
     * @param column The neighbor's column.
     * @param row The neighbor's row.
     * @param fallback The height to use instead.
     * @return The height.
     */
    private static double at(
            double[] ground, int width, int height, int column, int row, double fallback) {
        if (column < 0 || row < 0 || column >= width || row >= height) {
            return fallback;
        }
        final double h = ground[row * width + column];
        return Double.isNaN(h) ? fallback : h;
    }

    /**
     * Scale a color's brightness.
     *
     * @param color Packed RGB.
     * @param factor How much brighter.
     * @return The shaded color.
     */
    private static int shade(int color, double factor) {
        final int r = (int) Math.min(CHANNEL_MAX, ((color >> RED_SHIFT) & CHANNEL_MAX) * factor);
        final int g = (int) Math.min(CHANNEL_MAX, ((color >> GREEN_SHIFT) & CHANNEL_MAX) * factor);
        final int b = (int) Math.min(CHANNEL_MAX, (color & CHANNEL_MAX) * factor);
        return (r << RED_SHIFT) | (g << GREEN_SHIFT) | b;
    }

    /**
     * Mix two colors.
     *
     * @param from The color at 0.
     * @param to The color at 1.
     * @param t How far from one to the other.
     * @return The mixed color.
     */
    private static int mix(int from, int to, double t) {
        int out = 0;
        for (int shift = 0; shift <= RED_SHIFT; shift += GREEN_SHIFT) {
            final int a = (from >> shift) & CHANNEL_MAX;
            final int b = (to >> shift) & CHANNEL_MAX;
            out |= ((int) Math.round(a + (b - a) * t)) << shift;
        }
        return out;
    }

    private SurfaceImages() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
