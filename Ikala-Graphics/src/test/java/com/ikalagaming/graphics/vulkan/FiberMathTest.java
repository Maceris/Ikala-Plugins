package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.ShaderText;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.Test;

import java.util.function.Function;

/** Tests for {@link FiberMath}. */
class FiberMathTest {

    private static final Vector3dc FIBER = new Vector3d(1, 0, 0);

    private static final double[] VIEW_ANGLES = {0, 30, 60};

    private static final double[] ROUGHNESSES = {0.2, 0.5, 1};

    /** The direction to the eye, tilted from across the fiber toward it by an angle in degrees. */
    private static Vector3d view(double degrees) {
        final double angle = Math.toRadians(degrees);
        return new Vector3d(Math.sin(angle), 0, Math.cos(angle));
    }

    /** A function of the light's direction summed over the sphere, at equal-area cells. */
    private static double integrate(Function<Vector3d, Double> function) {
        final int zSteps = 256;
        final int phiSteps = 512;
        double sum = 0;
        final Vector3d toLight = new Vector3d();
        for (int i = 0; i < zSteps; ++i) {
            final double z = -1 + (i + 0.5) * 2.0 / zSteps;
            final double radius = Math.sqrt(1 - z * z);
            for (int j = 0; j < phiSteps; ++j) {
                final double phi = (j + 0.5) * 2 * Math.PI / phiSteps;
                toLight.set(radius * Math.cos(phi), radius * Math.sin(phi), z);
                sum += function.apply(toLight);
            }
        }
        return sum * 4 * Math.PI / (zSteps * (double) phiSteps);
    }

    /** A white fiber sends on about the light it gets, no more. */
    @Test
    void whiteFiberKeepsEnergy() {
        for (double angle : new double[] {0, 30}) {
            final Vector3d toView = view(angle);
            for (double roughness : new double[] {0.2, 0.5}) {
                final double total =
                        integrate(
                                toLight ->
                                        FiberMath.single(
                                                1,
                                                roughness,
                                                0.5,
                                                toLight,
                                                toView,
                                                FIBER,
                                                FiberMath.PATHS_ALL));
                assertTrue(
                        total > 0.85 && total < 1.05,
                        "view " + angle + " roughness " + roughness + " sums to " + total);
            }
        }
    }

    /** The light scattered between fibers spreads without gaining or losing any. */
    @Test
    void spreadSumsToOne() {
        for (double angle : VIEW_ANGLES) {
            final Vector3d toView = view(angle);
            final double total = integrate(toLight -> FiberMath.spread(toLight, toView, FIBER));
            assertEquals(1, total, 0.05, "view " + angle);
        }
    }

    /** All scattered between white fibers, the light sums to what arrives. */
    @Test
    void allScatteredKeepsEnergy() {
        final Vector3d toView = view(30);
        final double total =
                integrate(toLight -> FiberMath.bsdf(1, 0.5, 0.5, 1, toLight, toView, FIBER));
        assertEquals(1, total, 0.05);
    }

    /** A darker fiber sends on less light. */
    @Test
    void darkerFiberSendsLess() {
        final Vector3d toView = view(30);
        double last = Double.MAX_VALUE;
        for (double color : new double[] {1, 0.5, 0.1}) {
            final double total =
                    integrate(
                            toLight ->
                                    FiberMath.bsdf(color, 0.5, 0.5, 0.5, toLight, toView, FIBER));
            assertTrue(total < last, "color " + color + " sums to " + total);
            last = total;
        }
    }

    /** No direction gives negative light. */
    @Test
    void neverNegative() {
        for (double angle : VIEW_ANGLES) {
            final Vector3d toView = view(angle);
            for (double roughness : ROUGHNESSES) {
                final double least =
                        -integrate(
                                toLight ->
                                        -Math.min(
                                                0,
                                                FiberMath.bsdf(
                                                        0.3, roughness, 0.5, 0.5, toLight, toView,
                                                        FIBER)));
                assertTrue(least >= 0, "view " + angle + " roughness " + roughness);
            }
        }
    }

    /**
     * The ambient fit is close to the paths summed over the sphere, R, TRT and half of TT, for
     * views not far along the fiber.
     */
    @Test
    void ambientFitMatchesPaths() {
        for (double angle : new double[] {0, 30}) {
            final Vector3d toView = view(angle);
            for (double roughness : new double[] {0.2, 0.5}) {
                for (double color : new double[] {1, 0.5, 0.1}) {
                    final double reflected =
                            integrate(
                                    toLight ->
                                            FiberMath.single(
                                                    color,
                                                    roughness,
                                                    0.5,
                                                    toLight,
                                                    toView,
                                                    FIBER,
                                                    FiberMath.PATH_R | FiberMath.PATH_TRT));
                    final double through =
                            integrate(
                                    toLight ->
                                            FiberMath.single(
                                                    color,
                                                    roughness,
                                                    0.5,
                                                    toLight,
                                                    toView,
                                                    FIBER,
                                                    FiberMath.PATH_TT));
                    assertEquals(
                            reflected + 0.5 * through,
                            FiberMath.ambient(color, 0.5, 0),
                            0.05,
                            "view " + angle + " roughness " + roughness + " color " + color);
                }
            }
        }
    }

    /** All scattered between fibers, the ambient light takes the fibers' color. */
    @Test
    void ambientAllScatteredIsColor() {
        assertEquals(0.4, FiberMath.ambient(0.4, 0.5, 1), 1e-9);
    }

    /** The shader has the same math, its paths' fits in particular. */
    @Test
    void shaderHasTheSameMath() {
        final ShaderText lighting = ShaderText.of("include/lighting.glsl");
        assertEquals((float) FiberMath.IOR, lighting.constant("FIBER_IOR"));
        assertEquals((float) FiberMath.SHIFT, lighting.constant("FIBER_SHIFT"));
        assertEquals((float) FiberMath.MIN_ROUGHNESS, lighting.constant("FIBER_MIN_ROUGHNESS"));
        lighting.function("fiberGaussian")
                .assertHas("exp(-0.5 * x * x / (width * width)) / (sqrt(2 * PI) * width)");
        lighting.function("fiberFresnel")
                .assertHas(
                        "f0 = sqr((1 - FIBER_IOR) / (1 + FIBER_IOR))",
                        "f0 + (1 - f0) * pow(1 - clamp(cosTheta, 0, 1), 5)");
        lighting.function("fiberBSDF")
                .assertHas(
                        "cosThetaD = cos(0.5 * abs(asin(sinThetaV) - asin(sinThetaL)))",
                        "inversesqrt(dot(aroundL, aroundL) * dot(aroundV, aroundV) + 1e-4)",
                        "cosHalfPhi = sqrt(clamp(0.5 + 0.5 * cosPhi, 0, 1))",
                        // R
                        "fiberGaussian(roughness2 * sqrt(2) * max(cosHalfPhi, 1e-3),"
                                + " sinSum + 2 * FIBER_SHIFT) * 0.25 * cosHalfPhi"
                                + " * fiberFresnel(sqrt(clamp(0.5 + 0.5 * dot(toView, toLight), 0,"
                                + " 1))) * 2 * material.specular",
                        // TT
                        "a = 1 / (1.19 / cosThetaD + 0.36 * cosThetaD)",
                        "h = cosHalfPhi * (1 + a * (0.6 - 0.8 * cosPhi))",
                        "f = fiberFresnel(cosThetaD * sqrt(clamp(1 - h * h, 0, 1)))",
                        "fiberGaussian(0.5 * roughness2, sinSum - FIBER_SHIFT)"
                                + " * exp(-3.65 * cosPhi - 3.98) * sqr(1 - f)"
                                + " * pow(baseLinear, vec3(0.5 * sqrt(max(1 - sqr(h * a), 0))"
                                + " / cosThetaD))",
                        // TRT
                        "f = fiberFresnel(cosThetaD * 0.5)",
                        "fiberGaussian(2 * roughness2, sinSum - 4 * FIBER_SHIFT)"
                                + " * exp(17 * cosPhi - 16.78) * sqr(1 - f) * f"
                                + " * pow(baseLinear, vec3(0.8 / cosThetaD))",
                        // Between fibers
                        "facing = normalize(aroundV + 1e-4 * toView)",
                        "wrapped = clamp((dot(facing, toLight) + 1) / 4, 0, 1)",
                        "mix(wrapped, 1 - abs(sinThetaL), 0.33) * 3 / (4 * PI)",
                        "mix(single, baseLinear * spread, clamp(material.subsurface, 0, 1))");
        lighting.function("fiberAmbient")
                .assertHas(
                        "vec3(0.14 * material.specular) + 0.05 * pow(baseLinear, vec3(0.8))"
                                + " + 0.44 * sqrt(baseLinear)",
                        "mix(single, baseLinear, clamp(material.subsurface, 0, 1))");
    }
}
