package com.ikalagaming.factory.world;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/** Tests for the checks on a movement profile's numbers, and its climbing. */
class TestMovementProfile {

    /**
     * A profile with some numbers.
     *
     * @param walk The walk speed.
     * @param sprint The sprint speed.
     * @param jump The jump height.
     * @param safeDrop The safe drop.
     * @param maxDrop The highest drop.
     * @param hurt The hurt cost.
     * @return The profile.
     */
    private static MovementProfile profile(
            double walk, double sprint, double jump, double safeDrop, double maxDrop, double hurt) {
        return new MovementProfile(
                "test:walker", SizeClass.MEDIUM, walk, sprint, jump, 2, safeDrop, maxDrop, hurt);
    }

    /** Sensible numbers are kept. */
    @Test
    void testSensibleNumbers() {
        assertDoesNotThrow(() -> profile(4, 6, 1.25, 3, 12, 500));
        assertDoesNotThrow(() -> profile(4, 6, 0, 0, 0, 0));
    }

    /** NaN is turned away everywhere, though every comparison with it is false. */
    @Test
    void testNaN() {
        final double nan = Double.NaN;
        assertThrows(IllegalArgumentException.class, () -> profile(nan, 6, 1, 3, 12, 500));
        assertThrows(IllegalArgumentException.class, () -> profile(4, nan, 1, 3, 12, 500));
        assertThrows(IllegalArgumentException.class, () -> profile(4, 6, nan, 3, 12, 500));
        assertThrows(IllegalArgumentException.class, () -> profile(4, 6, 1, nan, 12, 500));
        assertThrows(IllegalArgumentException.class, () -> profile(4, 6, 1, 3, nan, 500));
        assertThrows(IllegalArgumentException.class, () -> profile(4, 6, 1, 3, 12, nan));
    }

    /** Speeds must be above 0, the rest not negative, and the highest drop not below the safe. */
    @Test
    void testRanges() {
        assertThrows(IllegalArgumentException.class, () -> profile(0, 6, 1, 3, 12, 500));
        assertThrows(IllegalArgumentException.class, () -> profile(4, -1, 1, 3, 12, 500));
        assertThrows(IllegalArgumentException.class, () -> profile(4, 6, -1, 3, 12, 500));
        assertThrows(IllegalArgumentException.class, () -> profile(4, 6, 1, -1, 12, 500));
        assertThrows(IllegalArgumentException.class, () -> profile(4, 6, 1, 3, 12, -1));
        assertThrows(IllegalArgumentException.class, () -> profile(4, 6, 1, 3, 2, 500));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new MovementProfile(
                                "test:walker", SizeClass.MEDIUM, 4, 6, 1, -1, 3, 12, 500));
    }

    /** A climber needs a climbing speed above 0; one that climbs nothing needs none. */
    @Test
    void testClimbSpeed() {
        assertThrows(
                IllegalArgumentException.class,
                () -> climber(MovementProfile.Climbing.CLIMBABLE, 0));
        assertThrows(
                IllegalArgumentException.class,
                () -> climber(MovementProfile.Climbing.ANY, Double.NaN));
        assertDoesNotThrow(() -> climber(MovementProfile.Climbing.NONE, 0));
        assertEquals(500, climber(MovementProfile.Climbing.ANY, 2).climbMillis(1));
        assertEquals(
                Double.POSITIVE_INFINITY, climber(MovementProfile.Climbing.NONE, 0).climbMillis(1));
        assertEquals(MovementProfile.Climbing.CLIMBABLE, MovementProfile.PLAYER.climbing());
    }

    /**
     * A profile that climbs.
     *
     * @param climbing What it climbs.
     * @param speed How fast.
     * @return The profile.
     */
    private static MovementProfile climber(MovementProfile.Climbing climbing, double speed) {
        return new MovementProfile(
                "test:climber", SizeClass.SMALL, 4, 6, 1, 2, 3, 12, 500, climbing, speed);
    }
}
