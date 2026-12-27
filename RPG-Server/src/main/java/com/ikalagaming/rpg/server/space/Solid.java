package com.ikalagaming.rpg.server.space;

import com.ikalagaming.rpg.content.Size;
import com.ikalagaming.rpg.content.Units;
import com.ikalagaming.rpg.map.Point;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * The part of the floor something takes up: a circle, or a box that may be turned.
 *
 * <p>It only uses arithmetic that gives the same result on every computer.
 */
public final class Solid {

    /** How many corners the way around a circle has. */
    private static final int CIRCLE_CORNERS = 16;

    /**
     * How many turns the way around a box's corner has. With more, creatures find narrower gaps
     * between corners: with this many, any that are 2% wider than they are.
     */
    private static final int CORNER_TURNS = 4;

    /** The middle, across. */
    private final double x;

    /** The middle, down. */
    private final double y;

    /** How far a circle goes from its middle. For a box, how far its corners are. */
    private final double reach;

    /** A box's corners in order, each an x and a y, or null for a circle. */
    private final double[][] corners;

    private Solid(double x, double y, double reach, double[][] corners) {
        this.x = x;
        this.y = y;
        this.reach = reach;
        this.corners = corners;
    }

    /**
     * What a thing takes up.
     *
     * @param size How big it is. Not an opening.
     * @param at Its middle.
     * @param turn How far it is turned, in thousandths of a degree.
     * @return What it takes up.
     */
    public static Solid of(@NonNull Size size, @NonNull Point at, int turn) {
        if (size.isRound()) {
            return new Solid(at.x(), at.y(), size.radius(), null);
        }
        final double angle = StrictMath.toRadians(turn / (double) Units.THOUSAND);
        return box(
                at.x(),
                at.y(),
                StrictMath.cos(angle) * size.width() / 2,
                StrictMath.sin(angle) * size.width() / 2,
                size.depth() / 2.0);
    }

    /**
     * A box.
     *
     * @param x Its middle, across.
     * @param y Its middle, down.
     * @param alongX From the middle to the end of its width, across.
     * @param alongY The same, down.
     * @param half Half its depth.
     * @return The box.
     */
    static Solid box(double x, double y, double alongX, double alongY, double half) {
        final double length = length(alongX, alongY);
        final double sideX = -alongY / length * half;
        final double sideY = alongX / length * half;
        return new Solid(
                x,
                y,
                length(length, half),
                new double[][] {
                    {x - alongX - sideX, y - alongY - sideY},
                    {x + alongX - sideX, y + alongY - sideY},
                    {x + alongX + sideX, y + alongY + sideY},
                    {x - alongX + sideX, y - alongY + sideY}
                });
    }

    /**
     * How long a step is.
     *
     * @param x How far across.
     * @param y How far down.
     * @return The length. Square roots are exact everywhere, unlike Math.hypot.
     */
    static double length(double x, double y) {
        return Math.sqrt(x * x + y * y);
    }

    /**
     * How far this is from a point.
     *
     * @param point The point.
     * @return The distance, 0 if the point is on this.
     */
    public double distance(@NonNull Point point) {
        return distance(point, point);
    }

    /**
     * How close a straight line comes to this.
     *
     * @param from Where the line starts.
     * @param to Where it ends.
     * @return The distance, 0 if the line touches this.
     */
    public double distance(@NonNull Point from, @NonNull Point to) {
        if (corners == null) {
            return Math.max(0, toPoint(from.x(), from.y(), to.x(), to.y(), x, y) - reach);
        }
        if (contains(from) || contains(to)) {
            return 0;
        }
        double least = Double.MAX_VALUE;
        for (int i = 0; i < corners.length; ++i) {
            final double[] a = corners[i];
            final double[] b = corners[(i + 1) % corners.length];
            least = Math.min(least, between(from, to, a, b));
        }
        return least;
    }

    /**
     * At least how far a line is from this, worked out quickly.
     *
     * @param from Where the line starts.
     * @param to Where it ends.
     * @return A distance that {@link #distance(Point, Point)} is never less than.
     */
    double roughDistance(@NonNull Point from, @NonNull Point to) {
        return toPoint(from.x(), from.y(), to.x(), to.y(), x, y) - reach;
    }

    /**
     * Whether a point is on this box.
     *
     * @param point The point.
     * @return True if it is.
     */
    private boolean contains(@NonNull Point point) {
        for (int i = 0; i < corners.length; ++i) {
            final double[] a = corners[i];
            final double[] b = corners[(i + 1) % corners.length];
            if ((b[0] - a[0]) * (point.y() - a[1]) - (b[1] - a[1]) * (point.x() - a[0]) < 0) {
                return false;
            }
        }
        return true;
    }

    /**
     * How far apart two straight lines are.
     *
     * @param from Where the first starts.
     * @param to Where it ends.
     * @param a Where the second starts.
     * @param b Where it ends.
     * @return The distance, 0 if they cross.
     */
    private static double between(
            @NonNull Point from, @NonNull Point to, double @NonNull [] a, double @NonNull [] b) {
        final double one = side(from.x(), from.y(), to.x(), to.y(), a[0], a[1]);
        final double other = side(from.x(), from.y(), to.x(), to.y(), b[0], b[1]);
        final double start = side(a[0], a[1], b[0], b[1], from.x(), from.y());
        final double end = side(a[0], a[1], b[0], b[1], to.x(), to.y());
        if (one * other < 0 && start * end < 0) {
            return 0;
        }
        return Math.min(
                Math.min(
                        toPoint(from.x(), from.y(), to.x(), to.y(), a[0], a[1]),
                        toPoint(from.x(), from.y(), to.x(), to.y(), b[0], b[1])),
                Math.min(
                        toPoint(a[0], a[1], b[0], b[1], from.x(), from.y()),
                        toPoint(a[0], a[1], b[0], b[1], to.x(), to.y())));
    }

    /**
     * Which side of a line a point is on.
     *
     * @return More than 0 for one side, less for the other, 0 on it.
     */
    private static double side(double ax, double ay, double bx, double by, double x, double y) {
        return (bx - ax) * (y - ay) - (by - ay) * (x - ax);
    }

    /**
     * How far a straight line is from a point.
     *
     * @return The distance.
     */
    private static double toPoint(double ax, double ay, double bx, double by, double x, double y) {
        final double alongX = bx - ax;
        final double alongY = by - ay;
        final double squared = alongX * alongX + alongY * alongY;
        final double part =
                squared == 0
                        ? 0
                        : Math.clamp(((x - ax) * alongX + (y - ay) * alongY) / squared, 0.0, 1.0);
        return length(ax + part * alongX - x, ay + part * alongY - y);
    }

    /**
     * Places to turn at when walking around this. Walking from each to the next, and straight along
     * a box's sides, never comes closer than the distance.
     *
     * @param distance How far to stay away.
     * @return The places, going around.
     */
    public List<Point> around(double distance) {
        final List<Point> out = new ArrayList<>();
        if (corners == null) {
            final double out2 = (reach + distance) / StrictMath.cos(Math.PI / CIRCLE_CORNERS);
            for (int i = 0; i < CIRCLE_CORNERS; ++i) {
                final double angle = 2 * Math.PI * i / CIRCLE_CORNERS;
                out.add(
                        rounded(
                                x + StrictMath.cos(angle) * out2,
                                y + StrictMath.sin(angle) * out2));
            }
            return out;
        }
        // Each corner is a quarter circle
        final double half = Math.PI / 4 / CORNER_TURNS;
        final double away = distance / StrictMath.cos(half);
        for (int i = 0; i < corners.length; ++i) {
            final double[] before = corners[(i + corners.length - 1) % corners.length];
            final double[] corner = corners[i];
            final double length = length(corner[0] - before[0], corner[1] - before[1]);
            // The way out of the side that ends here
            final double outX = (corner[1] - before[1]) / length;
            final double outY = -(corner[0] - before[0]) / length;
            for (int turn = 0; turn < CORNER_TURNS; ++turn) {
                final double angle = half * (2 * turn + 1);
                final double cos = StrictMath.cos(angle);
                final double sin = StrictMath.sin(angle);
                out.add(
                        rounded(
                                corner[0] + (outX * cos - outY * sin) * away,
                                corner[1] + (outX * sin + outY * cos) * away));
            }
        }
        return out;
    }

    /**
     * Places next to the middles of a box's sides, or around a circle, for standing next to it.
     *
     * @param distance How far from it.
     * @return The places.
     */
    public List<Point> beside(double distance) {
        if (corners == null) {
            return around(distance);
        }
        final List<Point> out = new ArrayList<>(around(distance));
        for (int i = 0; i < corners.length; ++i) {
            final double[] a = corners[i];
            final double[] b = corners[(i + 1) % corners.length];
            final double length = length(b[0] - a[0], b[1] - a[1]);
            out.add(
                    rounded(
                            (a[0] + b[0]) / 2 + (b[1] - a[1]) / length * distance,
                            (a[1] + b[1]) / 2 - (b[0] - a[0]) / length * distance));
        }
        return out;
    }

    /**
     * The nearest whole place.
     *
     * @param x How far across.
     * @param y How far down.
     * @return The place.
     */
    static Point rounded(double x, double y) {
        return new Point((int) Math.rint(x), (int) Math.rint(y));
    }
}
