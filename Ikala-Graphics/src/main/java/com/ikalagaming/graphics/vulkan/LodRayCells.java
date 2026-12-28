package com.ikalagaming.graphics.vulkan;

import com.ikalagaming.graphics.MeshHandle;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The clusters worlds' cuts draw, sorted into buckets of space for ray tracing, which builds one
 * structure for each. Render thread only.
 */
public final class LodRayCells {

    /**
     * The clusters a world's cut draws within one bucket of space, for ray tracing, see {@link
     * LodRenderer#rayCut}.
     *
     * @param world The world.
     * @param bucket The bucket, see {@link #rayBucket}, its lowest bit set for cut out clusters.
     * @param origin Where the world's positions are measured from, in the world.
     * @param meshes Each drawn cluster's mesh.
     * @param fingerprint A hash of which meshes, so a bucket whose clusters didn't change is known.
     * @param cutOut Whether its clusters are of cut out materials, such as leaves, which rays test
     *     against their textures; a bucket holds only one kind.
     */
    public record RayCell(
            long world,
            long bucket,
            double @NonNull [] origin,
            @NonNull MeshHandle[] meshes,
            long fingerprint,
            boolean cutOut) {}

    /** The edge of a bucket of space clusters are grouped into for ray tracing, in meters. */
    public static final int RAY_BUCKET_SIZE = 32;

    /** Bits of each axis in a bucket's key. */
    private static final int RAY_BUCKET_BITS = 21;

    /** A ray tracing bucket being filled. */
    private static final class RayBucket {
        /** Its world's origin. */
        final double[] origin;

        /** Its clusters' meshes. */
        final List<MeshHandle> meshes = new ArrayList<>();

        /** A hash of {@link #meshes}. */
        long fingerprint;

        /** Whether its clusters are of cut out materials. */
        final boolean cutOut;

        /**
         * A bucket.
         *
         * @param origin Its world's origin.
         * @param key Its key, which starts the hash.
         * @param cutOut Whether its clusters are of cut out materials.
         */
        RayBucket(double @NonNull [] origin, long key, boolean cutOut) {
            this.origin = origin;
            this.cutOut = cutOut;
            fingerprint = key;
        }
    }

    /** The buckets filled, by world, then bucket. */
    private final Map<Long, Map<Long, RayBucket>> buckets = new LinkedHashMap<>();

    /**
     * Add a cluster that is drawn.
     *
     * @param world The world.
     * @param origin Where the world's positions are measured from, in the world.
     * @param mesh The cluster's mesh.
     * @param cutOut Whether it is of a cut out material.
     */
    void add(long world, double @NonNull [] origin, @NonNull MeshHandle mesh, boolean cutOut) {
        final long key = rayBucket(mesh) << 1 | (cutOut ? 1 : 0);
        final RayBucket bucket =
                buckets.computeIfAbsent(world, id -> new LinkedHashMap<>())
                        .computeIfAbsent(key, k -> new RayBucket(origin, k, cutOut));
        bucket.meshes.add(mesh);
        bucket.fingerprint = bucket.fingerprint * 31 + mesh.slot();
        bucket.fingerprint = bucket.fingerprint * 31 + mesh.generation();
    }

    /** Forget what was added. */
    void clear() {
        buckets.clear();
    }

    /**
     * Take every bucket, leaving none.
     *
     * @return The buckets with clusters in them.
     */
    List<RayCell> take() {
        final List<RayCell> result = new ArrayList<>();
        for (Map.Entry<Long, Map<Long, RayBucket>> world : buckets.entrySet()) {
            for (Map.Entry<Long, RayBucket> entry : world.getValue().entrySet()) {
                final RayBucket bucket = entry.getValue();
                result.add(
                        new RayCell(
                                world.getKey(),
                                entry.getKey(),
                                bucket.origin,
                                bucket.meshes.toArray(new MeshHandle[0]),
                                bucket.fingerprint,
                                bucket.cutOut));
            }
        }
        buckets.clear();
        return result;
    }

    /**
     * The bucket of space a cluster goes in for ray tracing: by its least corner, in steps of
     * {@link #RAY_BUCKET_SIZE}, each axis's step in {@value #RAY_BUCKET_BITS} bits.
     *
     * @param mesh The cluster's mesh.
     * @return The bucket's key.
     */
    private static long rayBucket(@NonNull MeshHandle mesh) {
        final long mask = (1L << RAY_BUCKET_BITS) - 1;
        final long x = (long) Math.floor(mesh.aabbMin().x() / RAY_BUCKET_SIZE) & mask;
        final long y = (long) Math.floor(mesh.aabbMin().y() / RAY_BUCKET_SIZE) & mask;
        final long z = (long) Math.floor(mesh.aabbMin().z() / RAY_BUCKET_SIZE) & mask;
        return x << (2 * RAY_BUCKET_BITS) | y << RAY_BUCKET_BITS | z;
    }
}
