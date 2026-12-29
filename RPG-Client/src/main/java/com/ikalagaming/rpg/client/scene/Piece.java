package com.ikalagaming.rpg.client.scene;

import com.ikalagaming.rpg.map.WallLayout;

import lombok.NonNull;
import org.joml.Vector3dc;

import java.util.Collections;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Part of a building or the ground, which is there or out of the way as a whole.
 *
 * @param shapes What it is made of, by the ID of the paint.
 * @param wall The wall it is part of, or null.
 * @param ceiling How high up the ceiling it is part of is, in meters, or null.
 */
public record Piece(
        @NonNull SortedMap<String, Shapes> shapes, WallLayout.Wall wall, Double ceiling) {

    /**
     * How near the middle of a wall one stands in it, in meters. Next to it, one is further away.
     */
    private static final double INSIDE = 0.25;

    /** The least a wall's length squared counts as, so that nothing is divided by 0. */
    private static final double SHORTEST = 1e-6;

    /** Makes the map unchangeable. */
    public Piece {
        shapes = Collections.unmodifiableSortedMap(new TreeMap<>(shapes));
    }

    /**
     * Whether it hides what the camera looks at.
     *
     * @param eye Where the camera is.
     * @param focus What it looks at.
     * @return True for a ceiling under the camera, and for a wall on whose far side the camera is
     *     or in which what it looks at stands, as one does in a doorway.
     */
    public boolean isInTheWay(@NonNull Vector3dc eye, @NonNull Vector3dc focus) {
        if (ceiling != null) {
            return eye.y() > ceiling;
        }
        return wall != null && (isBetween(wall, eye, focus) || isIn(wall, focus));
    }

    /**
     * Whether the camera and what it looks at are on different sides of the line of a wall.
     *
     * @param wall The wall.
     * @param eye Where the camera is.
     * @param focus What it looks at.
     * @return True if so.
     */
    public static boolean isBetween(
            @NonNull WallLayout.Wall wall, @NonNull Vector3dc eye, @NonNull Vector3dc focus) {
        return side(wall, eye) * side(wall, focus) < 0;
    }

    /**
     * Whether something stands in a wall, as one does in a doorway.
     *
     * @param wall The wall.
     * @param at Where it is.
     * @return True if so, false if it only is next to the wall.
     */
    public static boolean isIn(@NonNull WallLayout.Wall wall, @NonNull Vector3dc at) {
        final double fromX = RoomShapes.meters(wall.from().x());
        final double fromZ = RoomShapes.meters(wall.from().y());
        final double toX = RoomShapes.meters(wall.to().x());
        final double toZ = RoomShapes.meters(wall.to().y());
        // The nearest point of the wall, as part of the way along it
        final double along =
                Math.clamp(
                        ((at.x() - fromX) * (toX - fromX) + (at.z() - fromZ) * (toZ - fromZ))
                                / Math.max(
                                        Math.pow(toX - fromX, 2) + Math.pow(toZ - fromZ, 2),
                                        SHORTEST),
                        0,
                        1);
        return Math.hypot(
                        fromX + along * (toX - fromX) - at.x(),
                        fromZ + along * (toZ - fromZ) - at.z())
                < INSIDE;
    }

    private static double side(@NonNull WallLayout.Wall wall, @NonNull Vector3dc at) {
        final double x = RoomShapes.meters(wall.from().x());
        final double z = RoomShapes.meters(wall.from().y());
        return Math.signum(
                (RoomShapes.meters(wall.to().x()) - x) * (at.z() - z)
                        - (RoomShapes.meters(wall.to().y()) - z) * (at.x() - x));
    }
}
