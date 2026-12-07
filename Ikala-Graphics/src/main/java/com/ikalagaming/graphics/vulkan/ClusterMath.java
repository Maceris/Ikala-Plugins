package com.ikalagaming.graphics.vulkan;

import com.ikalagaming.graphics.scene.Projection;

import lombok.NonNull;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector4f;

import java.util.Arrays;

/**
 * The grid of clusters lights are sorted into, and the tests that decide which clusters a light
 * touches. {@code light_cull.comp} and {@code lights.frag} work these out the same way; keep them
 * in step with this.
 *
 * <p>The view is split into {@link #X} by {@link #Y} screen tiles, and each tile into {@link #Z}
 * slices by depth. The first slice runs from the camera to {@link #FIRST_SLICE_DEPTH}; the rest are
 * spaced exponentially from there out to the view distance, so each is about as deep as it is wide,
 * and the last also holds everything beyond. Depths are distances in front of the camera, so the
 * negated view space z.
 */
public final class ClusterMath {

    /** How many tiles across the screen. */
    public static final int X = 16;

    /** How many tiles down the screen, for a 16:9 screen's tiles to be square. */
    public static final int Y = 9;

    /** How many slices by depth. */
    public static final int Z = 24;

    /** How many clusters there are. */
    public static final int COUNT = X * Y * Z;

    /**
     * The most lights one cluster lists. A cluster that touches more keeps the strongest, judged by
     * {@link #strengthBucket(float, float, float)}, and the overflow is counted for the debug
     * window. Keeping the first ones in buffer order instead dropped near lights for far ones,
     * which showed as hard edges along the cluster tiles.
     */
    public static final int MAX_LIGHTS_PER_CLUSTER = 256;

    /** How many strength buckets a full cluster sorts its lights into, half an octave each. */
    public static final int STRENGTH_BUCKETS = 64;

    /**
     * Added to twice the log2 of a strength to get its bucket. Intensities are pre-exposed, so a
     * well exposed light at a meter is near 1, bucket 48; the buckets reach 2^-24 below that and
     * 2^8 above, and anything outside lands in the end buckets.
     */
    public static final int STRENGTH_BUCKET_OFFSET = 48;

    /**
     * The nearest a light is taken to be when judging its strength, in meters, so lights inside a
     * cluster don't all land in the top bucket.
     */
    public static final float NEAREST_STRENGTH_DISTANCE = 0.25f;

    /**
     * Where the first slice ends, in meters. Exponential slices starting at the near plane would
     * spend half of them on the first meter, where little is lit, so the first slice takes all of
     * it.
     */
    public static final float FIRST_SLICE_DEPTH = 1;

    /**
     * The scale from the log of a depth to a slice, for a view distance: the slices after the first
     * evenly divide the log of the depth range they cover.
     *
     * @param viewDistance How far the view reaches, in meters.
     * @return The scale, {@code (Z - 1) / ln(viewDistance / FIRST_SLICE_DEPTH)}.
     */
    public static float logScale(double viewDistance) {
        // Leave the exponential slices at least a doubling of depth to divide up
        final double far = Math.max(viewDistance, 2 * FIRST_SLICE_DEPTH);
        return (float) ((Z - 1) / Math.log(far / FIRST_SLICE_DEPTH));
    }

    /**
     * Which slice a depth is in.
     *
     * @param depth The distance in front of the camera, in meters.
     * @param logScale From {@link #logScale(double)}.
     * @return The slice, from 0 to {@code Z - 1}.
     */
    public static int slice(float depth, float logScale) {
        if (depth < FIRST_SLICE_DEPTH) {
            return 0;
        }
        final int slice = 1 + (int) Math.floor(Math.log(depth / FIRST_SLICE_DEPTH) * logScale);
        return Math.min(slice, Z - 1);
    }

    /**
     * Where a slice starts.
     *
     * @param slice The slice.
     * @param logScale From {@link #logScale(double)}.
     * @return The depth of its near edge, in meters.
     */
    public static float sliceStart(int slice, float logScale) {
        if (slice == 0) {
            return 0;
        }
        return (float) (FIRST_SLICE_DEPTH * Math.exp((slice - 1) / logScale));
    }

    /**
     * Where a slice ends. The last one reaches the far plane, holding everything past the view
     * distance.
     *
     * @param slice The slice.
     * @param logScale From {@link #logScale(double)}.
     * @return The depth of its far edge, in meters.
     */
    public static float sliceEnd(int slice, float logScale) {
        return slice == Z - 1 ? Projection.Z_FAR : sliceStart(slice + 1, logScale);
    }

    /**
     * The index of a cluster in the cluster buffers.
     *
     * @param x The tile across, from the left.
     * @param y The tile down, from the top.
     * @param z The slice.
     * @return The index.
     */
    public static int index(int x, int y, int z) {
        return x + X * (y + Y * z);
    }

    /**
     * The view space box around a cluster.
     *
     * @param x The tile across, from the left.
     * @param y The tile down, from the top.
     * @param z The slice.
     * @param inverseProjection The inverse of the projection matrix.
     * @param logScale From {@link #logScale(double)}.
     * @param min Where to store the box's lowest corner.
     * @param max Where to store the box's highest corner.
     */
    public static void bounds(
            int x,
            int y,
            int z,
            @NonNull Matrix4fc inverseProjection,
            float logScale,
            @NonNull Vector3f min,
            @NonNull Vector3f max) {
        final float near = sliceStart(z, logScale);
        final float far = sliceEnd(z, logScale);
        min.set(Float.POSITIVE_INFINITY);
        max.set(Float.NEGATIVE_INFINITY);
        final Vector3f direction = new Vector3f();
        final Vector3f corner = new Vector3f();
        for (int cornerY = y; cornerY <= y + 1; ++cornerY) {
            for (int cornerX = x; cornerX <= x + 1; ++cornerX) {
                ray(cornerX / (float) X, cornerY / (float) Y, inverseProjection, direction);
                direction.mul(near, corner);
                min.min(corner);
                max.max(corner);
                direction.mul(far, corner);
                min.min(corner);
                max.max(corner);
            }
        }
    }

    /**
     * The view space ray through a point on the screen, scaled to reach one meter in front of the
     * camera.
     *
     * @param u How far across the screen, from 0 at the left to 1 at the right.
     * @param v How far down the screen, from 0 at the top to 1 at the bottom.
     * @param inverseProjection The inverse of the projection matrix.
     * @param dest Where to store the ray.
     */
    public static void ray(
            float u, float v, @NonNull Matrix4fc inverseProjection, @NonNull Vector3f dest) {
        // The same flip as lights.frag: the scene is drawn y up, the screen counts y down
        final Vector4f point = new Vector4f(u * 2 - 1, 1 - v * 2, 0.5f, 1).mul(inverseProjection);
        dest.set(point.x, point.y, point.z).div(point.w);
        dest.div(-dest.z);
    }

    /**
     * Whether a sphere touches a box.
     *
     * @param center The sphere's center.
     * @param radius The sphere's radius.
     * @param min The box's lowest corner.
     * @param max The box's highest corner.
     * @return True if any of the sphere is in the box.
     */
    public static boolean sphereTouchesBox(
            @NonNull Vector3fc center,
            float radius,
            @NonNull Vector3fc min,
            @NonNull Vector3fc max) {
        final float dx = Math.max(Math.max(min.x() - center.x(), 0), center.x() - max.x());
        final float dy = Math.max(Math.max(min.y() - center.y(), 0), center.y() - max.y());
        final float dz = Math.max(Math.max(min.z() - center.z(), 0), center.z() - max.z());
        return dx * dx + dy * dy + dz * dz <= radius * radius;
    }

    /**
     * Whether a spotlight's cone touches a box, tested against the sphere around the box: within
     * reach of the light, inside the cone's angle, and not behind the light.
     *
     * @param position The light's position.
     * @param direction Which way it points, normalized.
     * @param range How far it reaches.
     * @param cosOuter The cosine of the angle from its axis where it ends.
     * @param min The box's lowest corner.
     * @param max The box's highest corner.
     * @return False if the cone certainly misses the box.
     */
    public static boolean coneTouchesBox(
            @NonNull Vector3fc position,
            @NonNull Vector3fc direction,
            float range,
            float cosOuter,
            @NonNull Vector3fc min,
            @NonNull Vector3fc max) {
        if (!sphereTouchesBox(position, range, min, max)) {
            return false;
        }
        final Vector3f center = new Vector3f(min).add(max).mul(0.5f);
        final float radius = new Vector3f(max).sub(min).length() * 0.5f;
        final Vector3f toCenter = center.sub(position);
        final float along = toCenter.dot(direction);
        final float sinOuter = (float) Math.sqrt(Math.max(0, 1 - cosOuter * cosOuter));
        // The distance from the sphere's center to the cone's surface, outward positive
        final float across =
                (float) Math.sqrt(Math.max(0, toCenter.lengthSquared() - along * along));
        final float distance = cosOuter * across - along * sinOuter;
        // A cone wider than a half sphere also reaches behind the light
        final boolean behind = cosOuter >= 0 && along < -radius;
        return distance <= radius && !behind;
    }

    /**
     * How strongly a light can reach a cluster, as a bucket: its power with the windowed falloff at
     * the nearest point of the cluster's box. Stronger lights get higher buckets.
     *
     * @param power The light's pre-exposed intensity times the luminance of its color.
     * @param distance The distance from the light to the nearest point of the box, 0 inside it.
     * @param range How far the light reaches.
     * @return The bucket, from 0 to {@code STRENGTH_BUCKETS - 1}.
     */
    public static int strengthBucket(float power, float distance, float range) {
        final float near = Math.max(distance, NEAREST_STRENGTH_DISTANCE);
        final float ratio = near / range;
        final float r2 = ratio * ratio;
        final float strength = power * Math.clamp(1 - r2 * r2, 0.0f, 1.0f) / (near * near);
        if (strength <= 0) {
            return 0;
        }
        final int bucket =
                (int) Math.floor(2 * Math.log(strength) / Math.log(2)) + STRENGTH_BUCKET_OFFSET;
        return Math.clamp(bucket, 0, STRENGTH_BUCKETS - 1);
    }

    /**
     * Which lights a full cluster keeps, the way {@code light_cull.comp} picks them: every light in
     * a bucket above the one where the list fills up, and that bucket's lights in order until it is
     * full.
     *
     * @param buckets Each light's {@link #strengthBucket(float, float, float)}, in buffer order.
     * @param limit The most lights to keep.
     * @return Whether each light is kept.
     */
    public static boolean[] keptLights(int @NonNull [] buckets, int limit) {
        final boolean[] kept = new boolean[buckets.length];
        if (buckets.length <= limit) {
            Arrays.fill(kept, true);
            return kept;
        }
        final int[] histogram = new int[STRENGTH_BUCKETS];
        for (int bucket : buckets) {
            ++histogram[bucket];
        }
        int cutoff = STRENGTH_BUCKETS;
        int room = 0;
        int counted = 0;
        for (int bucket = STRENGTH_BUCKETS - 1; bucket >= 0; --bucket) {
            cutoff = bucket;
            if (counted + histogram[bucket] >= limit) {
                room = limit - counted;
                break;
            }
            counted += histogram[bucket];
        }
        for (int i = 0; i < buckets.length; ++i) {
            if (buckets[i] > cutoff) {
                kept[i] = true;
            } else if (buckets[i] == cutoff && room > 0) {
                kept[i] = true;
                --room;
            }
        }
        return kept;
    }

    private ClusterMath() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
