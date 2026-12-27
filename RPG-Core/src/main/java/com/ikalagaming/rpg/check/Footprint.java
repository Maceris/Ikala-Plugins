package com.ikalagaming.rpg.check;

import com.ikalagaming.rpg.content.Size;
import com.ikalagaming.rpg.map.Point;

import lombok.NonNull;

/**
 * The part of the floor something covers, for checking maps: a circle, or a box that may be turned.
 * It uses floating point, so it is not for the game's rules.
 */
final class Footprint {

    /** How deep things may be in each other before it counts, in thousandths of a meter. */
    private static final double SLACK = 1;

    /** The middle, across. */
    private final double x;

    /** The middle, down. */
    private final double y;

    /** How far a circle goes from the middle, or 0 for a box. */
    private final double radius;

    /** A box's corners in order, each an x and a y, or null for a circle. */
    private final double[][] corners;

    private Footprint(double x, double y, double radius, double[][] corners) {
        this.x = x;
        this.y = y;
        this.radius = radius;
        this.corners = corners;
    }

    /**
     * What a thing covers.
     *
     * @param size How big it is.
     * @param at Its middle.
     * @param turn How far it is turned, in thousandths of a degree.
     * @return What it covers.
     */
    static Footprint of(@NonNull Size size, @NonNull Point at, int turn) {
        if (size.isRound()) {
            return new Footprint(at.x(), at.y(), size.radius(), null);
        }
        final double angle = Math.toRadians(turn / 1000.0);
        return box(
                at.x(),
                at.y(),
                Math.cos(angle) * size.width() / 2,
                Math.sin(angle) * size.width() / 2,
                size.depth() / 2.0);
    }

    /**
     * What a piece of wall covers.
     *
     * @param fromX One end, across.
     * @param fromY One end, down.
     * @param toX The other end, across.
     * @param toY The other end, down.
     * @param thick How thick it is.
     * @return What it covers.
     */
    static Footprint wall(double fromX, double fromY, double toX, double toY, double thick) {
        return box(
                (fromX + toX) / 2,
                (fromY + toY) / 2,
                (toX - fromX) / 2,
                (toY - fromY) / 2,
                thick / 2);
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
    private static Footprint box(double x, double y, double alongX, double alongY, double half) {
        final double length = Math.hypot(alongX, alongY);
        final double sideX = -alongY / length * half;
        final double sideY = alongX / length * half;
        return new Footprint(
                x,
                y,
                0,
                new double[][] {
                    {x - alongX - sideX, y - alongY - sideY},
                    {x + alongX - sideX, y + alongY - sideY},
                    {x + alongX + sideX, y + alongY + sideY},
                    {x - alongX + sideX, y - alongY + sideY}
                });
    }

    /**
     * Whether a point is on this.
     *
     * @param point The point.
     * @return True if it is, the edge included.
     */
    boolean contains(@NonNull Point point) {
        if (corners == null) {
            return Math.hypot(point.x() - x, point.y() - y) <= radius + SLACK;
        }
        return !isApart(
                new Footprint(point.x(), point.y(), 0, new double[][] {{point.x(), point.y()}}),
                -SLACK);
    }

    /**
     * Whether this and another cover some of the same floor.
     *
     * @param other The other.
     * @return True if they do, by more than a hair.
     */
    boolean overlaps(@NonNull Footprint other) {
        return !isApart(other, SLACK);
    }

    /**
     * Whether a straight line fits between this and another. Between two shapes without dents, one
     * always does if they are apart, and it runs along an edge or at right angles to the shortest
     * way to a circle.
     *
     * @param other The other.
     * @param slack How deep they may be in each other and still count as apart.
     * @return True if they are apart.
     */
    private boolean isApart(@NonNull Footprint other, double slack) {
        return isApartAlongEdges(other, slack)
                || other.isApartAlongEdges(this, slack)
                || isApartFromCircle(other, slack)
                || other.isApartFromCircle(this, slack);
    }

    /**
     * Whether a line along one of this one's edges fits between the two.
     *
     * @param other The other.
     * @param slack How deep they may be in each other.
     * @return True if one does.
     */
    private boolean isApartAlongEdges(@NonNull Footprint other, double slack) {
        if (corners == null || corners.length < 3) {
            return false;
        }
        for (int i = 0; i < corners.length; ++i) {
            final double[] from = corners[i];
            final double[] to = corners[(i + 1) % corners.length];
            if (isApartAcross(other, to[1] - from[1], from[0] - to[0], slack)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a line fits between a circle and the closest part of the other.
     *
     * @param other The other.
     * @param slack How deep they may be in each other.
     * @return True if one does. False if this isn't a circle.
     */
    private boolean isApartFromCircle(@NonNull Footprint other, double slack) {
        if (corners != null) {
            return false;
        }
        double nearX = other.x;
        double nearY = other.y;
        if (other.corners != null) {
            double least = Double.MAX_VALUE;
            for (double[] corner : other.corners) {
                final double distance = Math.hypot(corner[0] - x, corner[1] - y);
                if (distance < least) {
                    least = distance;
                    nearX = corner[0];
                    nearY = corner[1];
                }
            }
        }
        return isApartAcross(other, nearX - x, nearY - y, slack);
    }

    /**
     * Whether the two don't meet when seen from one side.
     *
     * @param other The other.
     * @param acrossX Which way to compare them, across.
     * @param acrossY The same, down.
     * @param slack How deep they may be in each other.
     * @return True if they don't.
     */
    private boolean isApartAcross(
            @NonNull Footprint other, double acrossX, double acrossY, double slack) {
        final double length = Math.hypot(acrossX, acrossY);
        if (length == 0) {
            return false;
        }
        final double[] mine = extent(acrossX / length, acrossY / length);
        final double[] theirs = other.extent(acrossX / length, acrossY / length);
        return mine[1] - slack <= theirs[0] || theirs[1] - slack <= mine[0];
    }

    /**
     * How far this reaches in some direction.
     *
     * @param directionX The direction, across.
     * @param directionY The direction, down.
     * @return The nearest and furthest it reaches.
     */
    private double[] extent(double directionX, double directionY) {
        if (corners == null) {
            final double middle = x * directionX + y * directionY;
            return new double[] {middle - radius, middle + radius};
        }
        double least = Double.MAX_VALUE;
        double most = -Double.MAX_VALUE;
        for (double[] corner : corners) {
            final double at = corner[0] * directionX + corner[1] * directionY;
            least = Math.min(least, at);
            most = Math.max(most, at);
        }
        return new double[] {least, most};
    }
}
