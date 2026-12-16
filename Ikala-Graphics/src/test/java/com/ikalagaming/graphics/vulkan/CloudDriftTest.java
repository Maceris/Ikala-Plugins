package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ikalagaming.graphics.scene.Clouds;

import org.joml.Vector2d;
import org.junit.jupiter.api.Test;

/** Tests for the clouds drifting with a wind that changes. */
class CloudDriftTest {

    private static final long SECOND = 1_000_000_000L;

    @Test
    void driftAddsUpAndAChangedWindDoesNotJump() {
        final Clouds east = new Clouds(0.5f, 1000, 2000, 0.04f, 10, 0);
        final Clouds south = new Clouds(0.5f, 1000, 2000, 0.04f, 0, 4);
        final long start = 1000 * SECOND;
        final Vector2d from = new Vector2d(CloudDrift.advance(east, start));
        // A tenth of a second at a time, so no step is held back
        for (int i = 1; i <= 10; ++i) {
            CloudDrift.advance(east, start + i * SECOND / 10);
        }
        final Vector2d after = new Vector2d(CloudDrift.advance(east, start + SECOND));
        assertEquals(10, CloudMath.wrap(after.x - from.x), 1e-6);
        // Turning the wind moves them on from where they are
        final Vector2d turned =
                new Vector2d(CloudDrift.advance(south, start + SECOND + SECOND / 10));
        assertEquals(after.x, turned.x, 1e-9);
        assertEquals(0.4, CloudMath.wrap(turned.y - after.y), 1e-6);
        // A long pause adds no more than the longest step
        final Vector2d paused = new Vector2d(CloudDrift.advance(south, start + 100 * SECOND));
        assertEquals(1, CloudMath.wrap(paused.y - turned.y), 1e-6);
    }
}
