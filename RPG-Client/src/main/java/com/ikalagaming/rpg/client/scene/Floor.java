package com.ikalagaming.rpg.client.scene;

import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.Ground;
import com.ikalagaming.rpg.map.Point;

import lombok.NonNull;
import org.joml.Vector3dc;

/** Finds the place on the floor that is under the mouse. */
public final class Floor {

    /** How far apart the places are that are tried, in meters. */
    private static final double STEP = 0.05;

    /** How far away a floor can be, in meters. */
    private static final double FURTHEST = 120;

    private final GameMap map;
    private final double lowest;
    private final double highest;

    /**
     * Look for the floor of a map.
     *
     * @param map The map.
     */
    public Floor(@NonNull GameMap map) {
        this.map = map;
        lowest =
                Math.min(
                        0,
                        RoomShapes.meters(
                                map.ground().values().stream()
                                        .mapToInt(Ground::height)
                                        .min()
                                        .orElse(0)));
        highest =
                Math.max(
                        0,
                        RoomShapes.meters(
                                map.ground().values().stream()
                                        .mapToInt(Ground::height)
                                        .max()
                                        .orElse(0)));
    }

    /**
     * Where the floor is in the way.
     *
     * @param eye Where someone looks from, above it.
     * @param way Which way, one meter long.
     * @return The place, or null if there is no floor there.
     */
    public Point under(@NonNull Vector3dc eye, @NonNull Vector3dc way) {
        if (way.y() >= 0) {
            return null;
        }
        final double end = Math.min(FURTHEST, (lowest - eye.y()) / way.y());
        double far = Math.max(0, (highest - eye.y()) / way.y());
        while (far < end) {
            final Point at = at(eye, way, far);
            if (eye.y() + way.y() * far <= RoomShapes.meters(map.floorHeight(at))) {
                return map.hasFloor(at) ? at : null;
            }
            far += STEP;
        }
        final Point at = at(eye, way, end);
        return map.hasFloor(at) ? at : null;
    }

    private static Point at(@NonNull Vector3dc eye, @NonNull Vector3dc way, double far) {
        return new Point(
                (int) Math.rint((eye.x() + way.x() * far) * 1000),
                (int) Math.rint((eye.z() + way.z() * far) * 1000));
    }
}
