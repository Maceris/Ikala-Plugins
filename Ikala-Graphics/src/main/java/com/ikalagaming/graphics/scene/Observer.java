package com.ikalagaming.graphics.scene;

import com.ikalagaming.graphics.scene.debug.DebugFrustum;

import lombok.Getter;
import lombok.NonNull;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import javax.annotation.Nullable;

/**
 * The point of view used to decide what is visible, which level of detail to draw, and what to
 * stream in. Usually it follows the camera, but it can be frozen with {@link
 * Scene#freezeObserver()} so those decisions stay put while the camera flies around to inspect
 * them.
 *
 * <p>Culling, level of detail selection and streaming must use {@link Scene#getObserver()}, never
 * the camera directly. Rendering itself always uses the camera.
 */
@Getter
public final class Observer {

    /**
     * The position in world space.
     *
     * @return The position.
     */
    private final Vector3dc position;

    /**
     * The view matrix, which only rotates, like {@link Camera#getViewMatrix()}.
     *
     * @return The view matrix.
     */
    private final Matrix4fc viewMatrix;

    /**
     * The projection matrix.
     *
     * @return The projection matrix.
     */
    private final Matrix4fc projectionMatrix;

    /**
     * Capture the current point of view of a camera.
     *
     * @param camera The camera.
     * @param projection The projection used with the camera.
     */
    public Observer(@NonNull Camera camera, @NonNull Projection projection) {
        this(camera, projection, null);
    }

    /**
     * Capture the current point of view of a camera, sharing what is the same as an earlier
     * observer's: with temporal anti-aliasing only the jitter changes each frame while the camera
     * stands still. The shared parts are never changed, so sharing is safe.
     *
     * @param camera The camera.
     * @param projection The projection used with the camera.
     * @param last An earlier observer, or null.
     */
    Observer(@NonNull Camera camera, @NonNull Projection projection, @Nullable Observer last) {
        position =
                last != null && last.position.equals(camera.getPosition())
                        ? last.position
                        : new Vector3d(camera.getPosition());
        viewMatrix =
                last != null && last.viewMatrix.equals(camera.getViewMatrix())
                        ? last.viewMatrix
                        : new Matrix4f(camera.getViewMatrix());
        // Jittered like the depth the occlusion tests read
        projectionMatrix = new Matrix4f(projection.getJitteredProjectionMatrix());
    }

    /**
     * Whether this is what a camera sees now, so it can be handed out again rather than made anew.
     *
     * @param camera The camera.
     * @param projection The projection used with the camera.
     * @return Whether the position, view and jittered projection all match.
     */
    boolean matches(@NonNull Camera camera, @NonNull Projection projection) {
        return position.equals(camera.getPosition())
                && viewMatrix.equals(camera.getViewMatrix())
                && projectionMatrix.equals(projection.getJitteredProjectionMatrix());
    }

    /**
     * The inverse of projection × view, mapping clip space to world space, in double precision so
     * it stays exact far from the origin.
     *
     * @return A new matrix.
     */
    public Matrix4d inverseProjectionView() {
        return new Matrix4d(projectionMatrix)
                .mul(new Matrix4d(viewMatrix))
                .invert()
                .translateLocal(position.x(), position.y(), position.z());
    }

    /**
     * Make a debug frustum showing what the observer sees.
     *
     * @param color The packed RGBA color.
     * @param onTop Whether to draw over everything instead of depth testing.
     * @return The frustum, in world space.
     */
    public DebugFrustum frustum(int color, boolean onTop) {
        return DebugFrustum.fromInverseProjectionView(inverseProjectionView(), color, onTop);
    }
}
