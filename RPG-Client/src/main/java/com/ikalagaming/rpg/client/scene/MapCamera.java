package com.ikalagaming.rpg.client.scene;

import lombok.Getter;
import lombok.NonNull;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Where the player looks from. It goes around a point near the floor, which follows a character
 * until the player moves it. Everything the player does moves where it should be, and it catches up
 * smoothly.
 */
@Getter
public final class MapCamera {

    /** What it sees from bottom to top, in degrees. */
    public static final double FIELD_OF_VIEW = 30;

    /** The lowest it tilts, in degrees. Any lower, things hide each other. */
    public static final double LEAST_PITCH = 20;

    /** The highest it tilts, in degrees. From any higher, flat characters can't be told apart. */
    public static final double MOST_PITCH = 50;

    /** How far down it looks when it looks straight down, short of losing which way is up. */
    private static final double DOWN_PITCH = 88;

    /** The closest it gets, in meters. */
    public static final double NEAREST = 4;

    /** The furthest it gets, in meters. */
    public static final double FURTHEST = 40;

    /** The height it looks at above the floor, about a person's chest, in meters. */
    private static final double FOCUS_HEIGHT = 0.9;

    /** How much closer each step of zooming brings it. */
    private static final double ZOOM = 1.15;

    /** How far it moves in a second, as a part of its distance. */
    private static final double SPEED = 0.7;

    /** How fast it catches up: it covers most of the way in one second divided by this. */
    private static final double EAGER = 12;

    /** Where it looks. */
    private final Vector3d focus = new Vector3d();

    /** Where it is. */
    private final Vector3d eye = new Vector3d();

    /** Whether it goes along with the character. */
    private boolean isFollowing = true;

    /** Which way it looks, in degrees clockwise from north. */
    private double yaw;

    /** How far down it looks, in degrees. */
    private double pitch = 40;

    /** How far it is from what it looks at, in meters. */
    private double distance = 14;

    private final Vector3d wantedFocus = new Vector3d();
    private double wantedYaw = yaw;
    private double wantedPitch = pitch;
    private double wantedDistance = distance;

    /** Whether it looks straight down, whatever {@link #wantedPitch} is for otherwise. */
    private boolean isDown;

    /**
     * Move over the map, which stops following.
     *
     * @param right How much to the right, as seen, from -1 to 1.
     * @param forward How much away from the player.
     * @param seconds For how long.
     */
    public void move(double right, double forward, double seconds) {
        final double much = Math.hypot(right, forward);
        if (much == 0) {
            return;
        }
        isFollowing = false;
        // Not faster when going two ways at once
        final double far = SPEED * wantedDistance * seconds / Math.max(1, much);
        final double angle = Math.toRadians(wantedYaw);
        wantedFocus.add(
                (Math.cos(angle) * right + Math.sin(angle) * forward) * far,
                0,
                (Math.sin(angle) * right - Math.cos(angle) * forward) * far);
    }

    /**
     * Turn around what it looks at.
     *
     * @param yaw How far, in degrees clockwise.
     * @param pitch How much further down to look, in degrees.
     */
    public void turn(double yaw, double pitch) {
        wantedYaw += yaw;
        if (isDown) {
            return;
        }
        wantedPitch = Math.clamp(wantedPitch + pitch, LEAST_PITCH, MOST_PITCH);
    }

    /** Look straight down on the map, or stop that. */
    public void toggleDown() {
        isDown = !isDown;
    }

    /**
     * Get closer.
     *
     * @param steps How many steps, less than 0 to get further away.
     */
    public void zoom(double steps) {
        wantedDistance = Math.clamp(wantedDistance * Math.pow(ZOOM, -steps), NEAREST, FURTHEST);
    }

    /**
     * Go to a place, which stops following. It is looked at from where the player likes to.
     *
     * @param place The place, on the floor.
     */
    public void lookAt(@NonNull Vector3dc place) {
        isFollowing = false;
        wantedFocus.set(place).add(0, FOCUS_HEIGHT, 0);
    }

    /** Go back to the character and follow them. */
    public void follow() {
        isFollowing = true;
    }

    /**
     * Look at a place from somewhere at once.
     *
     * @param place The place, on the floor.
     * @param yaw Which way to look.
     * @param pitch How far down.
     * @param distance From how far away.
     */
    public void set(@NonNull Vector3dc place, double yaw, double pitch, double distance) {
        isFollowing = false;
        isDown = false;
        wantedFocus.set(place).add(0, FOCUS_HEIGHT, 0);
        wantedYaw = yaw;
        wantedPitch = pitch;
        wantedDistance = distance;
        jump();
    }

    /** Be where it should be at once, as on another map. */
    public void jump() {
        focus.set(wantedFocus);
        yaw = wantedYaw;
        pitch = isDown ? DOWN_PITCH : wantedPitch;
        distance = wantedDistance;
        place();
    }

    /**
     * Go on.
     *
     * @param character Where the character it follows is, or null if there is none.
     * @param seconds How long it has been.
     */
    public void update(Vector3dc character, double seconds) {
        if (isFollowing && character != null) {
            wantedFocus.set(character).add(0, FOCUS_HEIGHT, 0);
        }
        // The same however many frames there are
        final double part = 1 - Math.exp(-seconds * EAGER);
        focus.lerp(wantedFocus, part);
        yaw += (wantedYaw - yaw) * part;
        pitch += ((isDown ? DOWN_PITCH : wantedPitch) - pitch) * part;
        distance += (wantedDistance - distance) * part;
        place();
    }

    private void place() {
        final double turn = Math.toRadians(yaw);
        final double tilt = Math.toRadians(pitch);
        final double out = distance * Math.cos(tilt);
        eye.set(
                focus.x - Math.sin(turn) * out,
                focus.y + distance * Math.sin(tilt),
                focus.z + Math.cos(turn) * out);
    }
}
