package com.ikalagaming.graphics.ui.graph;

import com.ikalagaming.graphics.gui.util.RectFloat;
import com.ikalagaming.graphics.ui.graph.Port.Side;

import lombok.NonNull;

import java.util.List;

/**
 * Works out the path of links between nodes, from the nodes' rectangles. Pure geometry, in pixels,
 * so it can be tested on its own.
 */
public final class Router {

    /**
     * One link to route: what it joins, and what is worked out about it from the other links. Kept
     * and connected again as the nodes move, which makes nothing.
     */
    public static final class Link {
        /** A key for the node the link leaves. */
        private Object from;

        /** The side it leaves, never {@code auto}. */
        private Side fromSide;

        /** Where it leaves, x. */
        private float fromX;

        /** Where it leaves, y. */
        private float fromY;

        /** A key for the node the link enters. */
        private Object to;

        /** The side it enters, never {@code auto}. */
        private Side toSide;

        /** Where it enters, x. */
        private float toX;

        /** Where it enters, y. */
        private float toY;

        /** How it is routed. */
        private Route route;

        /** The coordinate its middle runs along, or NaN to go halfway. */
        private float midline;

        /** How many links leave the same side of the same node and can share its trunk. */
        private int leavingTogether;

        /** Whether it lights up, see {@link Highlight#light}. */
        boolean lit;

        /** The next link whose far end the highlight has yet to follow, or null. */
        Link nextToFollow;

        /**
         * Join two nodes where they are.
         *
         * @param from A key for the node the link leaves.
         * @param fromRect Where that node is.
         * @param fromPort Where on it the link leaves.
         * @param to A key for the node the link enters.
         * @param toRect Where that node is.
         * @param toPort Where on it the link enters.
         * @param route How it is routed.
         * @return This link.
         */
        public Link connect(
                @NonNull Object from,
                @NonNull RectFloat fromRect,
                @NonNull Port fromPort,
                @NonNull Object to,
                @NonNull RectFloat toRect,
                @NonNull Port toPort,
                @NonNull Route route) {
            this.from = from;
            this.to = to;
            this.route = route;
            final Side facing = facing(fromRect, toRect);
            fromSide = fromPort.side() == Side.AUTO ? facing : fromPort.side();
            toSide = toPort.side() == Side.AUTO ? opposite(facing) : toPort.side();
            fromX = anchorX(fromRect, fromSide, fromPort.offset());
            fromY = anchorY(fromRect, fromSide, fromPort.offset());
            toX = anchorX(toRect, toSide, toPort.offset());
            toY = anchorY(toRect, toSide, toPort.offset());
            midline = Float.NaN;
            leavingTogether = 0;
            lit = false;
            nextToFollow = null;
            return this;
        }

        /**
         * The node it leaves.
         *
         * @return The node's key.
         */
        public Object from() {
            return from;
        }

        /**
         * The node it enters.
         *
         * @return The node's key.
         */
        public Object to() {
            return to;
        }

        /**
         * The side it leaves.
         *
         * @return The side, never {@code auto}.
         */
        public Side fromSide() {
            return fromSide;
        }

        /**
         * The side it enters.
         *
         * @return The side, never {@code auto}.
         */
        public Side toSide() {
            return toSide;
        }

        /**
         * The coordinate its middle runs along, see {@link Router#shareTrunks}.
         *
         * @return The coordinate, or NaN if it goes halfway or has no middle.
         */
        public float midline() {
            return midline;
        }

        /**
         * Whether it lights up, see {@link Highlight#light}.
         *
         * @return True if it does.
         */
        public boolean isLit() {
            return lit;
        }

        /**
         * Whether it has a middle part that runs across, so it can share a trunk: orthogonal, and
         * leaving and entering along the same axis.
         *
         * @return True if it can share a trunk.
         */
        private boolean sharesTrunk() {
            return route == Route.ORTHOGONAL
                    && ((fromSide.vertical() && toSide.vertical())
                            || (fromSide.horizontal() && toSide.horizontal()));
        }

        /**
         * Whether it leaves the same side of the same node as another.
         *
         * @param other The other.
         * @return True if it does.
         */
        private boolean leavesWith(@NonNull Link other) {
            return fromSide == other.fromSide && from.equals(other.from);
        }

        /**
         * Whether it enters the same side of the same node as another.
         *
         * @param other The other.
         * @return True if it does.
         */
        private boolean entersWith(@NonNull Link other) {
            return toSide == other.toSide && to.equals(other.to);
        }
    }

    /**
     * The side of a node that faces another, along the axis they are furthest apart along.
     *
     * @param from The node.
     * @param to The other.
     * @return The side.
     */
    private static Side facing(@NonNull RectFloat from, @NonNull RectFloat to) {
        final float dx = to.getCenterX() - from.getCenterX();
        final float dy = to.getCenterY() - from.getCenterY();
        if (Math.abs(dy) >= Math.abs(dx)) {
            return dy >= 0 ? Side.BOTTOM : Side.TOP;
        }
        return dx >= 0 ? Side.RIGHT : Side.LEFT;
    }

    /**
     * The side across from another.
     *
     * @param side The side.
     * @return The opposite one.
     */
    private static Side opposite(@NonNull Side side) {
        return switch (side) {
            case TOP -> Side.BOTTOM;
            case BOTTOM -> Side.TOP;
            case LEFT -> Side.RIGHT;
            case RIGHT -> Side.LEFT;
            case CENTER, AUTO -> side;
        };
    }

    /**
     * Where a port is on a node, across.
     *
     * @param rect The node.
     * @param side The side, not {@code auto}.
     * @param offset How far along the side from its middle, as a fraction of its length.
     * @return The point's x.
     */
    public static float anchorX(@NonNull RectFloat rect, @NonNull Side side, float offset) {
        return switch (side) {
            case TOP, BOTTOM -> rect.getCenterX() + offset * rect.getWidth();
            case LEFT -> rect.getLeft();
            case RIGHT -> rect.getRight();
            case CENTER, AUTO -> rect.getCenterX();
        };
    }

    /**
     * Where a port is on a node, down.
     *
     * @param rect The node.
     * @param side The side, not {@code auto}.
     * @param offset How far along the side from its middle, as a fraction of its length.
     * @return The point's y.
     */
    public static float anchorY(@NonNull RectFloat rect, @NonNull Side side, float offset) {
        return switch (side) {
            case TOP -> rect.getTop();
            case BOTTOM -> rect.getBottom();
            case LEFT, RIGHT -> rect.getCenterY() + offset * rect.getHeight();
            case CENTER, AUTO -> rect.getCenterY();
        };
    }

    /**
     * Find the shared midlines for orthogonal links, so links that leave the same side of a node
     * branch off one trunk, and links that enter the same side of a node merge into one. A trunk
     * sits halfway between the shared side and the nearest node at the other ends.
     *
     * @param links The links, just connected. Each one's {@link Link#midline} is set.
     */
    public static void shareTrunks(@NonNull List<Link> links) {
        // Links leaving together share a trunk near their source
        for (int i = 0; i < links.size(); ++i) {
            final Link first = links.get(i);
            if (first.leavingTogether > 0 || !first.sharesTrunk()) {
                continue;
            }
            final float trunk = trunk(links, i, true);
            int count = 0;
            for (int j = i; j < links.size(); ++j) {
                count += isInGroup(links.get(j), first, true) ? 1 : 0;
            }
            for (int j = i; j < links.size(); ++j) {
                final Link link = links.get(j);
                if (isInGroup(link, first, true)) {
                    link.leavingTogether = count;
                    link.midline = trunk;
                }
            }
        }
        // Links that merge into a node, and don't branch from a shared trunk, merge near it
        for (int i = 0; i < links.size(); ++i) {
            final Link first = links.get(i);
            if (!isInGroup(first, first, false) || !isFirstToEnter(links, i)) {
                continue;
            }
            int count = 0;
            for (int j = i; j < links.size(); ++j) {
                count += isInGroup(links.get(j), first, false) ? 1 : 0;
            }
            if (count < 2) {
                continue;
            }
            final float trunk = trunk(links, i, false);
            for (int j = i; j < links.size(); ++j) {
                if (isInGroup(links.get(j), first, false)) {
                    links.get(j).midline = trunk;
                }
            }
        }
    }

    /**
     * Whether a link shares a trunk with another: they leave the same side together, or enter the
     * same side without either sharing the trunk it leaves by.
     *
     * @param link The link.
     * @param first The other, which can be the same one.
     * @param leaving Whether to look at the sides they leave, rather than the ones they enter.
     * @return True if it is in the other's group.
     */
    private static boolean isInGroup(@NonNull Link link, @NonNull Link first, boolean leaving) {
        if (!link.sharesTrunk()) {
            return false;
        }
        return leaving
                ? link.leavesWith(first)
                : link.leavingTogether == 1 && link.entersWith(first);
    }

    /**
     * Whether no link before one merges into the same trunk.
     *
     * @param links Every link.
     * @param index The link.
     * @return True if it is the first of its group.
     */
    private static boolean isFirstToEnter(@NonNull List<Link> links, int index) {
        for (int i = 0; i < index; ++i) {
            if (isInGroup(links.get(i), links.get(index), false)) {
                return false;
            }
        }
        return true;
    }

    /**
     * The trunk for a group of links sharing a side: halfway between the shared side and the
     * nearest of the other ends.
     *
     * @param links Every link.
     * @param index The first link of the group.
     * @param leaving Whether they share the side they leave, rather than the one they enter.
     * @return The trunk's coordinate.
     */
    private static float trunk(@NonNull List<Link> links, int index, boolean leaving) {
        final Link first = links.get(index);
        final boolean vertical = (leaving ? first.fromSide : first.toSide).vertical();
        final float base = end(first, leaving, vertical);
        float nearest = Float.NaN;
        for (int i = index; i < links.size(); ++i) {
            final Link link = links.get(i);
            if (!isInGroup(link, first, leaving)) {
                continue;
            }
            final float value = end(link, !leaving, vertical);
            if (Float.isNaN(nearest) || Math.abs(value - base) < Math.abs(nearest - base)) {
                nearest = value;
            }
        }
        return (base + nearest) / 2;
    }

    /**
     * One coordinate of an end of a link.
     *
     * @param link The link.
     * @param from Whether to look at the end it leaves from.
     * @param vertical Whether to give the y coordinate, rather than x.
     * @return The coordinate.
     */
    private static float end(@NonNull Link link, boolean from, boolean vertical) {
        if (from) {
            return vertical ? link.fromY : link.fromX;
        }
        return vertical ? link.toY : link.toX;
    }

    /**
     * Route a link, along its midline if it has one.
     *
     * @param link The link.
     * @param curveReach How far a curve's control points reach out from its ends, in pixels.
     * @param out Receives the path instead of what it held: a polyline, or for a curve, the start,
     *     two control points and the end.
     * @return Whether it is a cubic bezier curve.
     */
    public static boolean route(@NonNull Link link, float curveReach, @NonNull Polyline out) {
        out.clear();
        out.add(link.fromX, link.fromY);
        if (link.route == Route.ORTHOGONAL) {
            addTurns(link, out);
        } else if (link.route == Route.CURVE) {
            final float dx = link.fromX - link.toX;
            final float dy = link.fromY - link.toY;
            final float reach = Math.max(curveReach, (float) Math.sqrt(dx * dx + dy * dy) * 0.4f);
            addControl(link.fromSide, link.fromX, link.fromY, link.toX, link.toY, reach, out);
            addControl(link.toSide, link.toX, link.toY, link.fromX, link.fromY, reach, out);
        }
        out.add(link.toX, link.toY);
        if (link.route == Route.ORTHOGONAL) {
            // A trunk can pass through an end
            out.removeRepeats();
        }
        return link.route == Route.CURVE;
    }

    /**
     * Add a curve's control point, out from the side its end is on, or for the center, toward the
     * other end.
     *
     * @param side The side.
     * @param x Where the end is, x.
     * @param y Where the end is, y.
     * @param towardX Where the other end is, x.
     * @param towardY Where the other end is, y.
     * @param reach How far out it is, in pixels.
     * @param out Receives the point.
     */
    private static void addControl(
            @NonNull Side side,
            float x,
            float y,
            float towardX,
            float towardY,
            float reach,
            @NonNull Polyline out) {
        switch (side) {
            case TOP -> out.add(x, y - reach);
            case BOTTOM -> out.add(x, y + reach);
            case LEFT -> out.add(x - reach, y);
            case RIGHT -> out.add(x + reach, y);
            case CENTER, AUTO -> {
                final float dx = towardX - x;
                final float dy = towardY - y;
                final float squared = dx * dx + dy * dy;
                if (squared < 1e-8f) {
                    out.add(x + reach, y);
                } else {
                    final float scale = reach / (float) Math.sqrt(squared);
                    out.add(x + dx * scale, y + dy * scale);
                }
            }
        }
    }

    /**
     * Add the corners of a link that runs along horizontal and vertical lines only.
     *
     * @param link The link.
     * @param out Receives the corners.
     */
    private static void addTurns(@NonNull Link link, @NonNull Polyline out) {
        final float ax = link.fromX;
        final float ay = link.fromY;
        final float bx = link.toX;
        final float by = link.toY;
        final boolean shared = !Float.isNaN(link.midline);
        final boolean fromVertical = isVertical(link.fromSide, bx - ax, by - ay);
        final boolean toVertical = isVertical(link.toSide, ax - bx, ay - by);
        if (fromVertical && toVertical) {
            if (Math.abs(ax - bx) >= 0.5f || shared) {
                final float y = shared ? link.midline : (ay + by) / 2;
                out.add(ax, y);
                out.add(bx, y);
            }
        } else if (!fromVertical && !toVertical) {
            if (Math.abs(ay - by) >= 0.5f || shared) {
                final float x = shared ? link.midline : (ax + bx) / 2;
                out.add(x, ay);
                out.add(x, by);
            }
        } else if (fromVertical) {
            // Down or up, then across into the side
            out.add(ax, by);
        } else {
            // Across, then down or up into the side
            out.add(bx, ay);
        }
    }

    /**
     * Whether an orthogonal route leaves an end up or down. The center leaves along the axis the
     * other end is furthest along.
     *
     * @param side The side the end is on.
     * @param dx How far across the other end is.
     * @param dy How far down the other end is.
     * @return True for up or down, false for left or right.
     */
    private static boolean isVertical(@NonNull Side side, float dx, float dy) {
        return side == Side.CENTER || side == Side.AUTO
                ? Math.abs(dy) >= Math.abs(dx)
                : side.vertical();
    }

    /** Static helpers only. */
    private Router() {}
}
