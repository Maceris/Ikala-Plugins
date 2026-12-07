package com.ikalagaming.graphics.graph;

import lombok.NonNull;
import org.joml.Matrix4d;
import org.joml.Matrix4fc;
import org.joml.Vector3dc;

/**
 * The math of temporal anti-aliasing that doesn't need the GPU: where each frame's samples sit
 * within their pixels, and how a pixel finds where it was last frame. {@code taa.frag} does the
 * rest.
 */
public final class TaaMath {

    /**
     * How many frames the sample positions take to repeat. Eight points of the Halton (2, 3)
     * sequence cover a pixel evenly.
     */
    public static final int JITTER_SAMPLES = 8;

    /** The bases of the Halton sequence along x and y. */
    private static final int BASE_X = 2;

    private static final int BASE_Y = 3;

    /** Private constructor so this class is not instantiated. */
    private TaaMath() {}

    /**
     * One element of the Halton sequence: the index's digits in the base, mirrored behind the
     * point.
     *
     * @param index The index, from 1.
     * @param base The base, a prime.
     * @return A value in [0, 1).
     */
    public static double halton(int index, int base) {
        double result = 0;
        double fraction = 1;
        for (int i = index; i > 0; i /= base) {
            fraction /= base;
            result += fraction * (i % base);
        }
        return result;
    }

    /**
     * Where a frame's sample sits within its pixel, from its middle.
     *
     * @param frame The frame's number.
     * @return The offset in pixels along x and y, each in [-0.5, 0.5).
     */
    public static double[] jitter(long frame) {
        return new double[] {jitterX(frame), jitterY(frame)};
    }

    /**
     * Where a frame's sample sits within its pixel along x, from its middle, without making an
     * array as {@link #jitter(long)} does.
     *
     * @param frame The frame's number.
     * @return The offset in pixels, in [-0.5, 0.5).
     */
    public static double jitterX(long frame) {
        return halton(jitterIndex(frame), BASE_X) - 0.5;
    }

    /**
     * Where a frame's sample sits within its pixel along y, from its middle.
     *
     * @param frame The frame's number.
     * @return The offset in pixels, in [-0.5, 0.5).
     */
    public static double jitterY(long frame) {
        return halton(jitterIndex(frame), BASE_Y) - 0.5;
    }

    /**
     * Which element of the sequence a frame uses.
     *
     * @param frame The frame's number.
     * @return The element, from 1.
     */
    private static int jitterIndex(long frame) {
        // Skip the sequence's first element, 0, which would put every eighth frame on the middle
        return (int) Math.floorMod(frame, JITTER_SAMPLES) + 1;
    }

    /**
     * The matrix taking a point in this frame's clip space to where it was in last frame's clip
     * space, for a world that stood still. Positions are relative to the camera, so the camera's
     * move between the frames sits between the two.
     *
     * @param projection This frame's projection, without jitter.
     * @param view This frame's view matrix, which only rotates.
     * @param previousProjection Last frame's projection, without jitter.
     * @param previousView Last frame's view matrix.
     * @param cameraMove How far the camera moved since last frame, this position less the last.
     * @return The matrix.
     */
    public static Matrix4d reprojection(
            @NonNull Matrix4fc projection,
            @NonNull Matrix4fc view,
            @NonNull Matrix4fc previousProjection,
            @NonNull Matrix4fc previousView,
            @NonNull Vector3dc cameraMove) {
        return reprojection(
                projection,
                view,
                previousProjection,
                previousView,
                cameraMove,
                new Matrix4d(),
                new Matrix4d());
    }

    /**
     * The reprojection matrix, see {@link #reprojection(Matrix4fc, Matrix4fc, Matrix4fc, Matrix4fc,
     * Vector3dc)}, into a matrix.
     *
     * @param projection This frame's projection, without jitter.
     * @param view This frame's view matrix, which only rotates.
     * @param previousProjection Last frame's projection, without jitter.
     * @param previousView Last frame's view matrix.
     * @param cameraMove How far the camera moved since last frame, this position less the last.
     * @param out Receives the matrix.
     * @param temp A matrix to work in.
     * @return The output.
     */
    public static Matrix4d reprojection(
            @NonNull Matrix4fc projection,
            @NonNull Matrix4fc view,
            @NonNull Matrix4fc previousProjection,
            @NonNull Matrix4fc previousView,
            @NonNull Vector3dc cameraMove,
            @NonNull Matrix4d out,
            @NonNull Matrix4d temp) {
        final Matrix4d toRender = temp.set(projection).mul(view).invert();
        return previousViewProjection(previousProjection, previousView, cameraMove, out)
                .mul(toRender);
    }

    /**
     * The matrix taking a point in this frame's render space, relative to this frame's camera, to
     * last frame's clip space, without jitter. Vertex shaders project where a moving point was last
     * frame with it, for motion vectors.
     *
     * @param previousProjection Last frame's projection, without jitter.
     * @param previousView Last frame's view matrix.
     * @param cameraMove How far the camera moved since last frame, this position less the last.
     * @param out Receives the matrix.
     * @return The output.
     */
    public static Matrix4d previousViewProjection(
            @NonNull Matrix4fc previousProjection,
            @NonNull Matrix4fc previousView,
            @NonNull Vector3dc cameraMove,
            @NonNull Matrix4d out) {
        return out.set(previousProjection)
                .mul(previousView)
                .translate(cameraMove.x(), cameraMove.y(), cameraMove.z());
    }
}
