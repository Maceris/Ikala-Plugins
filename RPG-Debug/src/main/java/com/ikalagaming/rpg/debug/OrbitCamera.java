package com.ikalagaming.rpg.debug;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.IkIO;
import com.ikalagaming.graphics.gui.enums.MouseButton;
import com.ikalagaming.graphics.scene.Scene;

import lombok.NonNull;
import org.joml.Vector3d;

/**
 * A camera that goes round a place. Dragging with the right mouse button turns it, dragging with
 * the middle one moves it, and the wheel zooms, unless the mouse is over a window.
 */
final class OrbitCamera {

    /** How far it turns for each pixel, in degrees. */
    private static final double TURN = 0.3;

    /** How far it moves for each pixel, as a part of its distance. */
    private static final double MOVE = 0.0012;

    /** How much closer each step of the wheel brings it. */
    private static final double ZOOM = 1.15;

    /** How many times faster than real time it catches up with where it should be. */
    private static final double SPEED = 14;

    /** What it sees from bottom to top, in degrees. */
    private static final double FIELD_OF_VIEW = 40;

    /** How far to the side the place is, as a part of the distance, since a window is there. */
    private static final double ASIDE = 0.17;

    private final Vector3d target = new Vector3d();
    private final Vector3d shown = new Vector3d();
    private double yaw = 25;
    private double pitch = 52;
    private double distance = 15;
    private double shownDistance = 15;

    /**
     * Go to a place at once.
     *
     * @param place The place.
     * @param across How much around it should be seen, in meters.
     */
    void lookAt(@NonNull Vector3d place, double across) {
        distance = Math.clamp(across * 1.1, 4, 120);
        final double angle = Math.toRadians(yaw);
        target.set(place)
                .sub(Math.cos(angle) * distance * ASIDE, 0, Math.sin(angle) * distance * ASIDE);
        shown.set(target);
        shownDistance = distance;
    }

    /**
     * Follow the mouse, and show the scene from there.
     *
     * @param scene The scene.
     * @param seconds How long it has been.
     */
    void update(@NonNull Scene scene, float seconds) {
        final IkIO io = IkGui.getIO();
        if (!io.wantCaptureMouse) {
            if (IkGui.isMouseDown(MouseButton.RIGHT)) {
                yaw += io.mouseDelta.x * TURN;
                pitch = Math.clamp(pitch + io.mouseDelta.y * TURN, 10, 89);
            }
            if (IkGui.isMouseDown(MouseButton.MIDDLE)) {
                final double angle = Math.toRadians(yaw);
                final double right = -io.mouseDelta.x * MOVE * distance;
                final double near = -io.mouseDelta.y * MOVE * distance;
                target.add(
                        Math.cos(angle) * right - Math.sin(angle) * near,
                        0,
                        Math.sin(angle) * right + Math.cos(angle) * near);
            }
            distance = Math.clamp(distance * Math.pow(ZOOM, -io.mouseWheel), 2, 150);
        }
        final double part = Math.min(1, seconds * SPEED);
        shown.lerp(target, part);
        shownDistance += (distance - shownDistance) * part;

        final double turn = Math.toRadians(yaw);
        final double tilt = Math.toRadians(pitch);
        final double out = shownDistance * Math.cos(tilt);
        scene.getProjection().setFieldOfView((float) Math.toRadians(FIELD_OF_VIEW));
        scene.getCamera().setRotation((float) tilt, (float) turn);
        scene.getCamera()
                .setPosition(
                        shown.x - Math.sin(turn) * out,
                        shown.y + shownDistance * Math.sin(tilt),
                        shown.z + Math.cos(turn) * out);
    }
}
