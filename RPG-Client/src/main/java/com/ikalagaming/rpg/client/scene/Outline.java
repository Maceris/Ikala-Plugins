package com.ikalagaming.rpg.client.scene;

import lombok.Getter;
import lombok.NonNull;
import org.joml.Vector2f;
import org.joml.Vector3d;

import java.util.Arrays;
import java.util.Comparator;

/** What goes around a thing on the screen. It is reused for one thing after another. */
public final class Outline {

    private final Vector2f[] corners = new Vector2f[Bounds.CORNERS];

    /** The places around it, one after the other, of which only the first {@link #size} count. */
    @Getter private final Vector2f[] points = new Vector2f[2 * Bounds.CORNERS];

    /**
     * How many places there are.
     *
     * @return The number, or 0 if it can't be seen.
     */
    @Getter private int size;

    private final Vector3d scratch = new Vector3d();

    /** Start with nothing. */
    public Outline() {
        Arrays.setAll(corners, i -> new Vector2f());
        Arrays.setAll(points, i -> new Vector2f());
    }

    /**
     * Go around something.
     *
     * @param bounds The thing.
     * @param lens What it is seen through.
     * @return Whether all of it is in front of the camera.
     */
    public boolean around(@NonNull Bounds bounds, @NonNull Lens lens) {
        size = 0;
        for (int i = 0; i < Bounds.CORNERS; ++i) {
            if (!lens.project(bounds.corner(i, scratch), corners[i])) {
                return false;
            }
        }
        Arrays.sort(corners, ACROSS);
        // Once along the bottom and once back along the top, leaving out whatever is further in
        for (Vector2f corner : corners) {
            add(corner, 2);
        }
        final int turn = size + 1;
        for (int i = corners.length - 2; i >= 0; --i) {
            add(corners[i], turn);
        }
        // It ends where it began
        --size;
        return true;
    }

    private static final Comparator<Vector2f> ACROSS =
            (one, other) ->
                    one.x == other.x
                            ? Float.compare(one.y, other.y)
                            : Float.compare(one.x, other.x);

    private void add(@NonNull Vector2f corner, int least) {
        while (size >= least && turn(points[size - 2], points[size - 1], corner) <= 0) {
            --size;
        }
        points[size].set(corner);
        ++size;
    }

    private static float turn(
            @NonNull Vector2f from, @NonNull Vector2f over, @NonNull Vector2f to) {
        return (over.x - from.x) * (to.y - from.y) - (over.y - from.y) * (to.x - from.x);
    }
}
