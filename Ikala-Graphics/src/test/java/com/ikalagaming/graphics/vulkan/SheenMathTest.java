package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.ShaderText;

import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Tests for {@link SheenMath}. */
class SheenMathTest {

    private static final Vector3f NORMAL = new Vector3f(0, 0, 1);

    /** The lobe summed over the hemisphere on a grid of directions. */
    private static double integrate(Vector3f toView, float roughness) {
        final int thetaSteps = 256;
        final int phiSteps = 512;
        double sum = 0;
        Vector3f toLight = new Vector3f();
        for (int i = 0; i < thetaSteps; ++i) {
            final double theta = (i + 0.5) * (Math.PI / 2) / thetaSteps;
            for (int j = 0; j < phiSteps; ++j) {
                final double phi = (j + 0.5) * 2 * Math.PI / phiSteps;
                toLight.set(
                        (float) (Math.sin(theta) * Math.cos(phi)),
                        (float) (Math.sin(theta) * Math.sin(phi)),
                        (float) Math.cos(theta));
                sum += SheenMath.lobe(toLight, toView, NORMAL, roughness) * Math.sin(theta);
            }
        }
        return sum * (Math.PI / 2 / thetaSteps) * (2 * Math.PI / phiSteps);
    }

    private static Vector3f view(double degrees) {
        final double angle = Math.toRadians(degrees);
        return new Vector3f((float) Math.sin(angle), 0, (float) Math.cos(angle));
    }

    @ParameterizedTest
    @CsvSource({
        "0.1, 0.1, 0.0439996",
        "0.5, 0.5, 0.1497176",
        "0.2, 1, 0.6432339",
        "1, 0.2, 0.0002798",
        "1, 1, 0.3446190",
        // The fit itself dips below zero here
        "1, 0.05, 0"
    })
    void theAlbedoIsTheFits(float nDotV, float roughness, float albedo) {
        assertEquals(albedo, SheenMath.albedo(nDotV, roughness), 1e-6f);
    }

    @Test
    void roughSheenReflectsMoreThanSmooth() {
        // Fibers standing up catch more light as they spread; a nearly smooth layer reflects little
        assertTrue(SheenMath.albedo(0.7f, 1) > SheenMath.albedo(0.7f, 0.05f));
    }

    @Test
    void theLobeIntegratesToAboutOne() {
        // A transformed clamped cosine integrates to 1 over the sphere; seen from above, almost
        // all of it is over the surface. Checks the fits were copied right.
        for (float roughness : new float[] {0.1f, 0.3f, 0.6f, 1f}) {
            for (double degrees : new double[] {0, 30, 60}) {
                final double total = integrate(view(degrees), roughness);
                assertEquals(1, total, 0.05, "roughness " + roughness + " at " + degrees);
            }
        }
    }

    @Test
    void theLobeIsNeverNegative() {
        Vector3f toLight = new Vector3f();
        for (int i = 0; i < 16; ++i) {
            for (int j = 0; j < 16; ++j) {
                toLight.set((i - 7.5f) / 8, (j - 7.5f) / 8, 0.3f).normalize();
                assertTrue(SheenMath.lobe(toLight, view(45), NORMAL, 0.5f) >= 0);
            }
        }
    }

    @Test
    void noSheenTakesNothing() {
        assertEquals(0, SheenMath.cover(0, 0.5f, 0.5f));
        final float full = SheenMath.cover(1, 1, 0.5f);
        assertTrue(full > 0 && full <= 1);
    }

    @Test
    void theShaderHasTheSameMath() {
        final ShaderText lighting = ShaderText.of("include/lighting.glsl");
        assertEquals(SheenMath.MIN_ROUGHNESS, lighting.constant("SHEEN_MIN_ROUGHNESS"));
        lighting.function("sheenAlbedo")
                .assertHas(
                        "s = y * (0.0206607 + 1.58491 * y) / (0.0379424 + y * (1.32227 + y))",
                        "m = y * (-0.193854 + y * (-1.14885 + y * (1.7932 - 0.95943 * y * y)))"
                                + " / (0.046391 + y)",
                        "o = y * (0.000654023 + (-0.0207818 + 0.119681 * y) * y)"
                                + " / (1.26264 + y * (-1.92021 + y))",
                        "clamp(exp(-0.5 * sqr((x - m) / s)) / (s * sqrt(2 * PI)) + o, 0, 1)");
        lighting.function("sheenLobe")
                .assertHas(
                        "aInv = (2.58126 * nDotV + 0.813703 * roughness) * roughness"
                                + " / (1 + 0.310327 * nDotV * nDotV + 2.60994 * nDotV * roughness)",
                        "bInv = sqrt(1 - nDotV) * (roughness - 1) * roughness * roughness"
                                + " * roughness / (0.0000254053 + 1.71228 * nDotV"
                                + " - 1.71506 * nDotV * roughness"
                                + " + 1.34174 * roughness * roughness)",
                        "vec3(aInv * w.x + bInv * w.z, aInv * w.y, w.z)",
                        "max(original.z, 0) / PI * sqr(aInv / originalSquared)");
        lighting.function("sheenCover")
                .assertHas(
                        "material.sheen * sheenAlbedo(max(nDotV, 1e-4),"
                                + " max(material.roughness, SHEEN_MIN_ROUGHNESS))");
    }
}
