package com.ikalagaming.graphics.scene.lights;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.scene.LightUnits;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** How far lights reach, and how they fade out. */
class LightRangeTest {

    /**
     * The default range goes as the square root of the intensity: intensity 1 reaches the 10 m
     * every light used to, and a quarter of the brightness reaches half as far.
     *
     * @param intensity The intensity, in the old units.
     * @param range The range it reaches.
     */
    @ParameterizedTest(name = "Intensity {0} reaches {1} m")
    @CsvSource({"1, 10", "4, 20", "0.25, 5"})
    void theDefaultRangeFollowsTheIntensity(float intensity, float range) {
        assertEquals(range, LightRange.defaultRange(LightUnits.physical(intensity)), 1e-5);
    }

    @Test
    void defaultRangesStayWithinTheLimits() {
        assertEquals(LightRange.MIN_RANGE, LightRange.defaultRange(0));
        assertEquals(LightRange.MIN_RANGE, LightRange.defaultRange(-3));
        assertEquals(LightRange.MAX_RANGE, LightRange.defaultRange(LightUnits.physical(1_000_000)));
    }

    /**
     * A range given is clamped to the limits, and one that isn't a number is the least.
     *
     * @param given The range given.
     * @param kept The range kept: a number, or MIN or MAX for a limit.
     */
    @ParameterizedTest(name = "{0} is kept as {1}")
    @CsvSource({"0.1, MIN", "500, MAX", "12, 12", "NaN, MIN"})
    void givenRangesStayWithinTheLimits(float given, String kept) {
        final float expected =
                switch (kept) {
                    case "MIN" -> LightRange.MIN_RANGE;
                    case "MAX" -> LightRange.MAX_RANGE;
                    default -> Float.parseFloat(kept);
                };
        assertEquals(expected, LightRange.clamp(given));
    }

    @Test
    void theFalloffReachesZeroAtTheRange() {
        final float range = 10;
        assertEquals(0, LightRange.falloff(range, range));
        assertEquals(0, LightRange.falloff(range * 2, range));
        assertTrue(LightRange.falloff(range * 0.99f, range) > 0);
        // Close in it is the plain inverse square
        assertEquals(1, LightRange.falloff(1, range), 1e-3);
    }

    @Test
    void theFalloffOnlyEverDecreases() {
        final float range = 20;
        final int steps = 1000;
        float previous = Float.MAX_VALUE;
        for (int i = 1; i <= steps; ++i) {
            float distance = range * i / steps;
            float value = LightRange.falloff(distance, range);
            assertTrue(value <= previous, "At " + distance);
            previous = value;
        }
    }
}
