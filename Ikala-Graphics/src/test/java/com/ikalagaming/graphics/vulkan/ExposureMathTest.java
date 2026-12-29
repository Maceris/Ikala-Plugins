package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.scene.LightUnits;

import org.junit.jupiter.api.Test;

/** Tests for {@link ExposureMath}. */
class ExposureMathTest {

    /** How close a metered log2 luminance comes to the truth: half a bin. */
    private static final double HALF_BIN =
            (ExposureMath.MAX_LOG2_LUMINANCE - ExposureMath.MIN_LOG2_LUMINANCE)
                    / (ExposureMath.HISTOGRAM_BINS - 2.0)
                    / 2;

    private static int[] histogramOf(float... luminances) {
        final int[] bins = new int[ExposureMath.HISTOGRAM_BINS];
        for (float luminance : luminances) {
            bins[ExposureMath.binOf(luminance)] += 1;
        }
        return bins;
    }

    @Test
    void anEvenSceneMetersItsLuminance() {
        final float[] pixels = new float[1000];
        java.util.Arrays.fill(pixels, 0.5f);
        final double metered = ExposureMath.meter(histogramOf(pixels));
        assertEquals(-1, metered, HALF_BIN + 1e-6);
    }

    /** A bright day shows at middle gray, as the reference pre-exposure's exposure of 1 did. */
    @Test
    void aBrightDayShowsAtMiddleGray() {
        final double exposure = ExposureMath.exposure(ExposureMath.FULL_LUMINANCE);
        assertEquals(LightUnits.REFERENCE_PRE_EXPOSURE, exposure, 1e-9);
        assertEquals(
                ExposureMath.MIDDLE_GRAY,
                exposure * Math.pow(2, ExposureMath.FULL_LUMINANCE),
                1e-6);
    }

    /**
     * A scene some stops dimmer than a bright day shows a quarter of those stops darker: a lamp-lit
     * room ten stops down shows two and a half down.
     */
    @Test
    void dimmerScenesShowPartlyDarker() {
        final double day = ExposureMath.FULL_LUMINANCE;
        final double room = day - 10;
        final double shownDay = ExposureMath.exposure(day) * Math.pow(2, day);
        final double shownRoom = ExposureMath.exposure(room) * Math.pow(2, room);
        assertEquals(-2.5, Math.log(shownRoom / shownDay) / Math.log(2), 1e-6);
    }

    /**
     * The curve is the one Lotomation's sky light made by hand, with its pre-exposure rising at
     * night and a compensation taking out what the eye wouldn't adapt to: night looks as it did.
     */
    @Test
    void nightLooksAsTheSkyLightMadeIt() {
        final double reference = LightUnits.REFERENCE_PRE_EXPOSURE;
        // A moonlit field, adapted to; the old pre-exposure was 40,000 times the reference
        final double adapted = Math.log(0.024) / Math.log(2);
        final double pre = 40_000;
        final double relative =
                Math.pow(
                        2,
                        (Math.log(0.18) / Math.log(2)
                                        - (adapted + Math.log(reference * pre) / Math.log(2)))
                                * 0.75);
        final double old = reference * pre * relative * Math.pow(pre, -0.25);
        assertEquals(1, ExposureMath.exposure(adapted) / old, 1e-4);
    }

    @Test
    void theDarkestHalfAndTheBrightestFewAreLeftOut() {
        // Half black shadow, most of the rest at 1, a few dazzling highlights
        final float[] pixels = new float[1000];
        for (int i = 0; i < pixels.length; ++i) {
            pixels[i] = i < 500 ? 0.001f : i < 980 ? 1 : 1000;
        }
        final double metered = ExposureMath.meter(histogramOf(pixels));
        assertEquals(0, metered, HALF_BIN + 1e-6, "Only the pixels at 1 are metered");
        assertTrue(Double.isNaN(ExposureMath.meter(histogramOf(0, 0, 0))), "Black isn't metered");
    }

    @Test
    void theEyeAdaptsFasterToLight() {
        final double brighter = ExposureMath.adapt(0, 4, 0.1);
        final double darker = ExposureMath.adapt(4, 0, 0.1);
        assertTrue(brighter > 0 && brighter < 4, "Part of the way up: " + brighter);
        assertTrue(darker > 0 && darker < 4, "Part of the way down: " + darker);
        assertTrue(brighter > 4 - darker, "Up faster than down");
        // Over a long time it gets there
        double adapted = 0;
        for (int frame = 0; frame < 600; ++frame) {
            adapted = ExposureMath.adapt(adapted, -6, 1 / 60.0);
        }
        assertEquals(-6, adapted, 0.01);
    }

    /** Past the darkest and brightest luminances adapted to, the exposure stops changing. */
    @Test
    void adaptationHasLimits() {
        assertEquals(
                ExposureMath.exposure(ExposureMath.MIN_ADAPTED), ExposureMath.exposure(-30), 1e-12);
        assertEquals(
                ExposureMath.exposure(ExposureMath.MAX_ADAPTED), ExposureMath.exposure(30), 1e-12);
    }

    /**
     * The pre-exposure draws the adapted scene at the same value however bright, within limits:
     * never under the reference, never over the most, and never so much that the sun passes what
     * half floats hold.
     */
    @Test
    void preExposureFollowsTheEye() {
        final double room = Math.log(3) / Math.log(2);
        final float pre = ExposureMath.preExposure(room, 0);
        assertEquals(ExposureMath.PRE_EXPOSED_ADAPTED, pre * 3, 1e-6);
        assertEquals(
                LightUnits.REFERENCE_PRE_EXPOSURE,
                ExposureMath.preExposure(ExposureMath.FULL_LUMINANCE, 0),
                1e-12,
                "A bright day keeps the reference");
        assertEquals(ExposureMath.MAX_PRE_EXPOSURE, ExposureMath.preExposure(-30, 0), 1e-6);
        final float sunny = ExposureMath.preExposure(room, LightUnits.DAYLIGHT_LUX);
        assertEquals(
                ExposureMath.MAX_PRE_EXPOSED_DIRECTIONAL, sunny * LightUnits.DAYLIGHT_LUX, 1e-3);
    }

    /** The pre-exposure moves no faster than its limit, so history buffers keep up. */
    @Test
    void preExposureMovesSlowly() {
        assertEquals(8, ExposureMath.followPreExposure(Float.NaN, 8, 0.1), 1e-6, "Starts at once");
        final float step = ExposureMath.followPreExposure(1, 1024, 0.5);
        assertEquals(Math.pow(2, ExposureMath.PRE_EXPOSURE_STOPS_PER_SECOND * 0.5), step, 1e-4);
        assertEquals(0.5, ExposureMath.followPreExposure(1, 0.5f, 10), 1e-6, "Stops on it");
    }
}
