package com.ikalagaming.graphics.vulkan;

import com.ikalagaming.graphics.graph.TaaMath;
import com.ikalagaming.graphics.scene.Scene;

import lombok.NonNull;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Vector3d;

import java.nio.ByteBuffer;

/**
 * The camera a pass drew with last frame, for passes that blend each frame into a history of the
 * ones before. Each frame, begin, then keep the frame's camera once its history is written, or
 * forget the history if it isn't. Render thread only; it allocates nothing.
 */
public final class CameraHistory {

    /** How far the camera may move in a frame, in meters, before the history starts over. */
    private static final double MAX_CAMERA_MOVE = 2;

    /** Whether last frame wrote a history this one can read. */
    private boolean valid;

    /** The size drawn last frame, in pixels. */
    private int previousWidth;

    private int previousHeight;

    /** The view the history was drawn from, 0 for the world: another view's can't be blended. */
    private int previousViewID;

    /** Last frame's projection, without jitter. */
    private final Matrix4f previousProjection = new Matrix4f();

    /** Last frame's view matrix. */
    private final Matrix4f previousView = new Matrix4f();

    /** Where the camera was last frame. */
    private final Vector3d previousCamera = new Vector3d();

    /** The size drawn this frame, in pixels. */
    private int width;

    private int height;

    /** This frame's view, 0 for the world. */
    private int viewID;

    /** This frame's projection, without jitter. */
    private final Matrix4f projection = new Matrix4f();

    /** This frame's view matrix. */
    private final Matrix4f view = new Matrix4f();

    /** Where the camera is this frame. */
    private final Vector3d camera = new Vector3d();

    /** How far the camera moved since last frame. */
    private final Vector3d move = new Vector3d();

    /** The reprojection matrix, see {@link TaaMath#reprojection}. */
    private final Matrix4d reprojection = new Matrix4d();

    /** A matrix the reprojection is worked out in. */
    private final Matrix4d reprojectionTemp = new Matrix4d();

    /** The reprojection matrix in floats, for the push constants. */
    private final Matrix4f reprojectionFloat = new Matrix4f();

    /**
     * Start a frame.
     *
     * @param scene The scene, whose camera is drawn with.
     * @param width The width drawn, in pixels.
     * @param height The height drawn, in pixels.
     * @return Whether last frame's history can be read: there is one, for the same view and size,
     *     and the camera didn't jump.
     */
    public boolean begin(@NonNull Scene scene, int width, int height) {
        this.width = width;
        this.height = height;
        viewID = scene.getViewID();
        projection.set(scene.getProjection().getProjectionMatrix());
        view.set(scene.getCamera().getViewMatrix());
        camera.set(scene.getCamera().getPosition());
        move.set(camera).sub(previousCamera);
        return valid
                && width == previousWidth
                && height == previousHeight
                && viewID == previousViewID
                && move.length() <= MAX_CAMERA_MOVE;
    }

    /**
     * Write the matrix from this frame's screen to last frame's.
     *
     * @param constants The push constants.
     * @param offset Where the matrix goes in them, in bytes.
     */
    public void putReprojection(@NonNull ByteBuffer constants, int offset) {
        reprojectionFloat
                .set(
                        TaaMath.reprojection(
                                projection,
                                view,
                                previousProjection,
                                previousView,
                                move,
                                reprojection,
                                reprojectionTemp))
                .get(offset, constants);
    }

    /** Keep this frame's camera for the next one, whose history this frame wrote. */
    public void keep() {
        valid = true;
        previousWidth = width;
        previousHeight = height;
        previousViewID = viewID;
        previousProjection.set(projection);
        previousView.set(view);
        previousCamera.set(camera);
    }

    /** Forget the history, as when a frame didn't write one. */
    public void forget() {
        valid = false;
    }
}
