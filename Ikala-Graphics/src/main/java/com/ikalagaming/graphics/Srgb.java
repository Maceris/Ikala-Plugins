package com.ikalagaming.graphics;

/**
 * Converts between sRGB values, as image files and material colors hold them, and linear light,
 * with sRGB's exact piecewise curve. Decoding an 8-bit value and encoding it again gives the same
 * byte.
 *
 * <p>The functions on doubles take and give any value. Those on floats round differently in the
 * last bit, so code whose output is compared bit for bit has to stay with the ones it uses.
 */
public final class Srgb {
    /** The largest 8-bit value. */
    public static final int MAX_BYTE = 255;

    /** Linear values of each 8-bit sRGB value. */
    private static final float[] FROM_BYTE = new float[MAX_BYTE + 1];

    static {
        for (int i = 0; i <= MAX_BYTE; ++i) {
            FROM_BYTE[i] = (float) toLinear(i / (double) MAX_BYTE);
        }
    }

    /**
     * The linear value of an encoded one, in doubles.
     *
     * @param encoded The encoded value, from 0 to 1. It isn't clamped.
     * @return The linear value.
     */
    public static double toLinear(double encoded) {
        return encoded <= 0.040_45 ? encoded / 12.92 : Math.pow((encoded + 0.055) / 1.055, 2.4);
    }

    /**
     * The encoded value of a linear one, in doubles, the inverse of {@link #toLinear(double)}.
     *
     * @param linear The linear value, from 0 to 1. It isn't clamped.
     * @return The encoded value.
     */
    public static double fromLinear(double linear) {
        return linear <= 0.003_130_8 ? linear * 12.92 : 1.055 * Math.pow(linear, 1 / 2.4) - 0.055;
    }

    /**
     * The linear value of a stored 8-bit value.
     *
     * @param value The byte, 0 to {@link #MAX_BYTE}.
     * @return The linear value, 0 to 1.
     */
    public static float decodeByte(int value) {
        return FROM_BYTE[value];
    }

    /**
     * The 8-bit value that stores a linear value, clamped to 0 to 1.
     *
     * @param linear The linear value.
     * @return The byte, 0 to {@link #MAX_BYTE}.
     */
    public static int encodeByte(float linear) {
        return (int) Math.round(fromLinear(Math.clamp(linear, 0.0, 1.0)) * MAX_BYTE);
    }

    /**
     * Decode one channel to linear light, in floats.
     *
     * @param encoded The encoded value, clamped to 0 to 1.
     * @return The linear value.
     */
    public static float decode(float encoded) {
        final float c = Math.clamp(encoded, 0.0f, 1.0f);
        return c <= 0.040_45f ? c / 12.92f : (float) Math.pow((c + 0.055) / 1.055, 2.4);
    }

    /**
     * Encode one channel of linear light, in floats, the inverse of {@link #decode(float)}.
     *
     * @param linear The linear value, clamped to 0 to 1.
     * @return The encoded value.
     */
    public static float encode(float linear) {
        return encodeBright(Math.min(linear, 1.0f));
    }

    /**
     * Encode one channel of linear light that may be brighter than white, which then encodes past
     * 1.
     *
     * @param linear The linear value; below 0 counts as 0.
     * @return The encoded value.
     */
    public static float encodeBright(float linear) {
        if (linear <= 0.003_130_8f) {
            return Math.max(0, linear * 12.92f);
        }
        return (float) (1.055 * Math.pow(linear, 1 / 2.4) - 0.055);
    }

    /** Static helpers only. */
    private Srgb() {}
}
