package com.ikalagaming.graphics.vulkan.ultra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.ShaderText;

import org.junit.jupiter.api.Test;

/** Tests for {@link BurleyMath}. */
class BurleyMathTest {

    /** All the light comes back out somewhere, none of it at no distance. */
    @Test
    void testBeyondEnds() {
        assertEquals(1.0, BurleyMath.beyond(0), 1e-12);
        assertTrue(BurleyMath.beyond(60) < 1e-8);
    }

    /** The radius a share is past undoes the share past a radius. */
    @Test
    void testRadiusInvertsBeyond() {
        for (double x = 0.001; x < 40; x *= 1.7) {
            assertEquals(x, BurleyMath.radius(BurleyMath.beyond(x)), 1e-6 * Math.max(1, x));
        }
        assertEquals(0.0, BurleyMath.radius(1.0), 1e-9);
    }

    /** The radius's density is how fast the share beyond falls. */
    @Test
    void testDensityIsSlope() {
        final double d = 0.03;
        for (double r = 0.001; r < 0.5; r *= 1.5) {
            final double h = 1e-7;
            final double slope =
                    (BurleyMath.beyond((r - h) / d) - BurleyMath.beyond((r + h) / d)) / (2 * h);
            assertEquals(slope, BurleyMath.radialDensity(r, d), 1e-5 * slope + 1e-9);
        }
    }

    /** The profile sums to 1 over the plane: its integral of 2 pi r R(r) dr. */
    @Test
    void testProfileNormalized() {
        final double d = 0.05;
        double sum = 0;
        final double step = 1e-5;
        for (double r = step / 2; r < 60 * d; r += step) {
            sum += 2 * Math.PI * r * BurleyMath.profile(r, d) * step;
        }
        assertEquals(1.0, sum, 1e-4);
    }

    /** What lies past the reach samples stop at is small. */
    @Test
    void testReachKeepsMostLight() {
        final double left = BurleyMath.beyond(BurleyMath.REACH);
        assertTrue(left < 0.015, "Past the reach: " + left);
    }

    /** The shader samples the same profile, to the same reach. */
    @Test
    void testShaderHasTheSameMath() {
        final ShaderText scatter = ShaderText.of("include/ultra/rt_scatter.glsl");
        assertEquals(BurleyMath.REACH, scatter.constant("RT_SCATTER_REACH"));
        scatter.assertHas(
                "RT_SCATTER_KEPT = 1 - (0.25 * exp(-RT_SCATTER_REACH)"
                        + " + 0.75 * exp(-RT_SCATTER_REACH / 3))");
        scatter.function("burleyRadius")
                .assertHas(
                        "root = sqrt(4 * share * share + 1)",
                        // The second cube root is of a negative number, so it is turned around
                        "pow(2 * share + root, 1 / 3) - pow(root - 2 * share, 1 / 3)",
                        "return -3 * log(");
        scatter.function("burleyRadialDensity")
                .assertHas("(exp(-r / d) + exp(-r / (3 * d))) / (4 * d)");
        scatter.function("rtScatter").assertHas("burleyRadialDensity(apart, d) / (2 * PI * apart)");
    }
}
