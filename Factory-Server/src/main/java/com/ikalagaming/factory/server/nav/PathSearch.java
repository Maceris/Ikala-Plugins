package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.world.MovementProfile;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.function.LongPredicate;
import java.util.stream.LongStream;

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

    /**
     * What a search adds to the cost of entering a place, for one creature's own reasons, such as
     * places other creatures are about to enter ({@link Crowd}). Never negative, so the estimate
     * stays a lower bound. Only level 0 searches apply it: links are shared by the size class.
     */
    @FunctionalInterface
    public interface Penalty {

        /** Nothing added. */
        Penalty NONE = place -> 0;

        /**
         * What entering a place adds.
         *
         * @param place The packed place.
         * @return The added cost, in milliseconds, 0 or more.
         */
        long cost(long place);
    }

    /**
     * Estimates the cost from places to the nearest of some aims. Moves cost what the way between
     * the middles of the places takes, so for a body that moves through leaves, whose middles are
     * up to two blocks from the cells that name them, the estimate goes by the middles too: by the
     * cells it could be more than the way costs, and the search would settle for a longer one.
     *
     * @param view The world.
     * @param profile How the body moves.
     * @param leaves Which leaves it moves in, 0 for a body whose places are all cells.
     * @param aims The packed aims.
     * @param middles Every aim's middles, as x and z after each other, in half blocks.
     * @param perBlock What going a block straight takes at the least, in milliseconds.
     */
    private record Estimate(
            NavView view,
            MovementProfile profile,
            int leaves,
            long[] aims,
            long[] middles,
            double perBlock) {

        /**
         * Estimates for a search.
         *
         * @param view The world.
         * @param profile How the body moves.
         * @param aims The packed aims, at least one.
         * @return The estimates.
         */
        static Estimate of(NavView view, MovementProfile profile, long[] aims) {
            final int leaves = NavView.leaves(profile);
            final Estimate cells =
                    new Estimate(
                            view,
                            profile,
                            leaves,
                            aims,
                            new long[0],
                            profile.cheapestMillisPerMeter());
            if (leaves == 0) {
                return cells;
            }
            final LongStream.Builder middles = LongStream.builder();
            for (long aim : aims) {
                final int x = NavView.unpackX(aim);
                final int z = NavView.unpackZ(aim);
                final int side = cells.leafSide(x, NavView.unpackY(aim), z);
                if (side == 0 || cells.stands(x, NavView.unpackY(aim), z)) {
                    middles.add(2L * x + 1).add(2L * z + 1);
                }
                if (side != 0) {
                    middles.add(2L * x + side).add(2L * z + side);
                }
            }
            return new Estimate(
                    view, profile, leaves, aims, middles.build().toArray(), cells.perBlock);
        }

        /**
         * The side of the leaf a cell names.
         *
         * @param x The cell's x.
         * @param y The cell's y.
         * @param z The cell's z.
         * @return The side in blocks, or 0 if it names none the body moves in.
         */
        private int leafSide(int x, int y, int z) {
            return view.corner(profile.size(), leaves, x, y, z)
                    ? view.leafSide(profile.size(), leaves, x, y, z)
                    : 0;
        }

        /**
         * Whether a cell is a place to stand or cling in, whether or not it names a leaf too.
         *
         * @param x The cell's x.
         * @param y The cell's y.
         * @param z The cell's z.
         * @return True if it is.
         */
        private boolean stands(int x, int y, int z) {
            return view.holds(
                    profile.size(), profile.climbing() != MovementProfile.Climbing.NONE, x, y, z);
        }

        /**
         * The estimate from a place. One that is both a leaf and a place to stand is left by either
         * middle, so it takes the nearer one.
         *
         * @param x The place's x.
         * @param y The place's y.
         * @param z The place's z.
         * @return The estimate, in milliseconds.
         */
        long from(int x, int y, int z) {
            if (leaves == 0) {
                return estimate(x, z, aims, perBlock);
            }
            final int side = leafSide(x, y, z);
            long least = Long.MAX_VALUE;
            if (side == 0 || stands(x, y, z)) {
                least = nearest(2L * x + 1, 2L * z + 1);
            }
            if (side != 0) {
                least = Math.min(least, nearest(2L * x + side, 2L * z + side));
            }
            return least;
        }

        /**
         * The estimate from a middle to the nearest aim's.
         *
         * @param x The middle's x, in half blocks.
         * @param z Its z, in half blocks.
         * @return The estimate, in milliseconds.
         */
        private long nearest(long x, long z) {
            long least = Long.MAX_VALUE;
            for (int i = 0; i < middles.length; i += 2) {
                least =
                        Math.min(
                                least,
                                estimate(
                                        Math.abs(x - middles[i]) / 2.0,
                                        Math.abs(z - middles[i + 1]) / 2.0,
                                        perBlock));
            }
            return least;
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
        return search(view, profile, start, goal, limit, place -> true);
    }

    /**
     * Search from a place to another through allowed places only, such as a corridor of boxes.
     *
     * @param view The world.
     * @param profile How the body moves.
     * @param start The packed start place.
     * @param goal The packed goal place.
     * @param limit The most places to expand.
     * @param allowed Whether a packed place may be on the path.
     * @return The path, or one to the reachable place nearest the goal.
     */
    public static NavPath search(
            @NonNull NavView view,
            @NonNull MovementProfile profile,
            long start,
            long goal,
            int limit,
            @NonNull LongPredicate allowed) {
        final LongPredicate isGoal = place -> place == goal;
        return search(view, profile, start, new long[] {goal}, limit, allowed, isGoal);
    }

    /**
     * Search from a place to the cheapest of several goals, such as the nearest of a few beds. The
     * estimate is to the nearest goal, so each place costs a little more to look at for every goal:
     * for many, flood instead ({@link Flood}).
     *
     * @param view The world.
     * @param profile How the body moves.
     * @param start The packed start place.
     * @param goals The packed goal places, at least one.
     * @param limit The most places to expand.
     * @return The path to the goal reached, or one to the reachable place nearest a goal.
     */
    public static NavPath search(
            @NonNull NavView view,
            @NonNull MovementProfile profile,
            long start,
            long @NonNull [] goals,
            int limit) {
        return search(view, profile, start, goals, limit, place -> true, Penalty.NONE);
    }

    /**
     * Search from a place to the cheapest of several goals through allowed places only, with a
     * penalty for entering some places. See {@link #search(NavView, MovementProfile, long, long[],
     * int)}.
     *
     * @param view The world.
     * @param profile How the body moves.
     * @param start The packed start place.
     * @param goals The packed goal places, at least one.
     * @param limit The most places to expand.
     * @param allowed Whether a packed place may be on the path.
     * @param penalty What entering a place adds.
     * @return The path to the goal reached, or one to the reachable place nearest a goal.
     */
    public static NavPath search(
            @NonNull NavView view,
            @NonNull MovementProfile profile,
            long start,
            long @NonNull [] goals,
            int limit,
            @NonNull LongPredicate allowed,
            @NonNull Penalty penalty) {
        final long[] sorted = goals.clone();
        Arrays.sort(sorted);
        return search(
                view,
                profile,
                start,
                sorted,
                limit,
                allowed,
                place -> Arrays.binarySearch(sorted, place) >= 0,
                penalty);
    }

    /**
     * Search from a place toward an aim until it reaches any of a set of places, through allowed
     * places only. See {@link #search(NavView, MovementProfile, long, long[], int, LongPredicate,
     * LongPredicate)}.
     *
     * @param view The world.
     * @param profile How the body moves.
     * @param start The packed start place.
     * @param aim The packed place estimates are taken to.
     * @param limit The most places to expand.
     * @param allowed Whether a packed place may be on the path.
     * @param done Whether a packed place ends the search.
     * @return The path, or one to the reachable place nearest the aim.
     */
    static NavPath search(
            NavView view,
            MovementProfile profile,
            long start,
            long aim,
            int limit,
            LongPredicate allowed,
            LongPredicate done) {
        return search(view, profile, start, new long[] {aim}, limit, allowed, done);
    }

    /**
     * Search from a place toward the nearest of some aims until it reaches any of a set of places,
     * through allowed places only. The path found is the one whose cost plus the estimate from its
     * end to the nearest aim is least: with an estimate that never drops faster than moves cost,
     * the first end taken from the open list is that one. An end need not be allowed itself; ends
     * aren't searched past.
     *
     * @param view The world.
     * @param profile How the body moves.
     * @param start The packed start place.
     * @param aims The packed places estimates are taken to, at least one.
     * @param limit The most places to expand.
     * @param allowed Whether a packed place may be on the path.
     * @param done Whether a packed place ends the search.
     * @return The path, or one to the reachable place nearest an aim.
     */
    static NavPath search(
            @NonNull NavView view,
            @NonNull MovementProfile profile,
            long start,
            long @NonNull [] aims,
            int limit,
            @NonNull LongPredicate allowed,
            @NonNull LongPredicate done) {
        return search(view, profile, start, aims, limit, allowed, done, Penalty.NONE);
    }

    /**
     * Search toward the nearest of some aims until reaching any of a set of places, through allowed
     * places only, with a penalty for entering some places. See {@link #search(NavView,
     * MovementProfile, long, long[], int, LongPredicate, LongPredicate)}.
     *
     * @param view The world.
     * @param profile How the body moves.
     * @param start The packed start place.
     * @param aims The packed places estimates are taken to, at least one.
     * @param limit The most places to expand.
     * @param allowed Whether a packed place may be on the path.
     * @param done Whether a packed place ends the search.
     * @param penalty What entering a place adds.
     * @return The path, or one to the reachable place nearest an aim.
     */
    static NavPath search(
            @NonNull NavView view,
            @NonNull MovementProfile profile,
            long start,
            long @NonNull [] aims,
            int limit,
            @NonNull LongPredicate allowed,
            @NonNull LongPredicate done,
            @NonNull Penalty penalty) {
        final int sx = NavView.unpackX(start);
        final int sy = NavView.unpackY(start);
        final int sz = NavView.unpackZ(start);
        if (!view.holds(
                profile.size(),
                profile.climbing() != MovementProfile.Climbing.NONE,
                NavView.leaves(profile),
                sx,
                sy,
                sz)) {
            return NavPath.none();
        }
        final MoveGenerator moves = MoveGenerator.forSearch(view, profile);
        final Estimate estimate = Estimate.of(view, profile, aims);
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
        final Node first = new Node(start(view, profile, sx, sy, sz), estimate.from(sx, sy, sz));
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
            if (done.test(node.move.place())) {
                return path(node, true, expanded);
            }
            if (++expanded > limit) {
                break;
            }
            final List<Move> out = new ArrayList<>();
            moves.moves(node.move.x(), node.move.y(), node.move.z(), out::add);
            for (Move move : out) {
                final long key = move.place();
                if (!allowed.test(key) && !done.test(key)) {
                    continue;
                }
                final long cost = node.cost + move.cost() + penalty.cost(key);
                Node next = nodes.get(key);
                if (next == null) {
                    next = new Node(move, estimate.from(move.x(), move.y(), move.z()));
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
     * The start of a path at a place: in an air leaf, with its side.
     *
     * @param view The world.
     * @param profile How the body moves.
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @return The start.
     */
    static Move start(NavView view, MovementProfile profile, int x, int y, int z) {
        final int feet = view.heldFeet(x, y, z);
        final int leaves = NavView.leaves(profile);
        if (leaves != 0 && view.corner(profile.size(), leaves, x, y, z)) {
            return new Move(
                    Move.Kind.START,
                    x,
                    y,
                    z,
                    feet,
                    0,
                    view.leafSide(profile.size(), leaves, x, y, z));
        }
        return new Move(Move.Kind.START, x, y, z, feet, 0);
    }

    /**
     * The least estimate to any of some places.
     *
     * @param x The place's x.
     * @param z The place's z.
     * @param aims The packed places.
     * @param perBlock What going a block straight takes at the least, in milliseconds.
     * @return The estimate.
     */
    static long estimate(int x, int z, long[] aims, double perBlock) {
        long least = Long.MAX_VALUE;
        for (long aim : aims) {
            least =
                    Math.min(
                            least,
                            estimate(x, z, NavView.unpackX(aim), NavView.unpackZ(aim), perBlock));
        }
        return least;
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
     * @param perBlock What going a block straight takes at the least, in milliseconds.
     * @return The estimate, in milliseconds.
     */
    static long estimate(int x, int z, int gx, int gz, double perBlock) {
        return estimate(Math.abs((long) x - gx), Math.abs((long) z - gz), perBlock);
    }

    /**
     * The estimate for a way across.
     *
     * @param dx How far it is along x, in blocks.
     * @param dz How far along z.
     * @param perBlock What going a block straight takes at the least, in milliseconds.
     * @return The estimate, in milliseconds.
     */
    private static long estimate(double dx, double dz, double perBlock) {
        final double straight = Math.max(dx, dz);
        final double diagonal = Math.min(dx, dz);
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
    private static NavPath path(@NonNull Node end, boolean reached, int expanded) {
        final List<Move> moves = new ArrayList<>();
        for (Node node = end; node != null; node = node.parent) {
            moves.add(node.move);
        }
        Collections.reverse(moves);
        return new NavPath(moves, reached, end.cost, expanded);
    }
}
