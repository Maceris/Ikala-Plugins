package com.ikalagaming.graphics.benchmark;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.scene.Clouds;

import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

/** How a gate benchmark run reads its options. */
class GateOptionsTest {

    /** A startup property the tests set, cleared after each. */
    private static final String PROPERTY = GateBenchmark.PROPERTY + ".optionsTest";

    /** Clear the startup property. */
    @AfterEach
    void clearProperty() {
        System.clearProperty(PROPERTY);
    }

    /** What the run sets comes before the startup property, which comes before the default. */
    @Test
    void testPrecedence() {
        final GateOptions options = new GateOptions();
        assertNull(options.get("optionsTest"));
        assertEquals("fallback", options.get("optionsTest", "fallback"));
        System.setProperty(PROPERTY, "property");
        assertEquals("property", options.get("optionsTest", "fallback"));
        options.putAll(Map.of("optionsTest", "set"));
        assertEquals("set", options.get("optionsTest"));
    }

    /** Flags are true only when they say so. */
    @Test
    void testFlag() {
        final GateOptions options = new GateOptions();
        assertFalse(options.flag("optionsTest"));
        options.putAll(Map.of("optionsTest", "TRUE"));
        assertTrue(options.flag("optionsTest"));
        options.putAll(Map.of("optionsTest", "yes"));
        assertFalse(options.flag("optionsTest"));
    }

    /** Points are three values; anything else is no point. */
    @Test
    void testPoint() {
        final GateOptions options = new GateOptions();
        assertNull(options.point("optionsTest"));
        options.putAll(Map.of("optionsTest", " 1.5, -2 ,3"));
        assertEquals(new Vector3d(1.5, -2, 3), options.point("optionsTest"));
        options.putAll(Map.of("optionsTest", "1,2"));
        assertNull(options.point("optionsTest"));
    }

    /** The turn takes its default time unless the option says, and at least a second. */
    @Test
    void testMeasureSeconds() {
        final GateOptions options = new GateOptions();
        options.putAll(Map.of("seconds", "20"));
        assertEquals(20, options.measureSeconds());
        options.putAll(Map.of("seconds", "0.25"));
        assertEquals(1, options.measureSeconds());
    }

    /** The clouds option takes the coverage, then optionally the heights and density. */
    @Test
    void testClouds() {
        final Clouds half = GateOptions.parseClouds("0.5");
        assertEquals(Clouds.of(0.5f), half);
        final Clouds low = GateOptions.parseClouds("0.3, 800, 1600");
        assertEquals(new Clouds(0.3f, 800, 1600, Clouds.DEFAULT_DENSITY, 0, 0), low);
        final Clouds thick = GateOptions.parseClouds("1,1000,3000,0.1");
        assertEquals(new Clouds(1, 1000, 3000, 0.1f, 0, 0), thick);
        assertNull(GateOptions.parseClouds("2"));
        assertNull(GateOptions.parseClouds("0.5,3000,1000"));
        assertNull(GateOptions.parseClouds("lots"));
        assertNull(GateOptions.parseClouds("0.5,1,2,3,4"));
    }
}
