package com.ikalagaming.converter.texgraph;

import com.ikalagaming.graphics.Srgb;

import lombok.NonNull;
import org.jetbrains.annotations.Nullable;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import javax.imageio.ImageIO;

/**
 * A base color's average in linear light, the number a block's look is matched to a real material's
 * albedo by, and the check against a graph's target. Pixels less than half opaque are left out, as
 * material thumbnails leave them out, so a cutout is measured by what is drawn.
 */
public final class Albedo {
    /** How far off each channel may be, as a part of its target, when the graph sets none. */
    public static final float DEFAULT_TOLERANCE = 0.15f;

    /** How far off a channel may always be, so dark channels aren't held to nothing. */
    public static final float ABSOLUTE_SLACK = 0.005f;

    /** The least alpha a pixel needs to count, of 255. */
    private static final int MIN_ALPHA = 128;

    /**
     * An average.
     *
     * @param rgb Linear red, green and blue.
     * @param coverage The part of the pixels that counted.
     */
    public record Average(float @NonNull [] rgb, float coverage) {
        /**
         * The luminance, as one overall albedo.
         *
         * @return The luminance.
         */
        public float luminance() {
            return PlaneViews.luminance(rgb);
        }

        /**
         * The average as text, like {@code 0.170, 0.160, 0.140 (luminance 0.161)}.
         *
         * @return The text.
         */
        @Override
        public String toString() {
            return number(rgb[0])
                    + ", "
                    + number(rgb[1])
                    + ", "
                    + number(rgb[2])
                    + " (luminance "
                    + number(luminance())
                    + (coverage < 1 ? ", " + Math.round(coverage * 100) + "% of pixels opaque" : "")
                    + ")";
        }
    }

    /** Not made. */
    private Albedo() {}

    /**
     * The average of a stored sRGB color image.
     *
     * @param image The image.
     * @return The average, or null if no pixel is opaque enough.
     */
    public static @Nullable Average of(@NonNull BufferedImage image) {
        final double[] sums = new double[3];
        int counted = 0;
        final int pixels = image.getWidth() * image.getHeight();
        for (int y = 0; y < image.getHeight(); ++y) {
            for (int x = 0; x < image.getWidth(); ++x) {
                final int argb = image.getRGB(x, y);
                if (image.getColorModel().hasAlpha() && argb >>> 24 < MIN_ALPHA) {
                    continue;
                }
                sums[0] += Srgb.decodeByte((argb >> 16) & Srgb.MAX_BYTE);
                sums[1] += Srgb.decodeByte((argb >> 8) & Srgb.MAX_BYTE);
                sums[2] += Srgb.decodeByte(argb & Srgb.MAX_BYTE);
                ++counted;
            }
        }
        if (counted == 0) {
            return null;
        }
        return new Average(
                new float[] {
                    (float) (sums[0] / counted),
                    (float) (sums[1] / counted),
                    (float) (sums[2] / counted)
                },
                (float) counted / pixels);
    }

    /**
     * The average of a color image file.
     *
     * @param file The PNG.
     * @return The average, or null if no pixel is opaque enough.
     * @throws IOException If it can't be read.
     */
    public static @Nullable Average of(@NonNull Path file) throws IOException {
        final BufferedImage image;
        try (var in = Files.newInputStream(file)) {
            image = ImageIO.read(in);
        }
        if (image == null) {
            throw new IOException(file + " isn't an image");
        }
        return of(image);
    }

    /**
     * What is wrong with an average against a target, if anything.
     *
     * @param average The average.
     * @param target The target red, green and blue.
     * @param tolerance How far off each channel may be, as a part of its target, or null for {@link
     *     #DEFAULT_TOLERANCE}.
     * @return Null when every channel is close enough, else a message naming the channels off.
     */
    public static @Nullable String check(
            @NonNull Average average, float @NonNull [] target, @Nullable Float tolerance) {
        final float part = tolerance == null ? DEFAULT_TOLERANCE : tolerance;
        final StringBuilder off = new StringBuilder();
        final String names = "rgb";
        for (int c = 0; c < 3; ++c) {
            final float allowed = Math.abs(target[c]) * part + ABSOLUTE_SLACK;
            final float difference = average.rgb()[c] - target[c];
            if (Math.abs(difference) > allowed) {
                if (!off.isEmpty()) {
                    off.append(", ");
                }
                off.append(names.charAt(c))
                        .append(difference > 0 ? " high by " : " low by ")
                        .append(Math.round(Math.abs(difference) / Math.max(target[c], 1e-6f) * 100))
                        .append('%');
            }
        }
        if (off.isEmpty()) {
            return null;
        }
        final float scale = PlaneViews.luminance(target) / Math.max(1e-6f, average.luminance());
        return "average "
                + average
                + " is off the albedo "
                + number(target[0])
                + ", "
                + number(target[1])
                + ", "
                + number(target[2])
                + ": "
                + off
                + "; scaling the color by "
                + String.format(Locale.ROOT, "%.2f", scale)
                + " would match its luminance";
    }

    /**
     * A value with three places.
     *
     * @param value The value.
     * @return The text.
     */
    static String number(float value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }
}
