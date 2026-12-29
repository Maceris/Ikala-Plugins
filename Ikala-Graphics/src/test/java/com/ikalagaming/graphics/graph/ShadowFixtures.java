package com.ikalagaming.graphics.graph;

import com.ikalagaming.graphics.scene.Camera;
import com.ikalagaming.graphics.scene.Projection;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.util.stream.Stream;

/** Views and shadow maps for tests of how shadow maps are placed. */
final class ShadowFixtures {

    /** Which way the sun shines. */
    static final Vector3f SUN = new Vector3f(0.3f, -0.85f, 0.4f).normalize();

    private static final int WIDTH = 1920;
    private static final int HEIGHT = 1080;

    private ShadowFixtures() {}

    /**
     * A camera.
     *
     * @param x Where it is, along x.
     * @param y Where it is, along y.
     * @param z Where it is, along z.
     * @param pitch How far down it looks, in radians.
     * @param yaw How far around it is turned, in radians.
     * @return The camera.
     */
    static Camera camera(double x, double y, double z, float pitch, float yaw) {
        final Camera camera = new Camera();
        camera.setPosition(x, y, z);
        camera.setRotation(pitch, yaw);
        return camera;
    }

    /**
     * The view the tests' cameras see.
     *
     * @return The projection.
     */
    static Projection projection() {
        return new Projection(WIDTH, HEIGHT);
    }

    /**
     * Cascades to be planned.
     *
     * @return One of each.
     */
    static CascadeShadowSplit[] cascades() {
        return Stream.generate(CascadeShadowSplit::new)
                .limit(CascadeShadowSplit.SHADOW_MAP_CASCADE_COUNT)
                .toArray(CascadeShadowSplit[]::new);
    }

    /**
     * Where a world point lands in a shadow map.
     *
     * @param view The map's view.
     * @param camera Where the camera it was planned for is, the render space origin.
     * @param world The world point.
     * @return The texel coordinates, x and y, and the depth.
     */
    static Vector3f texelOf(CascadeShadowSplit view, Vector3dc camera, Vector3d world) {
        final Vector3d render = world.sub(camera, new Vector3d());
        final Vector4f clip =
                new Vector4f((float) render.x, (float) render.y, (float) render.z, 1)
                        .mul(view.getProjViewMatrix());
        return new Vector3f(
                (clip.x / clip.w * 0.5f + 0.5f) * view.getMapSize(),
                (clip.y / clip.w * 0.5f + 0.5f) * view.getMapSize(),
                clip.z / clip.w);
    }
}
