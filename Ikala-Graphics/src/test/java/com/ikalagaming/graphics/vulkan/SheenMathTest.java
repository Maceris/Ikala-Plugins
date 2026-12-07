package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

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

    @Test
    void theAlbedoStaysBetweenNothingAndAll() {
        for (int i = 1; i <= 20; ++i) {
            for (int j = 1; j <= 20; ++j) {
                final float albedo = SheenMath.albedo(i / 20f, Math.max(j / 20f, 0.01f));
                assertTrue(albedo >= 0 && albedo <= 1, "albedo " + albedo + " at " + i + ", " + j);
            }
        }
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
}
