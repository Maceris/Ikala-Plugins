package com.ikalagaming.graphics.graph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.scene.Camera;
import com.ikalagaming.graphics.scene.Projection;
import com.ikalagaming.graphics.scene.Scene;

import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** How the sun's shadow cascades are fitted around the view. */
class CascadeFitTest {

    /**
     * Fit the cascades as a frame does, with nothing kept from the frames before.
     *
     * @param camera The camera.
     * @param shadowDistance How far the shadows reach.
     * @param cached Whether the far cascades are kept in place in the world.
     * @return The cascades.
     */
    private static CascadeShadowSplit[] fit(Camera camera, double shadowDistance, boolean cached) {
        CascadeShadowSplit[] cascades = ShadowFixtures.cascades();
        new SunShadowCache()
                .plan(
                        cascades,
                        ShadowFixtures.projection().getInverseProjectionMatrix(),
                        camera.getInvViewMatrix(),
                        camera.getPosition(),
                        ShadowFixtures.SUN,
                        shadowDistance,
                        cached);
        return cascades;
    }

    @Test
    void splitsGrowAndEndAtTheShadowDistance() {
        float[] depths = CascadeShadowSplit.splitDepths(Scene.DEFAULT_VIEW_DISTANCE);
        float previous = Projection.Z_NEAR;
        for (float depth : depths) {
            assertTrue(depth > previous);
            previous = depth;
        }
        assertEquals(Scene.DEFAULT_VIEW_DISTANCE, depths[depths.length - 1], 1e-3);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void turningKeepsTheTexelSize(boolean cached) {
        CascadeShadowSplit[] facing = fit(ShadowFixtures.camera(10, 40, -5, 0.3f, 0), 192, cached);
        for (float yaw = 0.1f; yaw < 2 * Math.PI; yaw += 0.37f) {
            CascadeShadowSplit[] turned =
                    fit(ShadowFixtures.camera(10, 40, -5, 0.3f, yaw), 192, cached);
            for (int i = 0; i < facing.length; ++i) {
                assertEquals(facing[i].getTexelSize(), turned[i].getTexelSize(), "Cascade " + i);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void movingKeepsTheWorldOnTheSameTexelGrid(boolean cached) {
        // A point on the ground, and the camera creeping past it by less than a texel at a time
        Vector3d ground = new Vector3d(3.3, 0, 7.9);
        Camera start = ShadowFixtures.camera(0, 20, 0, 0.6f, 0.5f);
        CascadeShadowSplit[] first = fit(start, 192, cached);
        for (int step = 1; step <= 20; ++step) {
            double offset = step * 0.0037;
            Camera moved = ShadowFixtures.camera(offset, 20, offset * 0.5, 0.6f, 0.5f);
            CascadeShadowSplit[] later = fit(moved, 192, cached);
            for (int i = 0; i < first.length; ++i) {
                Vector3f before = ShadowFixtures.texelOf(first[i], start.getPosition(), ground);
                Vector3f after = ShadowFixtures.texelOf(later[i], moved.getPosition(), ground);
                // Snapped by whole texels, so the fraction within a texel never changes
                float dx = after.x - before.x;
                float dy = after.y - before.y;
                assertEquals(Math.round(dx), dx, 0.01, "Cascade " + i + " step " + step);
                assertEquals(Math.round(dy), dy, 0.01, "Cascade " + i + " step " + step);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void theSliceAndCastersTowardTheSunAreInside(boolean cached) {
        Camera camera = ShadowFixtures.camera(-40, 25, 12, 0.4f, 2.1f);
        CascadeShadowSplit[] cascades = fit(camera, 192, cached);
        Matrix4f inverseProjection = ShadowFixtures.projection().getInverseProjectionMatrix();
        float near = Projection.Z_NEAR;
        for (CascadeShadowSplit cascade : cascades) {
            float far = -cascade.getSplitDistance();
            // Every corner of the slice is inside the map, with the filter's texels to spare
            for (int y = -1; y <= 1; y += 2) {
                for (int x = -1; x <= 1; x += 2) {
                    Vector4f point = new Vector4f(x, y, 0.5f, 1).mul(inverseProjection);
                    Vector3f ray = new Vector3f(point.x, point.y, point.z).div(point.w);
                    ray.div(-ray.z);
                    for (float depth : new float[] {near, far}) {
                        Vector3f render =
                                camera.getInvViewMatrix()
                                        .transformPosition(new Vector3f(ray).mul(depth));
                        Vector3d world = new Vector3d(render).add(camera.getPosition());
                        Vector3f texel =
                                ShadowFixtures.texelOf(cascade, camera.getPosition(), world);
                        assertTrue(texel.x >= 2 && texel.x <= cascade.getMapSize() - 2);
                        assertTrue(texel.y >= 2 && texel.y <= cascade.getMapSize() - 2);
                        assertTrue(texel.z > 0 && texel.z < 1);

                        // And something standing the caster reach toward the sun from it
                        Vector3d caster =
                                new Vector3d(world)
                                        .sub(
                                                new Vector3d(ShadowFixtures.SUN)
                                                        .mul(
                                                                CascadeShadowSplit.CASTER_REACH
                                                                        * 0.99));
                        assertTrue(
                                ShadowFixtures.texelOf(cascade, camera.getPosition(), caster).z > 0,
                                "Caster clipped");
                    }
                }
            }
            near = far;
        }
    }
}
