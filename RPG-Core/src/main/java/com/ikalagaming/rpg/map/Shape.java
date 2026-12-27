package com.ikalagaming.rpg.map;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * An outline on a map. All of its questions are answered with whole numbers, so exactly.
 *
 * @param corners The corners in order, without ones in the middle of a straight edge. The last
 *     joins the first.
 */
public record Shape(@NonNull List<Point> corners) {

    /** Drops corners that don't turn, and makes the list unchangeable. */
    public Shape {
        corners = List.copyOf(withoutStraight(corners));
    }

    /**
     * A box.
     *
     * @param one A corner.
     * @param other The opposite corner.
     * @return The box, starting from its top left corner.
     */
    public static Shape box(@NonNull Point one, @NonNull Point other) {
        final int left = Math.min(one.x(), other.x());
        final int right = Math.max(one.x(), other.x());
        final int top = Math.min(one.y(), other.y());
        final int bottom = Math.max(one.y(), other.y());
        return new Shape(
                List.of(
                        new Point(left, top),
                        new Point(right, top),
                        new Point(right, bottom),
                        new Point(left, bottom)));
    }

    /**
     * Corners without those that lie on the line between their neighbors.
     *
     * @param corners The corners.
     * @return The ones that matter.
     */
    private static List<Point> withoutStraight(@NonNull List<Point> corners) {
        final List<Point> out = new ArrayList<>(corners);
        int i = 0;
        while (i < out.size() && out.size() > 2) {
            final Point before = out.get((i + out.size() - 1) % out.size());
            final Point after = out.get((i + 1) % out.size());
            if (cross(before, out.get(i), after) == 0) {
                out.remove(i);
                i = Math.max(0, i - 1);
            } else {
                ++i;
            }
        }
        return out;
    }

    /**
     * Which side of a line a point is on.
     *
     * @param from Where the line starts.
     * @param to Where it goes.
     * @param point The point.
     * @return More than 0 for its right side as seen from above, less for its left, 0 on it.
     */
    static long cross(@NonNull Point from, @NonNull Point to, @NonNull Point point) {
        return ((long) to.x() - from.x()) * ((long) point.y() - from.y())
                - ((long) to.y() - from.y()) * ((long) point.x() - from.x());
    }

    /**
     * Whether a point is on the straight line between two others.
     *
     * @param from One end.
     * @param to The other end.
     * @param point The point.
     * @return True if it is, the ends included.
     */
    static boolean isBetween(@NonNull Point from, @NonNull Point to, @NonNull Point point) {
        return cross(from, to, point) == 0
                && Math.min(from.x(), to.x()) <= point.x()
                && point.x() <= Math.max(from.x(), to.x())
                && Math.min(from.y(), to.y()) <= point.y()
                && point.y() <= Math.max(from.y(), to.y());
    }

    /**
     * A corner, counting round and round.
     *
     * @param index The number of the corner, which may be one past the last.
     * @return The corner.
     */
    public Point corner(int index) {
        return corners.get(index % corners.size());
    }

    /**
     * Whether a point is inside or on the edge.
     *
     * @param point The point.
     * @return True if it is.
     */
    public boolean contains(@NonNull Point point) {
        boolean inside = false;
        for (int i = 0; i < corners.size(); ++i) {
            final Point a = corner(i);
            final Point b = corner(i + 1);
            if (isBetween(a, b, point)) {
                return true;
            }
            if (a.y() > point.y() != b.y() > point.y()) {
                // Whether the edge crosses the line going right from the point
                inside ^= cross(a, b, point) > 0 == b.y() > a.y();
            }
        }
        return inside;
    }

    /**
     * Whether this is a proper outline: three corners or more, whose edges only meet at corners.
     *
     * @return True if it is.
     */
    public boolean isProper() {
        final int count = corners.size();
        if (count < 3) {
            return false;
        }
        for (int i = 0; i < count; ++i) {
            for (int j = i + 1; j < count; ++j) {
                final boolean neighbors = j == i + 1 || i == 0 && j == count - 1;
                if (!neighbors && touch(corner(i), corner(i + 1), corner(j), corner(j + 1))) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Whether two edges touch.
     *
     * @param a One end of the first.
     * @param b Its other end.
     * @param c One end of the second.
     * @param d Its other end.
     * @return True if they share any point.
     */
    private static boolean touch(
            @NonNull Point a, @NonNull Point b, @NonNull Point c, @NonNull Point d) {
        if (isBetween(a, b, c) || isBetween(a, b, d) || isBetween(c, d, a) || isBetween(c, d, b)) {
            return true;
        }
        return Long.signum(cross(a, b, c)) * Long.signum(cross(a, b, d)) < 0
                && Long.signum(cross(c, d, a)) * Long.signum(cross(c, d, b)) < 0;
    }

    /**
     * The top left corner of the smallest box around this.
     *
     * @return The corner, which may be outside the shape.
     */
    public Point least() {
        return new Point(
                corners.stream().mapToInt(Point::x).min().orElse(0),
                corners.stream().mapToInt(Point::y).min().orElse(0));
    }

    /**
     * The bottom right corner of the smallest box around this.
     *
     * @return The corner, which may be outside the shape.
     */
    public Point most() {
        return new Point(
                corners.stream().mapToInt(Point::x).max().orElse(0),
                corners.stream().mapToInt(Point::y).max().orElse(0));
    }
}
