package com.ikalagaming.factory.sim;

/**
 * The box something moves as: centered on its feet across x and z, rising from them.
 *
 * @param halfWidth Half its width along x and z, in {@link Fixed} units.
 * @param height Its height, in units.
 * @param eyeHeight Its eyes' height above its feet, in units.
 */
public record Body(long halfWidth, long height, long eyeHeight) {

    /** The player's body: 0.6 x 1.8 x 0.6 m, with eyes at 1.62 m. */
    public static final Body PLAYER =
            new Body(PlayerSimulation.HALF_WIDTH, PlayerSimulation.HEIGHT, Aim.EYE_HEIGHT);

    /**
     * Checks the sizes.
     *
     * @throws IllegalArgumentException If the width or height isn't above 0, or the eyes aren't
     *     within the body.
     */
    public Body {
        if (halfWidth <= 0 || height <= 0) {
            throw new IllegalArgumentException("A body's width and height must be above 0");
        }
        if (eyeHeight < 0 || eyeHeight > height) {
            throw new IllegalArgumentException("A body's eyes must be within its height");
        }
    }

    /**
     * Its full width.
     *
     * @return The width, in units.
     */
    public long width() {
        return 2 * halfWidth;
    }
}
