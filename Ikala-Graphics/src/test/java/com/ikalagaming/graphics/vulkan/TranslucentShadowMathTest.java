package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.ShaderText;

import org.junit.jupiter.api.Test;

/** Shadows through see-through surfaces, from the moments of their depths. */
class TranslucentShadowMathTest {

    /** How close the shares must be to what lies in front, given the moments' bias. */
    private static final double TOLERANCE = 0.02;

    /**
     * The moments of surfaces at depths, each with its absorbance, over their total.
     *
     * @param depths Where each is.
     * @param absorbances How much each absorbs.
     * @return The normalized moments.
     */
    private static double[] momentsOf(double[] depths, double[] absorbances) {
        final double[] sum = new double[TranslucentShadowMath.MOMENTS];
        final double[] one = new double[TranslucentShadowMath.MOMENTS];
        double total = 0;
        for (int i = 0; i < depths.length; ++i) {
            TranslucentShadowMath.moments(absorbances[i], depths[i], one);
            for (int k = 0; k < one.length; ++k) {
                sum[k] += one[k];
            }
            total += absorbances[i];
        }
        for (int k = 0; k < sum.length; ++k) {
            sum[k] /= total;
        }
        return sum;
    }

    /** One pane: nothing of it in front of what is before it, all of it behind it. */
    @Test
    void testOnePane() {
        final double[] moments = momentsOf(new double[] {0.4}, new double[] {1});
        assertEquals(0, TranslucentShadowMath.shareInFront(moments, 0.3), TOLERANCE);
        assertEquals(1, TranslucentShadowMath.shareInFront(moments, 0.5), TOLERANCE);
    }

    /** Between two panes, only the first; behind both, both; before both, neither. */
    @Test
    void testTwoPanes() {
        final double[] moments = momentsOf(new double[] {0.3, 0.6}, new double[] {1, 3});
        assertEquals(0, TranslucentShadowMath.shareInFront(moments, 0.2), TOLERANCE);
        assertEquals(0.25, TranslucentShadowMath.shareInFront(moments, 0.45), TOLERANCE);
        assertEquals(1, TranslucentShadowMath.shareInFront(moments, 0.7), TOLERANCE);
    }

    /** The share in front never falls going deeper, through a spread of panes. */
    @Test
    void testShareGrowsWithDepth() {
        final double[] moments =
                momentsOf(new double[] {0.1, 0.35, 0.5, 0.8}, new double[] {0.5, 1, 2, 0.25});
        double last = 0;
        for (double depth = 0; depth <= 1; depth += 0.01) {
            final double share = TranslucentShadowMath.shareInFront(moments, depth);
            assertTrue(share >= last - 1e-9, "at " + depth);
            last = share;
        }
    }

    /**
     * A ball of smoke's absorbance and moments along a line match integrating its density along the
     * line, through the middle and off it.
     */
    @Test
    void testSmokeMatchesIntegration() {
        final double middle = 1.5;
        final double depth = 0.4;
        final double reach = 0.05;
        for (double left : new double[] {1, 0.6, 0.2}) {
            final double[] closed = new double[TranslucentShadowMath.MOMENTS];
            final double total =
                    TranslucentShadowMath.smokeMoments(middle, left, depth, reach, closed);
            // The density is (left - u^2)^2 along u, in radii, scaled so the middle line's
            // integral, 16/15, is its absorbance
            final double[] summed = new double[TranslucentShadowMath.MOMENTS];
            double absorbance = 0;
            final int steps = 20_000;
            final double half = Math.sqrt(left);
            final double du = 2 * half / steps;
            for (int i = 0; i < steps; ++i) {
                final double u = -half + (i + 0.5) * du;
                final double falloff = left - u * u;
                final double piece = middle * falloff * falloff * du * 15.0 / 16.0;
                absorbance += piece;
                double power = depth + reach * u;
                final double z = power;
                for (int k = 0; k < summed.length; ++k) {
                    summed[k] += piece * power;
                    power *= z;
                }
            }
            assertEquals(absorbance, total, 1e-6, "absorbance at " + left);
            for (int k = 0; k < summed.length; ++k) {
                assertEquals(summed[k], closed[k], 1e-6, "moment " + (k + 1) + " at " + left);
            }
        }
        final double[] off = new double[TranslucentShadowMath.MOMENTS];
        assertEquals(0, TranslucentShadowMath.smokeMoments(middle, 0, depth, reach, off), 0);
        assertEquals(0, off[3], 0);
    }

    /**
     * Inside a ball of smoke, about the part of it in front shades a point: none before it, about
     * half at its middle, all past it; and a pane in front still counts whole.
     */
    @Test
    void testSmokeShadowsItsOwnInside() {
        final double depth = 0.5;
        final double reach = 0.1;
        final double[] moments = new double[TranslucentShadowMath.MOMENTS];
        final double total = TranslucentShadowMath.smokeMoments(2, 1, depth, reach, moments);
        for (int k = 0; k < moments.length; ++k) {
            moments[k] /= total;
        }
        // The exact share in front through the ball's profile, (1 - u^2)^2 along u in radii
        for (int step = -14; step <= 14; ++step) {
            final double u = step / 10.0;
            final double at = Math.clamp(u, -1, 1);
            final double exact = (integral(at) - integral(-1)) / (2 * integral(1));
            final double medium =
                    TranslucentShadowMath.shareInFrontMedium(moments, depth + u * reach);
            assertEquals(exact, medium, 0.08, "medium share at " + u);
        }
        assertEquals(0.5, TranslucentShadowMath.shareInFrontMedium(moments, depth), 0.01);
        // The bound alone lags inside it, which is why media take the medium share
        assertTrue(TranslucentShadowMath.shareInFront(moments, depth) < 0.25);

        final double[] pane = new double[TranslucentShadowMath.MOMENTS];
        TranslucentShadowMath.moments(1, 0.2, pane);
        final double[] both = new double[TranslucentShadowMath.MOMENTS];
        TranslucentShadowMath.smokeMoments(2, 1, depth, reach, both);
        for (int k = 0; k < both.length; ++k) {
            both[k] = (both[k] + pane[k]) / (total + 1);
        }
        assertEquals(
                1 / (total + 1),
                TranslucentShadowMath.shareInFrontMedium(both, depth - 2 * reach),
                0.05);
        assertEquals(
                (1 + total / 2) / (total + 1),
                TranslucentShadowMath.shareInFrontMedium(both, depth),
                0.05);
    }

    /**
     * The integral of a smoke ball's profile along a line through its middle, from its middle to a
     * point, in radii.
     *
     * @param u The point, -1 to 1.
     * @return The integral of (1 - x^2)^2 from 0 to u.
     */
    private static double integral(double u) {
        return u - 2 * u * u * u / 3 + u * u * u * u * u / 5;
    }

    /**
     * Away from panes, the medium share agrees with the bound: all of one behind, none in front.
     */
    @Test
    void testMediumShareOnPanes() {
        final double[] moments = momentsOf(new double[] {0.3, 0.6}, new double[] {1, 3});
        assertEquals(0, TranslucentShadowMath.shareInFrontMedium(moments, 0.2), TOLERANCE);
        assertEquals(0.25, TranslucentShadowMath.shareInFrontMedium(moments, 0.45), TOLERANCE);
        assertEquals(1, TranslucentShadowMath.shareInFrontMedium(moments, 0.7), TOLERANCE);
    }

    /**
     * A pane passes what it doesn't cover, and its color of what it does: clear glass all, a red
     * pane red, a black one only its gaps.
     */
    @Test
    void testTransmittance() {
        assertEquals(1, TranslucentShadowMath.transmittance(1, 0.6), 1e-12);
        assertEquals(0.4, TranslucentShadowMath.transmittance(0, 0.6), 1e-12);
        assertEquals(0.4 + 0.6 * 0.8, TranslucentShadowMath.transmittance(0.8, 0.6), 1e-12);
        // Behind it, all of its absorbance counts
        final double absorbance = -Math.log(0.4);
        assertEquals(0.4, TranslucentShadowMath.transmittanceAt(absorbance, 1), 1e-12);
        assertEquals(1, TranslucentShadowMath.transmittanceAt(absorbance, 0), 1e-12);
    }

    /** The shader finds the shares in front from the moments in the same way. */
    @Test
    void testShaderFindsTheSameShares() {
        final ShaderText shadow = ShaderText.of("include/translucent_shadow.glsl");
        assertEquals(
                (float) TranslucentShadowMath.MOMENT_BIAS,
                shadow.constant("TRANSLUCENT_MOMENT_BIAS"));
        assertEquals(
                (float) TranslucentShadowMath.MIN_ABSORBANCE,
                shadow.constant("TRANSLUCENT_MIN_ABSORBANCE"));
        assertEquals(
                (float) TranslucentShadowMath.MIN_APART, shadow.constant("TRANSLUCENT_MIN_APART"));
        shadow.function("translucentRoots")
                .assertHas(
                        "b = mix(moments, vec4("
                                + TranslucentShadowMath.EVEN
                                + "),"
                                + " TRANSLUCENT_MOMENT_BIAS)",
                        "l32d22 = -b.x * b.y + b.z",
                        "d22 = -b.x * b.x + b.y",
                        "squaredVariance = -b.y * b.y + b.w",
                        "d33d22 = squaredVariance * d22 - l32d22 * l32d22",
                        "c.y -= b.x; c.z -= b.y + l32 * c.y; c.y *= inverseD22;"
                                + " c.z *= d22 / d33d22; c.y -= l32 * c.z; c.x -= dot(c.yz, b.xy);",
                        "root = sqrt(max(0, p * p * 0.25 - q))",
                        "z1 = -p * 0.5 - root",
                        "z2 = -p * 0.5 + root");
        shadow.function("translucentShareInFront")
                .assertHas(
                        "z2 < depth ? vec4(z1, depth, 1, 1)"
                                + " : (z1 < depth ? vec4(depth, z1, 0, 1) : vec4(0))",
                        "(pick.x * z2 - b.x * (pick.x + z2) + b.y)"
                                + " / ((z2 - pick.y) * (depth - z1))",
                        "clamp(pick.z + pick.w * quotient, 0, 1)");
        shadow.function("translucentWeight")
                .assertHas(
                        "(b.y - b.x * (other1 + other2) + other1 * other2)"
                                + " / ((at - other1) * (at - other2))");
        shadow.function("translucentShareInFrontMedium")
                .assertHas(
                        "min(abs(depth - z1), min(abs(depth - z2), abs(z2 - z1)))",
                        "(z1 < depth ? translucentWeight(b, z1, depth, z2) : 0)"
                                + " + (z2 < depth ? translucentWeight(b, z2, depth, z1) : 0)",
                        "clamp(least + 0.5 * translucentWeight(b, depth, z1, z2), 0, 1)");
    }

    /** The shaders drawing panes and smoke into the maps add the same moments. */
    @Test
    void testShadersAddTheSameMoments() {
        ShaderText.of("translucent_shadow.frag")
                .function("main")
                .assertHas(
                        "1 - alpha + alpha * clamp(color, 0, 1)",
                        "total * vec4(z, z2, z2 * z, z2 * z2)");
        ShaderText.of("smoke_shadow.frag")
                .function("main")
                .assertHas(
                        "* left * left * sqrt(left)",
                        "second = reach * reach * left / "
                                + TranslucentShadowMath.SMOKE_SECOND_MOMENT,
                        "fourth = reach * reach * reach * reach * left * left / "
                                + TranslucentShadowMath.SMOKE_FOURTH_MOMENT,
                        "absorbance * vec4(z, z2 + second, z2 * z + 3 * z * second,"
                                + " z2 * z2 + 6 * z2 * second + fourth)");
        ShaderText.of("include/lighting.glsl").assertHas("exp(-absorbance.rgb * share)");
    }
}
