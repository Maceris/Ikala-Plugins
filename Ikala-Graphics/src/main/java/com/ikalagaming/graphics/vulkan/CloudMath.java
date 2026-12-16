package com.ikalagaming.graphics.vulkan;

import com.ikalagaming.graphics.scene.Clouds;

import lombok.NonNull;
import org.joml.Vector2dc;
import org.joml.Vector3dc;
import org.joml.Vector3fc;

import java.nio.ByteBuffer;

/**
 * The clouds' numbers the CPU works out for the shaders, see {@code cloud_layer.glsl} and {@code
 * clouds.glsl}: where the layer and its noise are relative to the camera, where the clouds' shadow
 * map lies, and when the sky's light must be captured again as they drift.
 */
public final class CloudMath {

    /** How far the clouds' shape noise reaches before it repeats, in meters. */
    public static final double SHAPE_TILE = 3000;

    /** How far their detail noise reaches before it repeats, in meters. */
    public static final double DETAIL_TILE = 300;

    /** How far their weather noise reaches before it repeats, in meters. */
    public static final double WEATHER_TILE = 40_000;

    /** The noises' common period, which the offset to them is wrapped to, keeping it small. */
    public static final double PERIOD = 120_000;

    /** The clouds' shadow map's texels along each side. */
    public static final int SHADOW_SIZE = 512;

    /** How far the clouds' shadow map reaches along each side, in meters. */
    public static final double SHADOW_REACH = 16_000;

    /** The lowest the sun is taken to be for the shadow map, its direction's height. */
    public static final float LOW_SUN = 0.05f;

    /** How far the clouds drift before the sky's light is captured again, in meters. */
    public static final double CAPTURE_DRIFT = 500;

    /** Steps the coverage and density are told apart in for the capture. */
    private static final float CAPTURE_STEPS = 64;

    /**
     * Wrap a coordinate to the noises' period.
     *
     * @param value The coordinate, in meters.
     * @return It wrapped to 0 up to {@link #PERIOD}.
     */
    static double wrap(double value) {
        final double wrapped = value % PERIOD;
        return wrapped < 0 ? wrapped + PERIOD : wrapped;
    }

    /**
     * Write the clouds' layer for the shaders: {@code CloudLayer} in {@code cloud_layer.glsl}.
     * Noise drifts with the wind, so the clouds over a place move on as time passes. All zero for
     * none.
     *
     * @param buffer Where to write.
     * @param offset Where in it.
     * @param clouds The clouds, or null for none.
     * @param camera The camera's position.
     * @param drift How far the clouds have drifted with the wind along x and z, in meters, see
     *     {@link CloudDrift}.
     */
    public static void putLayer(
            @NonNull ByteBuffer buffer,
            int offset,
            Clouds clouds,
            @NonNull Vector3dc camera,
            @NonNull Vector2dc drift) {
        if (clouds == null || !clouds.visible()) {
            for (int i = 0; i < ShaderBindings.Light.CloudLayer.SIZEOF; i += Float.BYTES) {
                buffer.putFloat(offset + i, 0);
            }
            return;
        }
        final int shape = offset + ShaderBindings.Light.CloudLayer.SHAPE;
        buffer.putFloat(shape, clouds.bottom());
        buffer.putFloat(shape + Float.BYTES, clouds.top());
        buffer.putFloat(shape + 2 * Float.BYTES, clouds.coverage());
        buffer.putFloat(shape + 3 * Float.BYTES, clouds.density());
        final int noise = offset + ShaderBindings.Light.CloudLayer.NOISE_OFFSET;
        buffer.putFloat(noise, (float) wrap(camera.x() - drift.x()));
        buffer.putFloat(noise + Float.BYTES, (float) wrap(camera.y()));
        buffer.putFloat(noise + 2 * Float.BYTES, (float) wrap(camera.z() - drift.y()));
        buffer.putFloat(noise + 3 * Float.BYTES, (float) camera.y());
    }

    /**
     * How far across a sun ray moves per meter it climbs, as {@code cloudShadowSlope} has it.
     *
     * @param toSun Toward the sun, y up.
     * @param x Whether to give the x part, else the z part.
     * @return The slope.
     */
    static double slope(@NonNull Vector3fc toSun, boolean x) {
        final double up = Math.max(toSun.y(), LOW_SUN);
        return (x ? toSun.x() : toSun.z()) / up;
    }

    /**
     * Where the clouds' shadow map's least corner lies along one axis, in render space: centered
     * where the sun ray through the camera crosses the layer's middle, so the ground around the
     * camera is near the map's middle even under a low sun, snapped to its texels in the world so
     * the shadows don't crawl as the camera moves.
     *
     * @param camera The camera's coordinate along the axis, in the world.
     * @param cameraHeight The camera's world height.
     * @param clouds The clouds.
     * @param toSun Toward the sun, y up.
     * @param x Whether the axis is x, else z.
     * @return The corner's coordinate less the camera's.
     */
    public static double shadowCorner(
            double camera,
            double cameraHeight,
            @NonNull Clouds clouds,
            @NonNull Vector3fc toSun,
            boolean x) {
        final double middle = 0.5 * ((double) clouds.bottom() + clouds.top());
        final double crossing = camera + slope(toSun, x) * (middle - cameraHeight);
        final double texel = SHADOW_REACH / SHADOW_SIZE;
        return (Math.floor(crossing / texel) - SHADOW_SIZE / 2.0) * texel - camera;
    }

    /**
     * A key for the sky's light's capture, which changes when the clouds change enough to see, or
     * the clouds over the camera are {@link #CAPTURE_DRIFT} meters from where they were, as they
     * drift or the camera moves.
     *
     * @param clouds The clouds, or null for none.
     * @param camera The camera's position.
     * @param drift How far they have drifted along x and z, in meters.
     * @return The key, 0 for no clouds.
     */
    public static int captureKey(
            Clouds clouds, @NonNull Vector3dc camera, @NonNull Vector2dc drift) {
        if (clouds == null || !clouds.visible()) {
            return 0;
        }
        final long acrossX = (long) Math.floor(wrap(camera.x() - drift.x()) / CAPTURE_DRIFT);
        final long acrossZ = (long) Math.floor(wrap(camera.z() - drift.y()) / CAPTURE_DRIFT);
        int key = Math.round(clouds.coverage() * CAPTURE_STEPS);
        key = 31 * key + Math.round(clouds.density() * CAPTURE_STEPS * CAPTURE_STEPS);
        key = 31 * key + Float.hashCode(clouds.bottom());
        key = 31 * key + Float.hashCode(clouds.top());
        key = 31 * key + Long.hashCode(acrossX);
        key = 31 * key + Long.hashCode(acrossZ);
        // 0 stands for none
        return key == 0 ? 1 : key;
    }

    /** Static helpers only. */
    private CloudMath() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
