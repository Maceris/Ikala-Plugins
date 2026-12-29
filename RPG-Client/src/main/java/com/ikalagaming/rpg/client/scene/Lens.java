package com.ikalagaming.rpg.client.scene;

import lombok.Getter;
import lombok.NonNull;
import org.joml.Vector2f;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** Where on the screen something in the world is, and the other way around. For one thread. */
public final class Lens {

    /** The closest to the camera anything is drawn, in meters. */
    private static final double NEAR = 0.05;

    /**
     * Where it looks from.
     *
     * @return The place, which changes with the camera.
     */
    @Getter private final Vector3d eye = new Vector3d();

    private final Vector3d right = new Vector3d();
    private final Vector3d up = new Vector3d();
    private final Vector3d forward = new Vector3d();
    private final Vector3d scratch = new Vector3d();

    private double left;
    private double top;
    private double width = 1;
    private double height = 1;

    /** How much of a meter one meter away half the screen's height is. */
    private double spread = 1;

    /**
     * Look through a camera.
     *
     * @param camera The camera.
     * @param left Where the picture begins on the screen, in pixels.
     * @param top How far down.
     * @param width How wide it is.
     * @param height How high.
     */
    public void set(
            @NonNull MapCamera camera, double left, double top, double width, double height) {
        this.left = left;
        this.top = top;
        this.width = Math.max(1, width);
        this.height = Math.max(1, height);
        spread = Math.tan(Math.toRadians(MapCamera.FIELD_OF_VIEW) / 2);
        eye.set(camera.getEye());
        final double turn = Math.toRadians(camera.getYaw());
        final double tilt = Math.toRadians(camera.getPitch());
        right.set(Math.cos(turn), 0, Math.sin(turn));
        forward.set(
                Math.sin(turn) * Math.cos(tilt), -Math.sin(tilt), -Math.cos(turn) * Math.cos(tilt));
        up.set(Math.sin(turn) * Math.sin(tilt), Math.cos(tilt), -Math.cos(turn) * Math.sin(tilt));
    }

    /**
     * Which way a place on the screen is.
     *
     * @param x The place, in pixels.
     * @param y How far down.
     * @param out Where to put the way, which is one meter long.
     * @return The way.
     */
    public Vector3d way(double x, double y, @NonNull Vector3d out) {
        final double across = ((x - left) / width * 2 - 1) * spread * width / height;
        final double high = (1 - (y - top) / height * 2) * spread;
        return out.set(forward).fma(across, right).fma(high, up).normalize();
    }

    /**
     * Where on the screen something is.
     *
     * @param at Where it is.
     * @param out Where to put the place, in pixels. It isn't changed if there is none.
     * @return Whether it is in front of the camera.
     */
    public boolean project(@NonNull Vector3dc at, @NonNull Vector2f out) {
        scratch.set(at).sub(eye);
        final double deep = scratch.dot(forward);
        if (deep < NEAR) {
            return false;
        }
        out.set(
                left + (scratch.dot(right) / (deep * spread) * height / width + 1) / 2 * width,
                top + (1 - scratch.dot(up) / (deep * spread)) / 2 * height);
        return true;
    }
}
