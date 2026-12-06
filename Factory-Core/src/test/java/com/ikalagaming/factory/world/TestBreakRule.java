package com.ikalagaming.factory.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.ikalagaming.factory.sim.GameMode;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

/** Tests for {@link BreakRule} and {@link Hardness}. */
class TestBreakRule {

    /** Hands take five times the hardness, and nothing when a tier is needed. */
    @Test
    void testHands() {
        assertEquals(5000, BreakRule.DEFAULT.handMillis());
        assertEquals(750, new BreakRule(BreakRule.DIG, 0, 150).handMillis());
        assertEquals(0, new BreakRule(BreakRule.CHOP, 0, 0).handMillis());
        assertEquals(BreakRule.CANNOT, new BreakRule(BreakRule.BREAK, 1, 5000).handMillis());
    }

    /** Negative tiers and times are refused. */
    @Test
    void testNegative() {
        assertThrows(IllegalArgumentException.class, () -> new BreakRule(BreakRule.BREAK, -1, 0));
        assertThrows(IllegalArgumentException.class, () -> new BreakRule(BreakRule.BREAK, 0, -1));
    }

    /**
     * Survival uses the hand time; creative breaks anything known at once; spectators and unknown
     * blocks break nothing; indestructible blocks only break in creative.
     */
    @Test
    void testHardness() {
        final Hardness hardness =
                new Hardness(
                        Map.of(
                                "test:dirt", new BreakRule(BreakRule.DIG, 0, 150),
                                "test:steel", new BreakRule(BreakRule.BREAK, 1, 5000),
                                "test:bedrock", BreakRule.DEFAULT),
                        Set.of("test:bedrock"));
        assertEquals(750, hardness.millis("test:dirt", GameMode.SURVIVAL));
        assertEquals(BreakRule.CANNOT, hardness.millis("test:steel", GameMode.SURVIVAL));
        assertEquals(BreakRule.CANNOT, hardness.millis("test:bedrock", GameMode.SURVIVAL));
        assertEquals(0, hardness.millis("test:steel", GameMode.CREATIVE));
        assertEquals(0, hardness.millis("test:bedrock", GameMode.CREATIVE));
        assertEquals(BreakRule.CANNOT, hardness.millis("test:dirt", GameMode.SPECTATOR));
        assertEquals(BreakRule.CANNOT, hardness.millis("test:nothing", GameMode.CREATIVE));
    }
}
