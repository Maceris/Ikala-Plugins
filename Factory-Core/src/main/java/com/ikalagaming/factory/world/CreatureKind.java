package com.ikalagaming.factory.world;

import com.ikalagaming.factory.sim.Body;

import lombok.NonNull;

/**
 * A kind of creature: how it moves and the box it moves as. Content, from {@code
 * creatures/<name>.kvt}.
 *
 * @param name Its full name.
 * @param movement The movement profile it plans and moves with.
 * @param body The box it moves as, which fits the profile's size class.
 * @param color The color it is drawn in, as {@code 0xRRGGBB}.
 */
public record CreatureKind(
        @NonNull String name, @NonNull MovementProfile movement, @NonNull Body body, int color) {

    /** The most saturated a picked color is. */
    private static final float SATURATION = 0.65f;

    /** How bright a picked color is. */
    private static final float BRIGHTNESS = 0.85f;

    /**
     * Checks the body against the profile.
     *
     * @throws IllegalArgumentException If the body doesn't fit the profile's size class, or the
     *     color has more than 24 bits.
     */
    public CreatureKind {
        if (!movement.size().fits(body)) {
            throw new IllegalArgumentException(
                    "The body is too big for its movement profile's size, " + movement.size());
        }
        if ((color & ~0xFFFFFF) != 0) {
            throw new IllegalArgumentException("A color is 0xRRGGBB");
        }
    }

    /**
     * A color for a kind that doesn't give one, picked from a hash of its name, so different kinds
     * usually differ and a kind always gets the same one.
     *
     * @param name The kind's full name.
     * @return The color, as {@code 0xRRGGBB}.
     */
    public static int colorFor(@NonNull String name) {
        final float hue = (name.hashCode() & 0xFFFF) / 65_536f;
        return java.awt.Color.HSBtoRGB(hue, SATURATION, BRIGHTNESS) & 0xFFFFFF;
    }

    /**
     * A color from content, {@code #RRGGBB}, or {@code #RRGGBBAA} with the alpha ignored.
     *
     * @param text The text.
     * @return The color, as {@code 0xRRGGBB}.
     * @throws IllegalArgumentException If the text isn't a color.
     */
    public static int parseColor(@NonNull String text) {
        if (!text.matches("#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?")) {
            throw new IllegalArgumentException("Not a color: " + text);
        }
        return Integer.parseInt(text.substring(1, 7), 16);
    }
}
