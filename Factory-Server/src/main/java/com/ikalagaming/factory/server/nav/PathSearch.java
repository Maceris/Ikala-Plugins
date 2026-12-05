package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.world.MovementProfile;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Plain A* over the level 0 graph: places and the moves between them. It is the search for short
 * trips, and the oracle hierarchical searches are checked against. See the Navigation design doc,
 * "Queries".
 */
public final class PathSearch {

    /** How many places a search expands before giving up, unless told otherwise. */
    public static final int DEFAULT_LIMIT = 50_000;

    /** What a diagonal block costs beyond a straight one, as a share of it. */
    private static final double DIAGONAL_EXTRA = Math.sqrt(2) - 1;

    /** How much of the octile estimate is used. */
    private static final double SLACK = 0.995;

    /** A place reached by the search. */
    private static final class Node {
        /** The cheapest move found to it so far, with its place. */
        private Move move;

        /** The node it was reached from, or null at the start. */
        private Node parent;

        /** The cost from the start. */
        private long cost;

        /** The estimate to the goal. */
        private final long estimate;

        /** When it was last queued, to break ties the same way every time. */
        private long order;

        /** Whether it was expanded. */
        private boolean closed;

        /**
         * A node.
         *
         * @param move The move that reached it.
         * @param estimate The estimate to the goal.
         */
        Node(Move move, long estimate) {
            this.move = move;
            this.estimate = estimate;
        }
    }

    /** An entry in the open list: a node at a cost, stale once the node's cost drops. */
    private record Entry(Node node, long cost, long order) {}

    /** Not made. */
    private PathSearch() {}

    /**
     * Search from a place to another.
     *
     * @param view The world.
     * @param profile How the body moves.
     * @param start The packed start place.
     * @param goal The packed goal place.
     * @param limit The most places to expand.
     * @return The path, or one to the reachable place nearest the goal.
     */
    public static NavPath search(
            @NonNull NavView view,
            @NonNull MovementProfile profile,
            long start,
            long goal,
            int limit) {
        final int sx = NavView.unpackX(start);
        final int sy = NavView.unpackY(start);
        final int sz = NavView.unpackZ(start);
        if (!view.fits(profile.size(), sx, sy, sz)) {
            return NavPath.none();
        }
        final MoveGenerator moves = new MoveGenerator(view, profile);
        final int gx = NavView.unpackX(goal);
        final int gz = NavView.unpackZ(goal);
        final double perBlock = profile.walkMillis(1);
        final Map<Long, Node> nodes = new HashMap<>();
        final PriorityQueue<Entry> open =
                new PriorityQueue<>(
                        (a, b) -> {
                            final int byF =
                                    Long.compare(
                                            a.cost() + a.node().estimate,
                                            b.cost() + b.node().estimate);
                            if (byF != 0) {
                                return byF;
                            }
                            final int byH = Long.compare(a.node().estimate, b.node().estimate);
                            return byH != 0 ? byH : Long.compare(a.order(), b.order());
                        });
        long order = 0;
        final Node first =
                new Node(
                        new Move(Move.Kind.START, sx, sy, sz, view.feet(sx, sy, sz), 0),
                        estimate(sx, sz, gx, gz, perBlock));
        nodes.put(start, first);
        open.add(new Entry(first, 0, order++));
        Node nearest = first;
        int expanded = 0;
        while (!open.isEmpty()) {
            final Entry entry = open.poll();
            final Node node = entry.node();
            if (node.closed || entry.cost() != node.cost) {
                continue;
            }
            node.closed = true;
            if (node.estimate < nearest.estimate
                    || node.estimate == nearest.estimate && node.cost < nearest.cost) {
                nearest = node;
            }
            if (node.move.place() == goal) {
                return path(node, true, expanded);
            }
            if (++expanded > limit) {
                break;
            }
            final List<Move> out = new ArrayList<>();
            moves.moves(node.move.x(), node.move.y(), node.move.z(), out::add);
            for (Move move : out) {
                final long cost = node.cost + move.cost();
                final long key = move.place();
                Node next = nodes.get(key);
                if (next == null) {
                    next =
                            new Node(
                                    move,
                                    estimate(move.x(), move.z(), gx, gz, perBlock));
                    nodes.put(key, next);
                } else if (next.closed || cost >= next.cost) {
                    continue;
                }
                next.move = move;
                next.parent = node;
                next.cost = cost;
                next.order = order++;
                open.add(new Entry(next, cost, next.order));
            }
        }
        return path(nearest, false, expanded);
    }

    /**
     * The estimate from a place to the goal, which never overestimates: every move costs at least
     * walking its distance across, so the octile distance across at walking pace, a hair under so
     * moves' rounding to whole milliseconds can't make it over.
     *
     * @param x The place's x.
     * @param z The place's z.
     * @param gx The goal's x.
     * @param gz The goal's z.
     * @param perBlock What walking a block straight takes, in milliseconds.
     * @return The estimate, in milliseconds.
     */
    private static long estimate(int x, int z, int gx, int gz, double perBlock) {
        final long dx = Math.abs((long) x - gx);
        final long dz = Math.abs((long) z - gz);
        final long straight = Math.max(dx, dz);
        final long diagonal = Math.min(dx, dz);
        return (long) Math.floor(perBlock * (straight + DIAGONAL_EXTRA * diagonal) * SLACK);
    }

    /**
     * The moves to a node.
     *
     * @param end The node.
     * @param reached Whether it is the goal.
     * @param expanded How many places were expanded.
     * @return The path.
     */
    private static NavPath path(Node end, boolean reached, int expanded) {
        final List<Move> moves = new ArrayList<>();
        for (Node node = end; node != null; node = node.parent) {
            moves.add(node.move);
        }
        Collections.reverse(moves);
        return new NavPath(moves, reached, end.cost, expanded);
    }
}
