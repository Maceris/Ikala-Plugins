package com.ikalagaming.graphics.vulkan;

import com.ikalagaming.graphics.scene.LightUnits;

import lombok.NonNull;

/**
 * Automatic exposure as {@code auto_exposure.comp} works it out; keep them in step with this.
 *
 * <p>The scene's luminance before tone mapping, in cd/m^2 with the pre-exposure taken out, is
 * counted in a histogram of its log2, bin 0 for pixels too dark to matter. The average log2
 * luminance of the pixels between two percentiles, leaving out the darkest half and the brightest
 * few, is what an eye adapts to, over time, faster toward brighter than darker. The exposure takes
 * {@link #ADAPTATION} of the stops between that adapted luminance and a bright day's away, so a
 * room lit by lamps or a moonlit night shows darker than a sunny day, as it looks to a partly
 * adapted eye, but nowhere near as much darker as it is.
 *
 * <p>Since what the eye adapts to is absolute, the pre-exposure can follow it: {@link #preExposure}
 * keeps the adapted scene at about the same values on the GPU however bright it is, so dim rooms
 * and nights keep the half floats' precision.
 */
public final class ExposureMath {

    /** How many bins the histogram has, bin 0 for pixels too dark to meter. */
    public static final int HISTOGRAM_BINS = 256;

    /** The darkest log2 luminance metered, in cd/m^2: well under a moonless night's ground. */
    public static final float MIN_LOG2_LUMINANCE = -16;

    /**
     * The brightest log2 luminance metered; brighter pixels, like the sun, count in the last bin.
     */
    public static final float MAX_LOG2_LUMINANCE = 18;

    /** The fraction of metered pixels, darkest first, left out. */
    public static final float LOW_PERCENTILE = 0.5f;

    /** The fraction of metered pixels, darkest first, past which the brightest are left out. */
    public static final float HIGH_PERCENTILE = 0.95f;

    /** The luminance, after exposure, that a scene adapted to {@link #FULL_LUMINANCE} shows at. */
    public static final float MIDDLE_GRAY = 0.18f;

    /**
     * The log2 luminance, in cd/m^2, of a scene shown at middle gray: a bright sunny day, at which
     * the reference pre-exposure's exposure is 1. Dimmer scenes show darker by {@code 1 -} {@link
     * #ADAPTATION} of their stops below it.
     */
    public static final float FULL_LUMINANCE =
            (float) (Math.log(MIDDLE_GRAY / LightUnits.REFERENCE_PRE_EXPOSURE) / Math.log(2));

    /**
     * How much of the difference from a bright day, in stops, the exposure takes away: 1 would make
     * every scene average middle gray, a dim forest as bright as a sunlit field.
     */
    public static final float ADAPTATION = 0.75f;

    /**
     * How fast the eye adapts toward a brighter scene: the fraction of the way left it covers in a
     * second is 1 - e^-speed.
     */
    public static final float SPEED_UP = 3;

    /** How fast the eye adapts toward a darker scene, slower, as eyes do. */
    public static final float SPEED_DOWN = 1;

    /**
     * The darkest log2 luminance adapted to, in cd/m^2: past a moonless night the eye adapts no
     * further.
     */
    public static final float MIN_ADAPTED = -15;

    /** The brightest log2 luminance adapted to, in cd/m^2: past sunlit snow, no further. */
    public static final float MAX_ADAPTED = 18;

    /**
     * The value the adapted luminance is drawn at on the GPU, the pre-exposure's aim: small enough
     * that a lamp or a torch flame in a dark view stays well inside what half floats hold.
     */
    public static final float PRE_EXPOSED_ADAPTED = 0.03f;

    /** The most pre-exposure, which a moonless night reaches. */
    public static final float MAX_PRE_EXPOSURE = 128;

    /**
     * The most the directional light's illuminance, in lux, may come to on the GPU: a pre-exposure
     * for a dim room must not take sunlight, or the sun's disk, past what half floats hold when the
     * sun is out through a window.
     */
    public static final float MAX_PRE_EXPOSED_DIRECTIONAL = 100;

    /** How fast the pre-exposure follows the eye, in stops a second, so history buffers keep up. */
    public static final float PRE_EXPOSURE_STOPS_PER_SECOND = 2;

    /**
     * The bin a luminance falls in.
     *
     * @param luminance The luminance.
     * @return The bin.
     */
    public static int binOf(float luminance) {
        if (luminance < Math.pow(2, MIN_LOG2_LUMINANCE)) {
            return 0;
        }
        final double t =
                (Math.log(luminance) / Math.log(2) - MIN_LOG2_LUMINANCE)
                        / (MAX_LOG2_LUMINANCE - MIN_LOG2_LUMINANCE);
        return (int) (Math.clamp(t, 0, 1) * (HISTOGRAM_BINS - 2) + 1);
    }

    /**
     * The log2 luminance a bin stands for, its middle.
     *
     * @param bin The bin, from 1.
     * @return The log2 luminance.
     */
    public static float log2LuminanceOf(int bin) {
        final float t = (bin - 0.5f) / (HISTOGRAM_BINS - 2);
        return MIN_LOG2_LUMINANCE + t * (MAX_LOG2_LUMINANCE - MIN_LOG2_LUMINANCE);
    }

    /**
     * The average log2 luminance between the percentiles.
     *
     * @param bins The histogram.
     * @return The average, or NaN if nothing was metered.
     */
    public static double meter(int @NonNull [] bins) {
        double total = 0;
        for (int bin = 1; bin < HISTOGRAM_BINS; ++bin) {
            total += bins[bin];
        }
        final double low = LOW_PERCENTILE * total;
        final double high = HIGH_PERCENTILE * total;
        double below = 0;
        double weighted = 0;
        double kept = 0;
        for (int bin = 1; bin < HISTOGRAM_BINS; ++bin) {
            final double above = below + bins[bin];
            final double inside = Math.max(Math.min(above, high) - Math.max(below, low), 0);
            weighted += inside * log2LuminanceOf(bin);
            kept += inside;
            below = above;
        }
        return kept > 0 ? weighted / kept : Double.NaN;
    }

    /**
     * Move the adapted luminance toward the target, over a frame.
     *
     * @param adapted The adapted log2 luminance.
     * @param target The metered log2 luminance.
     * @param seconds The frame's length.
     * @return The new adapted log2 luminance.
     */
    public static double adapt(double adapted, double target, double seconds) {
        final double speed = target > adapted ? SPEED_UP : SPEED_DOWN;
        return adapted + (target - adapted) * (1 - Math.exp(-seconds * speed));
    }

    /**
     * The exposure for an adapted luminance.
     *
     * @param adapted The adapted log2 luminance, in cd/m^2.
     * @return What luminance in cd/m^2 is multiplied by, before compensation; divided by the
     *     pre-exposure, what the drawn scene color is.
     */
    public static double exposure(double adapted) {
        final double stops =
                (FULL_LUMINANCE - Math.clamp(adapted, MIN_ADAPTED, MAX_ADAPTED)) * ADAPTATION;
        return LightUnits.REFERENCE_PRE_EXPOSURE * Math.pow(2, stops);
    }

    /**
     * The pre-exposure for an adapted luminance: one that draws it at {@link #PRE_EXPOSED_ADAPTED},
     * but never less than the reference one, more than {@link #MAX_PRE_EXPOSURE}, or so much that
     * the directional light passes {@link #MAX_PRE_EXPOSED_DIRECTIONAL}.
     *
     * @param adapted The adapted log2 luminance, in cd/m^2.
     * @param directionalLux The directional light's illuminance, in lux, 0 for none.
     * @return The pre-exposure.
     */
    public static float preExposure(double adapted, float directionalLux) {
        double wanted = PRE_EXPOSED_ADAPTED / Math.pow(2, adapted);
        if (directionalLux > 0) {
            wanted = Math.min(wanted, MAX_PRE_EXPOSED_DIRECTIONAL / directionalLux);
        }
        return (float)
                Math.clamp(wanted, LightUnits.REFERENCE_PRE_EXPOSURE, (double) MAX_PRE_EXPOSURE);
    }

    /**
     * Move the pre-exposure toward what it should be, no faster than {@link
     * #PRE_EXPOSURE_STOPS_PER_SECOND}.
     *
     * @param current The pre-exposure now, or 0 for none yet.
     * @param wanted What it should be.
     * @param seconds The time since it last moved.
     * @return The new pre-exposure.
     */
    public static float followPreExposure(float current, float wanted, double seconds) {
        if (Float.isNaN(current) || current <= 0) {
            return wanted;
        }
        final double stops = Math.log(wanted / current) / Math.log(2);
        final double most = PRE_EXPOSURE_STOPS_PER_SECOND * seconds;
        return (float) (current * Math.pow(2, Math.clamp(stops, -most, most)));
    }

    /** Private constructor so this class is not instantiated. */
    private ExposureMath() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
