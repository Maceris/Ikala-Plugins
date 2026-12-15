package com.ikalagaming.graphics.scene;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Tests for {@link Clouds}. */
class CloudsTest {

    @Test
    void visibleNeedsCoverageAndDensity() {
        assertTrue(Clouds.of(0.5f).visible());
        assertFalse(Clouds.of(0).visible());
        assertFalse(new Clouds(0.5f, 1000, 2000, 0, 0, 0).visible());
    }

    @Test
    void rejectsBadLayers() {
        assertThrows(IllegalArgumentException.class, () -> Clouds.of(-0.1f));
        assertThrows(IllegalArgumentException.class, () -> Clouds.of(1.5f));
        assertThrows(IllegalArgumentException.class, () -> Clouds.of(Float.NaN));
        assertThrows(
                IllegalArgumentException.class, () -> new Clouds(0.5f, 2000, 2000, 0.05f, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new Clouds(0.5f, 1000, 2000, -1, 0, 0));
        assertThrows(
                IllegalArgumentException.class,
                () -> new Clouds(0.5f, 1000, 2000, 0.05f, Float.POSITIVE_INFINITY, 0));
    }
}
