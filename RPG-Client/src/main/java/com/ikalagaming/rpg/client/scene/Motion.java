package com.ikalagaming.rpg.client.scene;

import lombok.Getter;
import lombok.NonNull;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * How a thing gets from one place the server says to the next. Flat characters hop while they walk,
 * and turn over when they go the other way.
 */
public final class Motion {

    /**
     * How long it takes to get to the next place, in seconds. The server says a new one 20 times a
     * second, so this is a little longer, to not stand still when one comes late.
     */
    private static final double STEP = 0.07;

    /** Whatever gets further than this at once doesn't walk there, in meters. */
    private static final double LEAP = 2;

    /** How far someone gets with each hop, in meters. */
    private static final double STRIDE = 0.7;

    /** How high they hop while walking, in meters. */
    private static final double HOP = 0.05;

    /** How high they hop to turn over, in meters. */
    private static final double TURN_HOP = 0.12;

    /** How long turning over takes, in seconds. */
    private static final double TURN_SECONDS = 0.35;

    /** Going sideways less than this at once doesn't turn anyone, in meters. */
    private static final double SIDEWAYS = 0.005;

    /** Where it is now, without hops. */
    @Getter private final Vector3d at = new Vector3d();

    private final Vector3d from = new Vector3d();
    private final Vector3d to = new Vector3d();
    private double part = 1;
    private boolean isPlaced;
    private double walked;

    /** Whether it shows its back, the mirrored drawing, or is about to. */
    private boolean isTurned;

    /** How far through turning over it is, from 0 to 1. */
    private double turned = 1;

    /**
     * Go to a place.
     *
     * @param place The place.
     */
    public void goTo(@NonNull Vector3dc place) {
        if (!isPlaced || at.distance(place) > LEAP) {
            isPlaced = true;
            at.set(place);
            from.set(place);
            to.set(place);
            part = 1;
        } else if (!to.equals(place)) {
            from.set(at);
            to.set(place);
            part = 0;
        }
    }

    /**
     * Be at a place without going there.
     *
     * @param place The place.
     */
    public void put(@NonNull Vector3dc place) {
        isPlaced = false;
        goTo(place);
    }

    /**
     * Go on.
     *
     * @param seconds How long it has been.
     * @param yaw Which way the camera looks, in degrees, which decides what is left and right.
     */
    public void update(double seconds, double yaw) {
        turned = Math.min(1, turned + seconds / TURN_SECONDS);
        if (part >= 1) {
            // Come down, however far through a hop
            final double left = walked % STRIDE;
            walked = left == 0 ? 0 : Math.min(STRIDE, left + STRIDE * seconds / TURN_SECONDS);
            return;
        }
        part = Math.min(1, part + seconds / STEP);
        final double x = at.x;
        final double z = at.z;
        from.lerp(to, part, at);
        walked += Math.hypot(at.x - x, at.z - z);
        final double angle = Math.toRadians(yaw);
        final double right = Math.cos(angle) * (to.x - from.x) + Math.sin(angle) * (to.z - from.z);
        if (Math.abs(right) > SIDEWAYS && right < 0 != isTurned) {
            isTurned = !isTurned;
            turned = 1 - turned;
        }
    }

    /**
     * How far off the floor it is.
     *
     * @return The height, in meters.
     */
    public double hop() {
        return HOP * Math.abs(Math.sin(Math.PI * walked / STRIDE))
                + TURN_HOP * Math.sin(Math.PI * turned);
    }

    /**
     * How far it is turned away from the camera.
     *
     * @return The angle in radians, 0 to show the front and pi to show the back.
     */
    public double side() {
        return Math.PI * (isTurned ? turned : 1 - turned);
    }
}
