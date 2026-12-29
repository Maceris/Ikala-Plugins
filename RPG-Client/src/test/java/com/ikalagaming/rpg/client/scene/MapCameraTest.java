package com.ikalagaming.rpg.client.scene;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/** Tests looking around. */
class MapCameraTest {

    private static final double NEAR = 1e-6;

    private final MapCamera camera = new MapCamera();

    /** Let it catch up. */
    private void settle(Vector3d character) {
        for (int i = 0; i < 300; ++i) {
            camera.update(character, 1 / 60.0);
        }
    }

    @Test
    void itFollowsTheCharacterUntilMoved() {
        settle(new Vector3d(5, 0, 2));
        assertEquals(5, camera.getFocus().x, NEAR);
        camera.move(1, 0, 0.1);
        settle(new Vector3d(9, 0, 9));
        assertFalse(camera.isFollowing());
        assertTrue(camera.getFocus().x > 5 && camera.getFocus().x < 9);
        assertEquals(2, camera.getFocus().z, NEAR);
        camera.follow();
        settle(new Vector3d(9, 0, 9));
        assertEquals(9, camera.getFocus().z, NEAR);
    }

    @Test
    void movingGoesTheWayTheCameraLooks() {
        camera.turn(90, 0);
        settle(new Vector3d());
        assertTrue(camera.getEye().x < -5, "It looks east, so it is in the west");
        camera.move(0, 1, 0.1);
        settle(null);
        assertTrue(camera.getFocus().x > 0.1);
        assertEquals(0, camera.getFocus().z, NEAR);
    }

    @Test
    void goingTwoWaysAtOnceIsNotFaster() {
        camera.set(new Vector3d(), 0, 40, 10);
        camera.move(1, 0, 0.1);
        settle(null);
        final double straight = camera.getFocus().x;
        camera.set(new Vector3d(), 0, 40, 10);
        camera.move(1, 1, 0.1);
        settle(null);
        assertEquals(straight, Math.hypot(camera.getFocus().x, camera.getFocus().z), NEAR);
    }

    @Test
    void tiltAndDistanceHaveLimits() {
        camera.turn(0, 500);
        camera.zoom(-100);
        settle(null);
        assertEquals(MapCamera.MOST_PITCH, camera.getPitch(), NEAR);
        assertEquals(MapCamera.FURTHEST, camera.getDistance(), NEAR);
        camera.turn(0, -500);
        camera.zoom(100);
        settle(null);
        assertEquals(MapCamera.LEAST_PITCH, camera.getPitch(), NEAR);
        assertEquals(MapCamera.NEAREST, camera.getDistance(), NEAR);
    }

    @Test
    void theNumberOfFramesMakesNoDifference() {
        final MapCamera other = new MapCamera();
        camera.turn(90, 0);
        other.turn(90, 0);
        camera.update(null, 0.1);
        for (int i = 0; i < 10; ++i) {
            other.update(null, 0.01);
        }
        assertEquals(camera.getYaw(), other.getYaw(), NEAR);
    }
}
