package com.ikalagaming.graphics.scene;

import lombok.Getter;
import lombok.NonNull;
import lombok.Setter;
import org.joml.Matrix3d;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Turns a camera around a point, the way model viewers do, alongside the free flying camera.
 * Turning, panning and zooming move the camera around the point; if the camera was flown somewhere
 * since, {@link #follow} moves the point with it, staying the same distance in front. Plain math on
 * the camera, which whoever owns this drives from the mouse.
 */
public class OrbitCamera {
    /** Radians turned per pixel dragged. */
    public static final double TURN_PER_PIXEL = 0.005;

    /** How much one notch of the mouse wheel moves the camera closer. */
    public static final double ZOOM_STEP = 0.85;

    /** How far the camera can look up or down, short of straight, which the camera clamps. */
    public static final double MAX_PITCH = Math.PI / 2 - 0.01;

    /** The camera's field of view, vertically, for framing and panning. */
    public static final double FIELD_OF_VIEW = Math.toRadians(60);

    /** How close a glide must get to stop, in meters. */
    private static final double GLIDE_DONE = 1e-3;

    /** The closest the camera gets to the point. */
    private final double minDistance;

    /** The farthest the camera gets from the point. */
    private final double maxDistance;

    /**
     * How much room to leave around what is framed, as a multiple of its size.
     *
     * @param frameMargin The new multiple, 1 to just fit it.
     */
    @Setter private double frameMargin = 1.1;

    /**
     * How quickly a glide closes in, per second: the gap shrinks by e each 1 / this seconds.
     *
     * @param glideRate The new rate.
     */
    @Setter private double glideRate = 8;

    /**
     * The point turned around.
     *
     * @return The point. Don't change it.
     */
    @Getter private final Vector3d target = new Vector3d();

    /**
     * How far the camera is from the point.
     *
     * @return The distance.
     */
    @Getter private double distance;

    /** Where this put the camera last, to notice it being flown elsewhere. */
    private final Vector3d placed = new Vector3d(Double.NaN, 0, 0);

    /** Where a glide is taking the point. */
    private final Vector3d goal = new Vector3d();

    /** How far from the point a glide is taking the camera. */
    private double goalDistance;

    /** Whether a glide is under way. */
    private boolean gliding;

    /**
     * Set up around the origin.
     *
     * @param minDistance The closest the camera gets to the point.
     * @param maxDistance The farthest it gets, perhaps infinity.
     * @param distance How far it is at first.
     */
    public OrbitCamera(double minDistance, double maxDistance, double distance) {
        this.minDistance = minDistance;
        this.maxDistance = maxDistance;
        this.distance = clampDistance(distance);
    }

    /**
     * Keep a distance within the limits.
     *
     * @param wanted The distance.
     * @return The nearest one allowed.
     */
    private double clampDistance(double wanted) {
        return Math.clamp(wanted, minDistance, maxDistance);
    }

    /**
     * The direction a camera with this rotation looks.
     *
     * @param pitch The pitch, positive looking down.
     * @param yaw The yaw, 0 looking along -z.
     * @param out Where to put the direction.
     * @return The output.
     */
    public static Vector3d forward(double pitch, double yaw, @NonNull Vector3d out) {
        return out.set(
                Math.cos(pitch) * Math.sin(yaw),
                -Math.sin(pitch),
                -Math.cos(pitch) * Math.cos(yaw));
    }

    /**
     * The rotation that turns -z, which an unturned camera looks along, to where a camera with this
     * pitch and yaw looks, as {@link #forward} gives it.
     *
     * @param pitch The pitch.
     * @param yaw The yaw.
     * @return The rotation.
     */
    public static Matrix3d orientation(double pitch, double yaw) {
        return new Matrix3d().rotateY(-yaw).rotateX(-pitch);
    }

    /**
     * Follow a camera flown since this last placed it, keeping the point the same distance in front
     * of it. That stops a glide.
     *
     * @param camera The camera.
     */
    public void follow(@NonNull Camera camera) {
        if (camera.getPosition().equals(placed, 1e-9)) {
            return;
        }
        gliding = false;
        aimFrom(camera, camera.getRotation().x, camera.getRotation().y);
    }

    /**
     * Look at a point from a direction and distance at once, stopping any glide.
     *
     * @param camera The camera.
     * @param point What to look at.
     * @param pitch The pitch, positive looking down.
     * @param yaw The yaw, 0 looking along -z.
     * @param newDistance How far away to be, kept within the limits.
     */
    public void look(
            @NonNull Camera camera,
            @NonNull Vector3dc point,
            double pitch,
            double yaw,
            double newDistance) {
        target.set(point);
        distance = clampDistance(newDistance);
        gliding = false;
        place(camera, pitch, yaw);
    }

    /**
     * Turn the camera around the point. A glide goes on.
     *
     * @param camera The camera.
     * @param dx Pixels dragged right.
     * @param dy Pixels dragged down.
     */
    public void turn(@NonNull Camera camera, double dx, double dy) {
        place(
                camera,
                turnedPitch(camera.getRotation().x, dy),
                camera.getRotation().y + dx * TURN_PER_PIXEL);
    }

    /**
     * Turn the camera around a pivot, which it needn't be looking at: it swings around the pivot as
     * it turns, so whatever was where on screen stays there relative to the pivot, with nothing
     * jumping to the middle. Afterward, panning and zooming work on a point as far in front of the
     * camera as the pivot is from it. That stops a glide.
     *
     * @param camera The camera.
     * @param pivot What to turn around.
     * @param dx Pixels dragged right.
     * @param dy Pixels dragged down.
     */
    public void turn(@NonNull Camera camera, @NonNull Vector3dc pivot, double dx, double dy) {
        final double fromPitch = camera.getRotation().x;
        final double fromYaw = camera.getRotation().y;
        final double pitch = turnedPitch(fromPitch, dy);
        final double yaw = fromYaw + dx * TURN_PER_PIXEL;
        // Undo the old rotation and apply the new one to where the camera is from the pivot
        final Vector3d offset = new Vector3d(camera.getPosition()).sub(pivot);
        orientation(fromPitch, fromYaw).transpose().transform(offset);
        orientation(pitch, yaw).transform(offset);
        final Vector3d position = offset.add(pivot);
        camera.setRotation((float) pitch, (float) yaw);
        camera.setPosition(position.x, position.y, position.z);
        distance = clampDistance(position.distance(pivot));
        gliding = false;
        aimFrom(camera, pitch, yaw);
    }

    /**
     * The pitch after dragging.
     *
     * @param pitch The pitch before.
     * @param dy Pixels dragged down.
     * @return The pitch, short of straight up or down.
     */
    private static double turnedPitch(double pitch, double dy) {
        return Math.clamp(pitch + dy * TURN_PER_PIXEL, -MAX_PITCH, MAX_PITCH);
    }

    /**
     * Slide the point and the camera across the view, stopping any glide.
     *
     * @param camera The camera.
     * @param dx Pixels dragged right.
     * @param dy Pixels dragged down.
     * @param viewHeight The view's height in pixels, so the point keeps up with the mouse.
     */
    public void pan(@NonNull Camera camera, double dx, double dy, double viewHeight) {
        final double pitch = camera.getRotation().x;
        final double yaw = camera.getRotation().y;
        final double perPixel = 2 * distance * Math.tan(FIELD_OF_VIEW / 2) / viewHeight;
        final Vector3d forward = forward(pitch, yaw, new Vector3d());
        final Vector3d right = new Vector3d(Math.cos(yaw), 0, Math.sin(yaw));
        final Vector3d up = right.cross(forward, new Vector3d()).normalize();
        target.fma(-dx * perPixel, right).fma(dy * perPixel, up);
        gliding = false;
        place(camera, pitch, yaw);
    }

    /**
     * Move the camera toward or away from the point, stopping any glide.
     *
     * @param camera The camera.
     * @param notches How far the wheel turned, positive to come closer.
     */
    public void zoom(@NonNull Camera camera, double notches) {
        distance = clampDistance(distance * Math.pow(ZOOM_STEP, notches));
        gliding = false;
        place(camera, camera.getRotation().x, camera.getRotation().y);
    }

    /**
     * How far away to be to see a sphere whole, with the margin of {@link #setFrameMargin}.
     *
     * @param radius The sphere's radius.
     * @return The distance, within the limits.
     */
    public double frameDistance(double radius) {
        return clampDistance(radius / Math.sin(FIELD_OF_VIEW / 2) * frameMargin);
    }

    /**
     * Look at a sphere from the camera's current direction, from far enough away to see it whole.
     *
     * @param camera The camera.
     * @param center The sphere's center.
     * @param radius Its radius.
     */
    public void frame(@NonNull Camera camera, @NonNull Vector3dc center, double radius) {
        look(camera, center, camera.getRotation().x, camera.getRotation().y, frameDistance(radius));
    }

    /**
     * Start gliding to look at a point from the camera's current direction. {@link #glide} moves
     * the camera there over the next frames; panning, zooming or flying stops it.
     *
     * @param point What to look at.
     * @param newDistance How far away to be, kept within the limits.
     */
    public void glideTo(@NonNull Vector3dc point, double newDistance) {
        goal.set(point);
        goalDistance = clampDistance(newDistance);
        gliding = true;
    }

    /**
     * Move the camera on toward where a glide is taking it, if one is under way.
     *
     * @param camera The camera.
     * @param seconds How long since the last frame.
     */
    public void glide(@NonNull Camera camera, double seconds) {
        if (!gliding) {
            return;
        }
        final double step = 1 - Math.exp(-seconds * glideRate);
        target.lerp(goal, step);
        distance += (goalDistance - distance) * step;
        if (target.distance(goal) < GLIDE_DONE && Math.abs(goalDistance - distance) < GLIDE_DONE) {
            target.set(goal);
            distance = goalDistance;
            gliding = false;
        }
        place(camera, camera.getRotation().x, camera.getRotation().y);
    }

    /**
     * Put the point in front of the camera, at the distance.
     *
     * @param camera The camera, where it should be.
     * @param pitch Its pitch.
     * @param yaw Its yaw.
     */
    private void aimFrom(Camera camera, double pitch, double yaw) {
        forward(pitch, yaw, target).mul(distance).add(camera.getPosition());
        placed.set(camera.getPosition());
    }

    /**
     * Put the camera at the distance from the point, looking at it.
     *
     * @param camera The camera.
     * @param pitch The pitch.
     * @param yaw The yaw.
     */
    private void place(Camera camera, double pitch, double yaw) {
        final Vector3d position = forward(pitch, yaw, new Vector3d()).mul(-distance).add(target);
        camera.setRotation((float) pitch, (float) yaw);
        camera.setPosition(position.x, position.y, position.z);
        placed.set(camera.getPosition());
    }
}
