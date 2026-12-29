package com.ikalagaming.rpg.client.scene;

import lombok.NonNull;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** The upright box around something that is drawn. */
public final class Bounds {

    /** How many corners there are. */
    public static final int CORNERS = 8;

    /** The least it is to each side, in meters, so that small things can be hit. */
    private static final double LEAST = 0.07;

    /** The least it is high, in meters. */
    private static final double LEAST_HEIGHT = 0.02;

    /** Going less than this in a direction can't be told from not going there at all. */
    private static final double TINY = 1e-9;

    /** The middle of its underside. */
    private final Vector3d at = new Vector3d();

    private final double across;
    private final double deep;
    private final double height;
    private double cos = 1;
    private double sin;

    /**
     * Make one at the origin.
     *
     * @param width How wide it is, in meters.
     * @param depth How deep.
     * @param height How high.
     */
    public Bounds(double width, double depth, double height) {
        across = Math.max(width / 2, LEAST);
        deep = Math.max(depth / 2, LEAST);
        this.height = Math.max(height, LEAST_HEIGHT);
    }

    /**
     * Move it.
     *
     * @param place The middle of its underside.
     * @param turn How far it is turned, in radians counterclockwise from above.
     */
    public void move(@NonNull Vector3dc place, double turn) {
        at.set(place);
        cos = Math.cos(turn);
        sin = Math.sin(turn);
    }

    /**
     * How far something can be seen before it is in the way.
     *
     * @param eye Where from.
     * @param way Which way, one meter long.
     * @return How far away it is, in meters, or {@link Double#POSITIVE_INFINITY} if it isn't there.
     */
    public double hit(@NonNull Vector3dc eye, @NonNull Vector3dc way) {
        final double x = eye.x() - at.x;
        final double z = eye.z() - at.z;
        double first = 0;
        double last = Double.POSITIVE_INFINITY;
        for (int side = 0; side < 3; ++side) {
            final double from;
            final double go;
            final double least;
            final double most;
            switch (side) {
                case 0 -> {
                    from = cos * x - sin * z;
                    go = cos * way.x() - sin * way.z();
                    least = -across;
                    most = across;
                }
                case 1 -> {
                    from = sin * x + cos * z;
                    go = sin * way.x() + cos * way.z();
                    least = -deep;
                    most = deep;
                }
                default -> {
                    from = eye.y() - at.y;
                    go = way.y();
                    least = 0;
                    most = height;
                }
            }
            if (Math.abs(go) < TINY) {
                if (from < least || from > most) {
                    return Double.POSITIVE_INFINITY;
                }
                continue;
            }
            final double one = (least - from) / go;
            final double other = (most - from) / go;
            first = Math.max(first, Math.min(one, other));
            last = Math.min(last, Math.max(one, other));
        }
        return first <= last ? first : Double.POSITIVE_INFINITY;
    }

    /**
     * Where a corner is.
     *
     * @param which Which, from 0 to 7.
     * @param out Where to put it.
     * @return The place.
     */
    public Vector3d corner(int which, @NonNull Vector3d out) {
        final double x = (which & 1) == 0 ? -across : across;
        final double z = (which & 2) == 0 ? -deep : deep;
        return out.set(
                at.x + cos * x + sin * z,
                at.y + ((which & 4) == 0 ? 0 : height),
                at.z - sin * x + cos * z);
    }

    /**
     * The middle of its upper side.
     *
     * @param out Where to put it.
     * @return The place.
     */
    public Vector3d top(@NonNull Vector3d out) {
        return out.set(at).add(0, height, 0);
    }
}
