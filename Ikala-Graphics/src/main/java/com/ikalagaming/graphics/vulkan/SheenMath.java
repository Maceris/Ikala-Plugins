package com.ikalagaming.graphics.vulkan;

import lombok.NonNull;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * The sheen layer as {@code lighting.glsl} shades it; keep them in step with this.
 *
 * <p>Sheen is a layer of fine fibers over a surface, as on velvet, felt and wool (Zeltner, Burley
 * and Chiang, "Practical Multiple-Scattering Sheen Using Linearly Transformed Cosines", 2022). Its
 * lobe is a clamped cosine stretched by a linear transform, whose two coefficients, and the layer's
 * albedo, come from Zeltner's rational and Gaussian fits to his tables, as MaterialX has them. The
 * layer reflects its color times that albedo, and what it doesn't reflect reaches the surface under
 * it.
 */
public final class SheenMath {

    /** The least roughness the fits hold for. */
    public static final float MIN_ROUGHNESS = 0.01f;

    /**
     * How much light the sheen layer reflects. The fit dips a hair below zero when nearly smooth,
     * so it is clamped.
     *
     * @param nDotV The cosine between the normal and the direction to the viewer, above zero.
     * @param roughness The sheen's roughness, from {@link #MIN_ROUGHNESS} to 1.
     * @return The albedo, from 0 to 1.
     */
    public static float albedo(float nDotV, float roughness) {
        final double x = nDotV;
        final double y = roughness;
        final double s = y * (0.020_660_7 + 1.584_91 * y) / (0.037_942_4 + y * (1.322_27 + y));
        final double m =
                y
                        * (-0.193_854 + y * (-1.148_85 + y * (1.7932 - 0.959_43 * y * y)))
                        / (0.046_391 + y);
        final double o =
                y
                        * (0.000_654_023 + (-0.020_781_8 + 0.119_681 * y) * y)
                        / (1.262_64 + y * (-1.920_21 + y));
        final double z = (x - m) / s;
        final double fit = Math.exp(-0.5 * z * z) / (s * Math.sqrt(2 * Math.PI)) + o;
        return (float) Math.clamp(fit, 0, 1);
    }

    /**
     * The sheen's lobe times the cosine toward the light, without its albedo. Over the hemisphere
     * it integrates to about 1.
     *
     * @param toLight The unit direction to the light.
     * @param toView The unit direction to the viewer.
     * @param normal The unit normal.
     * @param roughness The sheen's roughness, from {@link #MIN_ROUGHNESS} to 1.
     * @return The lobe's density in that direction.
     */
    public static float lobe(
            @NonNull Vector3fc toLight,
            @NonNull Vector3fc toView,
            @NonNull Vector3fc normal,
            float roughness) {
        final float nDotV = Math.max(normal.dot(toView), 1e-4f);
        // Turned so the view lies in the x z plane
        Vector3f x = new Vector3f(normal).mul(-nDotV).add(toView);
        if (x.lengthSquared() > 1e-8f) {
            x.normalize();
        } else {
            normal.cross(
                            Math.abs(normal.z()) < 0.999f
                                    ? new Vector3f(0, 0, 1)
                                    : new Vector3f(1, 0, 0),
                            x)
                    .normalize();
        }
        Vector3f y = normal.cross(x, new Vector3f());
        final double wx = toLight.dot(x);
        final double wy = toLight.dot(y);
        final double wz = toLight.dot(normal);
        final double r = roughness;
        final double aInv =
                (2.581_26 * nDotV + 0.813_703 * r)
                        * r
                        / (1 + 0.310_327 * nDotV * nDotV + 2.609_94 * nDotV * r);
        final double bInv =
                Math.sqrt(1 - nDotV)
                        * (r - 1)
                        * r
                        * r
                        * r
                        / (0.000_025_405_3
                                + 1.712_28 * nDotV
                                - 1.715_06 * nDotV * r
                                + 1.341_74 * r * r);
        // Back to the clamped cosine, whose density scales by the transform's determinant
        final double ox = aInv * wx + bInv * wz;
        final double oy = aInv * wy;
        final double squared = ox * ox + oy * oy + wz * wz;
        final double ratio = aInv / squared;
        return (float) (Math.max(wz, 0) / Math.PI * ratio * ratio);
    }

    /**
     * How much of the light the sheen layer takes: what it reflects, and what the surface under it
     * doesn't get.
     *
     * @param sheen The material's sheen, from 0 to 1.
     * @param roughness The material's roughness, from 0 to 1.
     * @param nDotV The cosine between the normal and the direction to the viewer.
     * @return The share, from 0 to 1.
     */
    public static float cover(float sheen, float roughness, float nDotV) {
        return sheen > 0
                ? sheen * albedo(Math.max(nDotV, 1e-4f), Math.max(roughness, MIN_ROUGHNESS))
                : 0;
    }

    private SheenMath() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
