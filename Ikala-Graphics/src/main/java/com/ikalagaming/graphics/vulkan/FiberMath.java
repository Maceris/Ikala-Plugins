package com.ikalagaming.graphics.vulkan;

import lombok.NonNull;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * The fiber model as {@code lighting.glsl} shades it, for one color channel; keep them in step
 * with this.
 *
 * <p>Fibers, such as fur, after Karis ("Physically Based Hair Shading in Unreal", 2016): the three
 * paths Marschner found off a fiber, R reflected off its surface, TT through it and TRT in and back
 * out, each a Gaussian in the angle along the fiber times a fit around it. Light scattered between
 * many fibers takes the subsurface's share of it, spread as Karis's wrapped diffuse, normalized, in
 * the base color. The result includes the cosine toward the light, so it sums over the whole
 * sphere of light directions, not a hemisphere.
 */
public final class FiberMath {

    /** The fiber's index of refraction, keratin's. */
    public static final double IOR = 1.55;

    /** How far the scales on a fiber's surface tilt its highlights toward the root, in radians. */
    public static final double SHIFT = 0.035;

    /** The least roughness the model uses. */
    public static final double MIN_ROUGHNESS = 1.0 / 255.0;

    /** The path reflected off the fiber's surface. */
    public static final int PATH_R = 1;

    /** The path through the fiber. */
    public static final int PATH_TT = 2;

    /** The path into the fiber, reflected off its far side, and back out. */
    public static final int PATH_TRT = 4;

    /** All three paths. */
    public static final int PATHS_ALL = PATH_R | PATH_TT | PATH_TRT;

    /**
     * The light a lone fiber sends toward the eye by some of its paths, times the cosine toward
     * the light.
     *
     * @param color The fiber's color in this channel, linear, 0 to 1.
     * @param roughness The material's roughness, which widens the highlights along the fiber.
     * @param specular The material's specular, 0.5 the usual.
     * @param toLight The unit direction to the light.
     * @param toView The unit direction to the eye.
     * @param fiber The unit direction along the fiber.
     * @param paths Which paths to sum, {@link #PATH_R}, {@link #PATH_TT} and {@link #PATH_TRT}.
     * @return The scattered light per unit of light arriving.
     */
    public static double single(
            double color,
            double roughness,
            double specular,
            @NonNull Vector3dc toLight,
            @NonNull Vector3dc toView,
            @NonNull Vector3dc fiber,
            int paths) {
        final double sinThetaL = Math.clamp(fiber.dot(toLight), -1, 1);
        final double sinThetaV = Math.clamp(fiber.dot(toView), -1, 1);
        final double cosThetaD =
                Math.cos(0.5 * Math.abs(Math.asin(sinThetaV) - Math.asin(sinThetaL)));
        final Vector3d aroundL = new Vector3d(fiber).mul(-sinThetaL).add(toLight);
        final Vector3d aroundV = new Vector3d(fiber).mul(-sinThetaV).add(toView);
        final double cosPhi =
                aroundL.dot(aroundV)
                        / Math.sqrt(aroundL.lengthSquared() * aroundV.lengthSquared() + 1e-4);
        final double cosHalfPhi = Math.sqrt(Math.clamp(0.5 + 0.5 * cosPhi, 0, 1));
        final double rough = Math.clamp(roughness, MIN_ROUGHNESS, 1);
        final double roughness2 = rough * rough;
        final double sinSum = sinThetaL + sinThetaV;

        double result = 0;
        if ((paths & PATH_R) != 0) {
            result +=
                    gaussian(
                                    roughness2 * Math.sqrt(2) * Math.max(cosHalfPhi, 1e-3),
                                    sinSum + 2 * SHIFT)
                            * 0.25
                            * cosHalfPhi
                            * fresnel(Math.sqrt(Math.clamp(0.5 + 0.5 * toView.dot(toLight), 0, 1)))
                            * 2
                            * specular;
        }
        if ((paths & PATH_TT) != 0) {
            final double a = 1 / (1.19 / cosThetaD + 0.36 * cosThetaD);
            final double h = cosHalfPhi * (1 + a * (0.6 - 0.8 * cosPhi));
            final double f = fresnel(cosThetaD * Math.sqrt(Math.clamp(1 - h * h, 0, 1)));
            result +=
                    gaussian(0.5 * roughness2, sinSum - SHIFT)
                            * Math.exp(-3.65 * cosPhi - 3.98)
                            * (1 - f)
                            * (1 - f)
                            * Math.pow(
                                    color,
                                    0.5 * Math.sqrt(Math.max(1 - h * a * h * a, 0)) / cosThetaD);
        }
        if ((paths & PATH_TRT) != 0) {
            final double f = fresnel(cosThetaD * 0.5);
            result +=
                    gaussian(2 * roughness2, sinSum - 4 * SHIFT)
                            * Math.exp(17 * cosPhi - 16.78)
                            * (1 - f)
                            * (1 - f)
                            * f
                            * Math.pow(color, 0.8 / cosThetaD);
        }
        return result;
    }

    /**
     * How light scattered between many fibers spreads, per unit of light arriving: Karis's wrapped
     * diffuse, normalized so it sums to 1 over the sphere.
     *
     * @param toLight The unit direction to the light.
     * @param toView The unit direction to the eye.
     * @param fiber The unit direction along the fiber.
     * @return The spread, without the color.
     */
    public static double spread(
            @NonNull Vector3dc toLight, @NonNull Vector3dc toView, @NonNull Vector3dc fiber) {
        final double sinThetaL = Math.clamp(fiber.dot(toLight), -1, 1);
        final double sinThetaV = Math.clamp(fiber.dot(toView), -1, 1);
        final Vector3d facing =
                new Vector3d(fiber).mul(-sinThetaV).add(toView).fma(1e-4, toView).normalize();
        final double wrapped = Math.clamp((facing.dot(toLight) + 1) / 4, 0, 1);
        final double across = 1 - Math.abs(sinThetaL);
        return (wrapped + 0.33 * (across - wrapped)) * 3 / (4 * Math.PI);
    }

    /**
     * The light fibers send toward the eye, times the cosine toward the light: a lone fiber's three
     * paths, with the subsurface's share scattered between fibers instead.
     *
     * @param color The fiber's color in this channel, linear, 0 to 1.
     * @param roughness The material's roughness.
     * @param specular The material's specular, 0.5 the usual.
     * @param subsurface The share scattered between fibers, 0 to 1.
     * @param toLight The unit direction to the light.
     * @param toView The unit direction to the eye.
     * @param fiber The unit direction along the fiber.
     * @return The scattered light per unit of light arriving.
     */
    public static double bsdf(
            double color,
            double roughness,
            double specular,
            double subsurface,
            @NonNull Vector3dc toLight,
            @NonNull Vector3dc toView,
            @NonNull Vector3dc fiber) {
        final double share = Math.clamp(subsurface, 0, 1);
        return (1 - share) * single(color, roughness, specular, toLight, toView, fiber, PATHS_ALL)
                + share * color * spread(toLight, toView, fiber);
    }

    /**
     * How much of the ambient light, the same from every direction, fibers reflect toward the eye:
     * fits to the paths summed over the sphere, R, TRT and half of TT, as the body under the fibers
     * hides about half the light that would pass through them, and the share scattered between
     * fibers in the base color.
     *
     * @param color The fiber's color in this channel, linear, 0 to 1.
     * @param specular The material's specular.
     * @param subsurface The share scattered between fibers, 0 to 1.
     * @return The reflectance.
     */
    public static double ambient(double color, double specular, double subsurface) {
        final double single =
                0.14 * specular + 0.05 * Math.pow(color, 0.8) + 0.44 * Math.sqrt(color);
        final double share = Math.clamp(subsurface, 0, 1);
        return single + share * (color - single);
    }

    private static double gaussian(double width, double x) {
        return Math.exp(-0.5 * x * x / (width * width)) / (Math.sqrt(2 * Math.PI) * width);
    }

    private static double fresnel(double cosTheta) {
        final double f0 = (1 - IOR) * (1 - IOR) / ((1 + IOR) * (1 + IOR));
        final double c = 1 - Math.clamp(cosTheta, 0, 1);
        return f0 + (1 - f0) * c * c * c * c * c;
    }

    private FiberMath() {}
}
