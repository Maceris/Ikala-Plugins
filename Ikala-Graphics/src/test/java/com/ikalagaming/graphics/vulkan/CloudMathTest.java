package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.scene.Clouds;

import org.joml.Vector2d;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Tests for {@link CloudMath}. */
class CloudMathTest {

    private static final double EPSILON = 1e-6;

    @Test
    void noiseTilesFitThePeriod() {
        // The offset is wrapped to the period, so every noise must repeat a whole number of times
        // in it, or the clouds would jump at the wrap
        for (double tile :
                new double[] {
                    CloudMath.SHAPE_TILE, CloudMath.DETAIL_TILE, CloudMath.WEATHER_TILE
                }) {
            final double repeats = CloudMath.PERIOD / tile;
            assertEquals(Math.rint(repeats), repeats, EPSILON, "Tile " + tile);
        }
    }

    @Test
    void wrapStaysInThePeriod() {
        assertEquals(5, CloudMath.wrap(5), EPSILON);
        assertEquals(5, CloudMath.wrap(CloudMath.PERIOD + 5), EPSILON);
        assertEquals(CloudMath.PERIOD - 5, CloudMath.wrap(-5), EPSILON);
        assertEquals(0, CloudMath.wrap(-CloudMath.PERIOD), EPSILON);
    }

    @Test
    void noCloudsWriteZeros() {
        final ByteBuffer buffer = buffer();
        for (int i = 0; i < buffer.capacity(); ++i) {
            buffer.put(i, (byte) 1);
        }
        CloudMath.putLayer(buffer, 0, null, new Vector3d(1, 2, 3), new Vector2d(100, 0));
        for (int i = 0; i < ShaderBindings.Light.CloudLayer.SIZEOF; ++i) {
            assertEquals(0, buffer.get(i), "Byte " + i);
        }
        CloudMath.putLayer(buffer, 0, Clouds.of(0), new Vector3d(1, 2, 3), new Vector2d(100, 0));
        assertEquals(0, buffer.getFloat(ShaderBindings.Light.CloudLayer.SHAPE + 8));
    }

    @Test
    void layerDriftsWithTheWind() {
        final ByteBuffer buffer = buffer();
        final Clouds clouds = new Clouds(0.5f, 1000, 2000, 0.04f, 10, -5);
        CloudMath.putLayer(buffer, 0, clouds, new Vector3d(100, 64, 200), new Vector2d(30, -15));
        final int shape = ShaderBindings.Light.CloudLayer.SHAPE;
        assertEquals(1000, buffer.getFloat(shape), EPSILON);
        assertEquals(2000, buffer.getFloat(shape + 4), EPSILON);
        assertEquals(0.5f, buffer.getFloat(shape + 8), EPSILON);
        assertEquals(0.04f, buffer.getFloat(shape + 12), EPSILON);
        final int noise = ShaderBindings.Light.CloudLayer.NOISE_OFFSET;
        // The clouds move with the wind, so the noise under a point moves against it
        assertEquals(70, buffer.getFloat(noise), 1e-3);
        assertEquals(64, buffer.getFloat(noise + 4), 1e-3);
        assertEquals(215, buffer.getFloat(noise + 8), 1e-3);
        assertEquals(64, buffer.getFloat(noise + 12), 1e-3);
    }

    @Test
    void shadowCornerSnapsToTexels() {
        final Clouds clouds = Clouds.of(0.5f);
        final Vector3f up = new Vector3f(0, 1, 0);
        final double texel = CloudMath.SHADOW_REACH / CloudMath.SHADOW_SIZE;
        for (double camera : new double[] {0, 12.3, -7000.5, 123_456.7}) {
            final double corner = CloudMath.shadowCorner(camera, 64, clouds, up, true);
            final double world = corner + camera;
            assertEquals(Math.rint(world / texel), world / texel, 1e-6, "At " + camera);
            // A sun straight up centers the map on the camera
            assertTrue(-corner >= CloudMath.SHADOW_REACH / 2 - EPSILON, "At " + camera);
            assertTrue(-corner < CloudMath.SHADOW_REACH / 2 + texel + EPSILON, "At " + camera);
        }
    }

    @Test
    void shadowFollowsTheSunRay() {
        final Clouds clouds = Clouds.of(0.5f);
        final Vector3f low = new Vector3f(1, 1, 0).normalize();
        final double middle = 0.5 * (clouds.bottom() + clouds.top());
        final double corner = CloudMath.shadowCorner(0, 0, clouds, low, true);
        // Centered a layer's middle height along x from the camera, within a texel
        final double center = corner + CloudMath.SHADOW_REACH / 2;
        assertEquals(middle, center, CloudMath.SHADOW_REACH / CloudMath.SHADOW_SIZE);
        // A sun below the lowest is held there, keeping the map near
        final Vector3f set = new Vector3f(1, 0, 0);
        final double far = CloudMath.shadowCorner(0, 0, clouds, set, true);
        assertEquals(
                middle / CloudMath.LOW_SUN,
                far + CloudMath.SHADOW_REACH / 2,
                CloudMath.SHADOW_REACH / CloudMath.SHADOW_SIZE);
    }

    @Test
    void captureKeyChangesAsCloudsDo() {
        final Clouds clouds = new Clouds(0.5f, 1000, 2000, 0.04f, 10, 0);
        final Vector3d camera = new Vector3d();
        assertEquals(0, CloudMath.captureKey(null, camera, new Vector2d()));
        assertEquals(0, CloudMath.captureKey(Clouds.of(0), camera, new Vector2d()));
        final int key = CloudMath.captureKey(clouds, camera, new Vector2d(10, 0));
        assertNotEquals(0, key);
        // Drifting less than the capture step keeps it
        assertEquals(key, CloudMath.captureKey(clouds, camera, new Vector2d(100, 0)));
        assertNotEquals(
                key,
                CloudMath.captureKey(
                        clouds, camera, new Vector2d(10 + CloudMath.CAPTURE_DRIFT, 0)));
        // So does the camera moving
        assertNotEquals(
                key,
                CloudMath.captureKey(
                        clouds, new Vector3d(0, 0, CloudMath.CAPTURE_DRIFT), new Vector2d(10, 0)));
        assertNotEquals(
                key,
                CloudMath.captureKey(
                        new Clouds(0.7f, 1000, 2000, 0.04f, 10, 0), camera, new Vector2d(10, 0)));
    }

    private static ByteBuffer buffer() {
        return ByteBuffer.allocate(ShaderBindings.Light.CloudLayer.SIZEOF)
                .order(ByteOrder.nativeOrder());
    }
}
