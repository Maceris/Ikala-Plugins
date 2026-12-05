package com.ikalagaming.characters.data;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Tests for {@link ColorCode}.
 *
 * @author Ches Burks
 */
class TestColorCode {
    /** Every code survives decoding and encoding again, so snapping a snapped color is stable. */
    @Test
    void testRoundTrip() {
        float[] rgb = new float[3];
        for (int code = 0; code < 1 << 16; ++code) {
            ColorCode.decode(code, rgb);
            int again = ColorCode.encode(rgb[0], rgb[1], rgb[2]);
            if (ColorCode.saturation(code) == 0 || ColorCode.value(code) == 0) {
                // Grays and black have no hue, and black no saturation either
                Assertions.assertEquals(ColorCode.value(code), ColorCode.value(again));
                continue;
            }
            Assertions.assertEquals(code, again, "code " + Integer.toHexString(code));
        }
    }

    /**
     * Known colors land on the expected steps.
     *
     * @param red The color's red, 0 to 1.
     * @param green Its green.
     * @param blue Its blue.
     * @param hue The hue step it lands on.
     * @param saturation The saturation step.
     * @param value The value step.
     */
    @ParameterizedTest
    @CsvSource({
        "0, 0, 0, 0, 0, 0",
        "1, 1, 1, 0, 0, 63",
        "1, 0, 0, 0, 15, 63",
        "0, 1, 0, 21, 15, 63",
        "0, 0, 1, 43, 15, 63"
    })
    void testKnownColors(float red, float green, float blue, int hue, int saturation, int value) {
        Assertions.assertEquals(
                ColorCode.of(hue, saturation, value), ColorCode.encode(red, green, blue));
    }

    /** Codes turn back into colors and fit in 16 bits, and a skin tone snaps close to itself. */
    @Test
    void testToColor() {
        Assertions.assertEquals(new Color(255, 0, 0), ColorCode.toColor(ColorCode.of(0, 15, 63)));
        Assertions.assertEquals(0xFFFF, ColorCode.of(63, 15, 63));

        // A skin tone snaps to a color within a step of itself
        Color skin = Color.parse("#c58c62");
        Color snapped = ColorCode.toColor(ColorCode.encode(skin));
        Assertions.assertTrue(Math.abs(skin.red() - snapped.red()) <= 8, snapped.toString());
        Assertions.assertTrue(Math.abs(skin.green() - snapped.green()) <= 8, snapped.toString());
        Assertions.assertTrue(Math.abs(skin.blue() - snapped.blue()) <= 8, snapped.toString());
    }

    /**
     * Steps out of range are refused.
     *
     * @param hue The hue step.
     * @param saturation The saturation step.
     * @param value The value step.
     */
    @ParameterizedTest
    @CsvSource({"64, 0, 0", "0, 16, 0", "0, 0, -1"})
    void testRange(int hue, int saturation, int value) {
        Assertions.assertThrows(
                IllegalArgumentException.class, () -> ColorCode.of(hue, saturation, value));
    }
}
