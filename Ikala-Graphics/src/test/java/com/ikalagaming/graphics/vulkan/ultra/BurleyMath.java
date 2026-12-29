package com.ikalagaming.graphics.vulkan.ultra;

/**
 * Burley's normalized diffusion profile (Christensen and Burley 2015): how light that goes into a
 * surface at one point comes back out around it, R(r) = (e^(-r/d) + e^(-r/(3d))) / (8 pi d r),
 * which sums to 1 over the plane. d sets its size. {@code rt_scatter.glsl} has the same; this is it
 * in Java, for tests.
 *
 * <p>Sampling follows the radius's distribution, (e^(-x) + e^(-x/3)) / 4 in x = r/d. What lies past
 * a radius, 0.25 e^(-x) + 0.75 e^(-x/3), is a cubic in y = e^(-x/3), y^3 + 3y = 4u, which Cardano's
 * formula solves in closed form, as Golubev's 2019 note does.
 */
public final class BurleyMath {

    /** How far out samples reach, in d: past it lies about 1.4% of the light. */
    public static final float REACH = 12f;

    /**
     * How much of the light comes back out farther than x = r/d from where it went in.
     *
     * @param x The radius over d.
     * @return The share, 1 at 0, falling toward 0.
     */
    public static double beyond(double x) {
        return 0.25 * Math.exp(-x) + 0.75 * Math.exp(-x / 3.0);
    }

    /**
     * The radius over d past which a share of the light comes back out: the inverse of {@link
     * #beyond}.
     *
     * @param share The share, in (0, 1].
     * @return The radius over d.
     */
    public static double radius(double share) {
        final double root = Math.sqrt(4.0 * share * share + 1.0);
        final double y = Math.cbrt(2.0 * share + root) + Math.cbrt(2.0 * share - root);
        return -3.0 * Math.log(y);
    }

    /**
     * How likely a radius is, per meter: the radius's distribution for a profile of size d.
     *
     * @param r The radius, in meters.
     * @param d The profile's size, in meters.
     * @return The density.
     */
    public static double radialDensity(double r, double d) {
        return (Math.exp(-r / d) + Math.exp(-r / (3.0 * d))) / (4.0 * d);
    }

    /**
     * The profile itself: how much of the light that went in at a point comes back out per square
     * meter at a distance from it.
     *
     * @param r The distance, in meters, above 0.
     * @param d The profile's size, in meters.
     * @return The share per square meter.
     */
    public static double profile(double r, double d) {
        return radialDensity(r, d) / (2.0 * Math.PI * r);
    }

    /** Private constructor so this class is not instantiated. */
    private BurleyMath() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
