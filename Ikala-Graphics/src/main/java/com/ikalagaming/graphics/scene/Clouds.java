package com.ikalagaming.graphics.scene;

/**
 * A layer of clouds under the physical sky, see {@link Scene#setClouds}: cumulus and stratus shapes
 * from noise fixed in the world, drifting with the wind, lit by the sun through the atmosphere and
 * by the sky, shading the ground, the fog and everything under them. Only drawn with a {@link
 * PhysicalSky}; a skybox's texture has its own clouds. Heights are world heights in meters, as the
 * camera's.
 *
 * <p>Physically based: clouds scatter nearly all the light they take, so their look comes from how
 * much of it reaches each point and in which way it is sent on, without the artistic darkening
 * terms some games add. At night they are as dark as the sky's own glow and the moonless sun leave
 * them.
 *
 * @param coverage How much of the sky they cover, from 0 for none to 1 for overcast.
 * @param bottom The height of their bases.
 * @param top The height of the tallest of them.
 * @param density Their extinction per meter in their thickest parts, about 0.02 to 0.1 for real
 *     cumulus, which hides what is 30 to 150 m inside.
 * @param windX How fast they drift along x, in meters a second.
 * @param windZ How fast they drift along z, in meters a second.
 */
public record Clouds(
        float coverage, float bottom, float top, float density, float windX, float windZ) {

    /** The default base height, in meters: a fair weather cumulus base. */
    public static final float DEFAULT_BOTTOM = 1500;

    /** The default top height, in meters. */
    public static final float DEFAULT_TOP = 3500;

    /** The default extinction per meter in the thickest parts. */
    public static final float DEFAULT_DENSITY = 0.05f;

    /**
     * Check the layer.
     *
     * @throws IllegalArgumentException If the coverage is outside 0 to 1, the top isn't above the
     *     bottom, the density is negative or any of them isn't a number.
     */
    public Clouds {
        if (!(coverage >= 0 && coverage <= 1)) {
            throw new IllegalArgumentException("Cloud coverage must be from 0 to 1: " + coverage);
        }
        if (top <= bottom) {
            throw new IllegalArgumentException(
                    "Cloud tops must be above their bottoms: " + bottom + " to " + top);
        }
        if (density < 0) {
            throw new IllegalArgumentException("Cloud density must not be negative: " + density);
        }
        if (!Float.isFinite(windX) || !Float.isFinite(windZ)) {
            throw new IllegalArgumentException("Cloud wind must be finite");
        }
    }

    /**
     * A layer at the default heights and density, with no wind.
     *
     * @param coverage How much of the sky it covers, from 0 to 1.
     * @return The layer.
     */
    public static Clouds of(float coverage) {
        return new Clouds(coverage, DEFAULT_BOTTOM, DEFAULT_TOP, DEFAULT_DENSITY, 0, 0);
    }

    /**
     * Whether there is anything to draw.
     *
     * @return Whether they cover any of the sky and have any density.
     */
    public boolean visible() {
        return coverage > 0 && density > 0;
    }
}
