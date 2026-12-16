package com.ikalagaming.factory.world.gen;

import lombok.NonNull;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Finds a road's coarse route: an A* search over a grid of points {@value #STEP} blocks apart,
 * inside a corridor around the straight line between its ends, with heights from a {@link
 * TerrainProbe}. See the Roads design doc.
 *
 * <p>A step costs its length, more where it climbs, and much more where it climbs faster than the
 * road's greatest grade, by the length switchbacks would need. Water a cart can't ford, ground the
 * probe can't find, and the houses of settlements are impassable.
 */
final class RoadRouter {

    /** How far apart the grid's points are, in blocks, for routes up to {@value #FINE_LENGTH}. */
    static final int FINE_STEP = 16;

    /** How far apart the grid's points are, in blocks, for longer routes. */
    static final int STEP = 32;

    /** The longest route searched on the finer grid, in blocks. */
    static final int FINE_LENGTH = 3000;

    /**
     * How much more the search trusts its estimate of the cost left than the cost so far: above 1,
     * it looks at far fewer points for a route a little longer than the best.
     */
    private static final double GREED = 2.0;

    /** The most points a search looks at before giving up. */
    static final int MAX_VISITS = 400_000;

    /**
     * The most points looked at backward from the goal for whether it is cut off, before the search
     * itself: a goal cut off inside the corridor would otherwise only show once the search ran out
     * of corridor, which can take minutes.
     */
    static final int CUT_OFF_VISITS = 512;

    /** Why a search found no route when every way from the start, or to the goal, ran out. */
    static final String NO_WAY = "no way inside the corridor";

    /** A mask on the points looked at: a search checks whether it was told to stop every 256. */
    private static final int INTERRUPT_CHECK = 255;

    /** How much a step climbing at the greatest grade costs, past its length, per unit length. */
    private static final double CLIMB_COST = 1.5;

    /** How much switchbacks cost past the length they need, per unit length. */
    private static final double SWITCHBACK_COST = 2.0;

    /**
     * How much a bump or dip between two points costs, per unit length, for each block it stands
     * from the straight line between them, per block of the step.
     */
    private static final double EARTHWORK_COST = 8.0;

    /** How much a step over a bridge costs, per unit length. */
    private static final double BRIDGE_COST = 6.0;

    /** How far above the water a bridge's deck stands at least, in blocks. */
    static final int BRIDGE_CLEARANCE = 3;

    /** The lines along which a bridge may cross water: across, down, and both diagonals. */
    private static final int[][] LINES = {{1, 0}, {0, 1}, {1, 1}, {1, -1}};

    /** How much a step through a tunnel costs, per unit length. */
    private static final double TUNNEL_COST = 4.0;

    /** The longest tunnel the search digs, in blocks. */
    static final int MAX_TUNNEL = 512;

    /** How many of the moves a tunnel may run along: the 8 around a point. */
    private static final int TUNNEL_MOVES = 8;

    /** A point's mark for a tunnel from the point before it. */
    static final long THROUGH = 1;

    /** How much a step through a ford costs, per unit length. */
    private static final double FORD_COST = 4.0;

    /** How near its ends a route may pass between houses, in blocks. */
    static final double END_CLEAR = 2.0 * FINE_STEP;

    /** The widest road that fords shallow water rather than bridging it, in blocks. */
    static final int FORD_WIDTH = 3;

    /** The deepest water a road fords, in blocks. */
    static final int FORD_DEPTH = 1;

    /**
     * The moves from a point: the 8 around it and the 8 a knight's move away, for smoother lines.
     */
    private static final int[][] MOVES = {
        {1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1},
        {2, 1}, {2, -1}, {-2, 1}, {-2, -1}, {1, 2}, {1, -2}, {-1, 2}, {-1, -2}
    };

    /**
     * A box across, inclusive, in blocks.
     *
     * @param minX The least x.
     * @param minZ The least z.
     * @param maxX The greatest x.
     * @param maxZ The greatest z.
     */
    record Area(long minX, long minZ, long maxX, long maxZ) {

        /**
         * Whether a column is inside.
         *
         * @param x The x.
         * @param z The z.
         * @return True if inside.
         */
        boolean contains(long x, long z) {
            return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
        }
    }

    /** What a route keeps out of, such as houses. */
    @FunctionalInterface
    interface Obstacles {

        /** Nothing in the way. */
        Obstacles NONE = (x0, z0, x1, z1) -> false;

        /**
         * Whether a straight line between two columns passes through any.
         *
         * @param x0 The first column's x.
         * @param z0 The first column's z.
         * @param x1 The second column's x.
         * @param z1 The second column's z.
         * @return True if it does.
         */
        boolean crosses(long x0, long z0, long x1, long z1);

        /**
         * Some boxes.
         *
         * @param areas The boxes.
         * @return The obstacles.
         */
        static Obstacles of(@NonNull List<Area> areas) {
            final List<Area> copy = List.copyOf(areas);
            return (x0, z0, x1, z1) -> crossesAny(copy, x0, z0, x1, z1);
        }
    }

    /**
     * What a search found.
     *
     * @param points The route's points from start to goal, each {x, z, through}, or null if there
     *     is none: through is {@link #THROUGH} where the step to the point from the one before goes
     *     through a tunnel, 0 otherwise.
     * @param visits How many points it looked at.
     * @param reason Why there is no route, or null.
     */
    record Result(List<long[]> points, int visits, String reason) {}

    /**
     * A point waiting to be looked at.
     *
     * @param key The point.
     * @param estimate Its cost so far plus the least it can cost from here.
     */
    private record Open(long key, double estimate) {}

    /** Not made. */
    private RoadRouter() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /**
     * Find a route.
     *
     * @param probe Where the ground is.
     * @param from The start, {x, z}.
     * @param to The goal, {x, z}.
     * @param corridor Where the route may go.
     * @param blocked What it must keep out of, such as houses.
     * @param maxGrade The road's greatest grade.
     * @param fords Whether it may ford shallow water.
     * @param maxSpan The widest water it bridges, or 0 if it doesn't.
     * @return The route, or why there is none.
     */
    static Result route(
            @NonNull TerrainProbe probe,
            long @NonNull [] from,
            long @NonNull [] to,
            @NonNull Area corridor,
            @NonNull Obstacles blocked,
            double maxGrade,
            boolean fords,
            int maxSpan) {
        final int step =
                Math.hypot((double) to[0] - from[0], (double) to[1] - from[1]) <= FINE_LENGTH
                        ? FINE_STEP
                        : STEP;
        final long startX = Math.round((double) from[0] / step);
        final long startZ = Math.round((double) from[1] / step);
        final long goalX = Math.round((double) to[0] / step);
        final long goalZ = Math.round((double) to[1] / step);
        final long start = key(startX, startZ);
        final long goal = key(goalX, goalZ);
        final int cutOff =
                cutOff(
                        probe, start, goal, step, from, to, corridor, blocked, maxGrade, fords,
                        maxSpan);
        if (cutOff >= 0) {
            return new Result(null, cutOff, NO_WAY);
        }
        final Map<Long, Double> costs = new HashMap<>();
        final Map<Long, Long> cameFrom = new HashMap<>();
        // The points last reached through a tunnel
        final Set<Long> tunneled = new HashSet<>();
        final PriorityQueue<Open> open =
                new PriorityQueue<>((a, b) -> Double.compare(a.estimate(), b.estimate()));
        costs.put(start, 0.0);
        open.add(new Open(start, distance(startX, startZ, goalX, goalZ) * step * GREED));
        int visits = 0;
        while (!open.isEmpty()) {
            final Open here = open.poll();
            final long key = here.key();
            final long gx = unpackX(key);
            final long gz = unpackZ(key);
            final double cost = costs.get(key);
            if (here.estimate() > cost + distance(gx, gz, goalX, goalZ) * step * GREED + 1e-9) {
                continue;
            }
            if (key == goal) {
                return new Result(path(cameFrom, tunneled, goal, from, to, step), visits, null);
            }
            if (++visits > MAX_VISITS) {
                return new Result(null, visits, "the search looked at too many points");
            }
            if ((visits & INTERRUPT_CHECK) == 0 && Thread.currentThread().isInterrupted()) {
                // Thrown rather than answered, so no cache keeps a road that was never routed
                throw new java.util.concurrent.CancellationException("Routing was stopped");
            }
            final TerrainProbe.Column column = probe.column((int) (gx * step), (int) (gz * step));
            for (int[] move : MOVES) {
                final long nx = gx + move[0];
                final long nz = gz + move[1];
                final long x = nx * step;
                final long z = nz * step;
                final long next = key(nx, nz);
                if (!allowed(x, z, from, to, corridor, blocked)
                        || (!nearEnd(gx * step, gz * step, from, to)
                                && !nearEnd(x, z, from, to)
                                && blocked.crosses(gx * step, gz * step, x, z))) {
                    continue;
                }
                final double price =
                        stepCost(probe, column, x, z, move, step, maxGrade, fords, maxSpan);
                if (Double.isInfinite(price)) {
                    continue;
                }
                final double total = cost + price;
                final Double known = costs.get(next);
                if (known == null || total < known) {
                    costs.put(next, total);
                    cameFrom.put(next, key);
                    tunneled.remove(next);
                    open.add(new Open(next, total + distance(nx, nz, goalX, goalZ) * step * GREED));
                }
            }
            // Straight through a ridge, where the way ahead climbs too steeply
            for (int d = 0; d < TUNNEL_MOVES; ++d) {
                final int[] move = MOVES[d];
                final int length =
                        tunnel(
                                probe, column, gx, gz, move, step, maxGrade, from, to, corridor,
                                blocked);
                if (length == 0) {
                    continue;
                }
                final long nx = gx + (long) move[0] * length;
                final long nz = gz + (long) move[1] * length;
                final long next = key(nx, nz);
                final double total =
                        cost + Math.hypot(move[0], move[1]) * step * length * TUNNEL_COST;
                final Double known = costs.get(next);
                if (known == null || total < known) {
                    costs.put(next, total);
                    cameFrom.put(next, key);
                    tunneled.add(next);
                    open.add(new Open(next, total + distance(nx, nz, goalX, goalZ) * step * GREED));
                }
            }
        }
        return new Result(null, visits, NO_WAY);
    }

    /**
     * Whether the goal is cut off: every point a route could reach it from is found, looking
     * backward over the same steps the search takes forward, and the start isn't among them. Only a
     * goal cut off within a few points is found; a farther barrier is left to the search.
     *
     * @param probe Where the ground is.
     * @param start The start, as a grid point.
     * @param goal The goal, as a grid point.
     * @param step How far apart the grid's points are.
     * @param from The start, {x, z}.
     * @param to The goal, {x, z}.
     * @param corridor Where the route may go.
     * @param blocked What it must keep out of.
     * @param maxGrade The road's greatest grade.
     * @param fords Whether it may ford shallow water.
     * @param maxSpan The widest water it bridges, or 0 if it doesn't.
     * @return How many points were looked at if the goal is cut off, or -1 if it may not be.
     */
    private static int cutOff(
            TerrainProbe probe,
            long start,
            long goal,
            int step,
            long[] from,
            long[] to,
            Area corridor,
            Obstacles blocked,
            double maxGrade,
            boolean fords,
            int maxSpan) {
        if (start == goal) {
            return -1;
        }
        if (!allowed(unpackX(goal) * step, unpackZ(goal) * step, from, to, corridor, blocked)) {
            // The search never steps onto the goal
            return 0;
        }
        final Set<Long> seen = new HashSet<>();
        final ArrayDeque<Long> queue = new ArrayDeque<>();
        seen.add(goal);
        queue.add(goal);
        int visits = 0;
        while (!queue.isEmpty()) {
            if (++visits > CUT_OFF_VISITS) {
                return -1;
            }
            final long key = queue.poll();
            final long gx = unpackX(key);
            final long gz = unpackZ(key);
            for (int[] move : MOVES) {
                // The search's step from here to the point looked at
                final long hx = gx - move[0];
                final long hz = gz - move[1];
                final long here = key(hx, hz);
                if (seen.contains(here)) {
                    continue;
                }
                final long x = hx * step;
                final long z = hz * step;
                if (here != start && !allowed(x, z, from, to, corridor, blocked)) {
                    continue;
                }
                final double price =
                        stepCost(
                                probe,
                                probe.column((int) x, (int) z),
                                gx * step,
                                gz * step,
                                move,
                                step,
                                maxGrade,
                                fords,
                                maxSpan);
                if (Double.isInfinite(price)) {
                    continue;
                }
                if (here == start) {
                    return -1;
                }
                seen.add(here);
                queue.add(here);
            }
        }
        return visits;
    }

    /**
     * Whether the search may step onto a column.
     *
     * @param x The x.
     * @param z The z.
     * @param from The start, {x, z}.
     * @param to The goal, {x, z}.
     * @param corridor Where the route may go.
     * @param blocked What it must keep out of.
     * @return True if it may.
     */
    private static boolean allowed(
            long x, long z, long[] from, long[] to, Area corridor, Obstacles blocked) {
        return corridor.contains(x, z) && (nearEnd(x, z, from, to) || !blocked.crosses(x, z, x, z));
    }

    /**
     * What a step costs.
     *
     * @param probe Where the ground is.
     * @param here The ground the step starts from.
     * @param x The x it goes to.
     * @param z The z it goes to.
     * @param move The move, in grid points.
     * @param step How far apart the grid's points are.
     * @param maxGrade The road's greatest grade.
     * @param fords Whether it may ford shallow water.
     * @param maxSpan The widest water it bridges, or 0 if it doesn't.
     * @return The cost, or infinity if it can't go there.
     */
    private static double stepCost(
            TerrainProbe probe,
            TerrainProbe.Column here,
            long x,
            long z,
            int[] move,
            int step,
            double maxGrade,
            boolean fords,
            int maxSpan) {
        final TerrainProbe.Column there = probe.column((int) x, (int) z);
        if (there.ground() == TerrainProbe.NONE || here.ground() == TerrainProbe.NONE) {
            return Double.POSITIVE_INFINITY;
        }
        final double length = Math.hypot(move[0], move[1]) * step;
        double cost = length;
        if (there.wet()) {
            if (fords && there.depth() <= FORD_DEPTH) {
                cost = length * FORD_COST;
            } else if (maxSpan > 0 && bridgeable(probe, x, z, step, maxSpan)) {
                cost = length * BRIDGE_COST;
            } else {
                return Double.POSITIVE_INFINITY;
            }
        }
        // A bump or dip between the points costs the earthworks to smooth it
        final TerrainProbe.Column middle =
                probe.column((int) (x - move[0] * step / 2), (int) (z - move[1] * step / 2));
        final int hereLevel = level(here, fords);
        final int thereLevel = level(there, fords);
        if (middle.ground() != TerrainProbe.NONE && !middle.wet()) {
            final double bump = Math.abs(middle.ground() - (hereLevel + thereLevel) / 2.0);
            cost += length * EARTHWORK_COST * bump / step;
        }
        if (middle.wet()
                && !(fords && middle.depth() <= FORD_DEPTH)
                && !(maxSpan > 0 && (here.wet() || there.wet()))) {
            return Double.POSITIVE_INFINITY;
        }
        final double rise = Math.abs(thereLevel - hereLevel);
        final double grade = rise / length;
        if (grade <= maxGrade) {
            cost += length * CLIMB_COST * (grade / maxGrade);
        } else {
            // Switchbacks: the length the climb needs at the greatest grade, and their turns
            final double needed = rise / maxGrade;
            cost += length * CLIMB_COST + (needed - length) * SWITCHBACK_COST;
        }
        return cost;
    }

    /**
     * How far a tunnel runs from a point along a move: to the first point past a ridge that the
     * road reaches within its grade, where somewhere between the ground stands higher over the bed
     * than a cutting goes. Only where the first step climbs faster than the road may.
     *
     * @param probe Where the ground is.
     * @param here The ground at the point.
     * @param gx The point's x, in grid points.
     * @param gz The point's z, in grid points.
     * @param move The move.
     * @param step How far apart the grid's points are.
     * @param maxGrade The road's greatest grade.
     * @param from The start, {x, z}.
     * @param to The goal, {x, z}.
     * @param corridor Where the route may go.
     * @param blocked What it must keep out of.
     * @return How many moves long it is, or 0 if there is none.
     */
    private static int tunnel(
            TerrainProbe probe,
            TerrainProbe.Column here,
            long gx,
            long gz,
            int[] move,
            int step,
            double maxGrade,
            long[] from,
            long[] to,
            Area corridor,
            Obstacles blocked) {
        if (here.ground() == TerrainProbe.NONE || here.wet()) {
            return 0;
        }
        final double unit = Math.hypot(move[0], move[1]) * step;
        final int most = (int) (MAX_TUNNEL / unit);
        double deepest = 0;
        for (int k = 1; k <= most; ++k) {
            final long x = (gx + (long) move[0] * k) * step;
            final long z = (gz + (long) move[1] * k) * step;
            if (!allowed(x, z, from, to, corridor, blocked)) {
                return 0;
            }
            final TerrainProbe.Column there = probe.column((int) x, (int) z);
            if (there.ground() == TerrainProbe.NONE || there.wet()) {
                return 0;
            }
            final double rise = there.ground() - (double) here.ground();
            final double reach = maxGrade * unit * k;
            if (k == 1 && rise <= reach) {
                return 0;
            }
            if (Math.abs(rise) <= reach) {
                return deepest > Roads.CUT_LIMIT ? k : 0;
            }
            if (rise < -reach) {
                // Past the ridge and below where the road could come out
                return 0;
            }
            deepest = Math.max(deepest, rise - reach);
        }
        return 0;
    }

    /**
     * Walk a search's links back from the goal.
     *
     * @param cameFrom Each point's link to the point before it.
     * @param tunneled The points reached through a tunnel.
     * @param goal The goal's point.
     * @param from The exact start.
     * @param to The exact goal.
     * @param step How far apart the grid's points are.
     * @return The route's points, start first, with the exact ends.
     */
    private static List<long[]> path(
            Map<Long, Long> cameFrom,
            Set<Long> tunneled,
            long goal,
            long[] from,
            long[] to,
            int step) {
        final List<long[]> reversed = new ArrayList<>();
        reversed.add(new long[] {to[0], to[1], tunneled.contains(goal) ? THROUGH : 0});
        Long key = cameFrom.get(goal);
        while (key != null) {
            final Long before = cameFrom.get(key);
            if (before != null) {
                reversed.add(
                        new long[] {
                            unpackX(key) * step,
                            unpackZ(key) * step,
                            tunneled.contains(key) ? THROUGH : 0
                        });
            }
            key = before;
        }
        reversed.add(new long[] {from[0], from[1], 0});
        final List<long[]> points = new ArrayList<>(reversed.size());
        for (int i = reversed.size() - 1; i >= 0; --i) {
            points.add(reversed.get(i));
        }
        return points;
    }

    /**
     * The height a road crosses a column at: the ground, or over water a bridge's deck, high enough
     * above it for a boat.
     *
     * @param column The column.
     * @param fords Whether the road fords shallow water.
     * @return The height.
     */
    static int level(TerrainProbe.Column column, boolean fords) {
        if (!column.wet() || (fords && column.depth() <= FORD_DEPTH)) {
            return column.ground();
        }
        return column.ground() + column.depth() + BRIDGE_CLEARANCE;
    }

    /**
     * Whether water at a column can be bridged: along one of the four lines through it, dry ground
     * is near enough on both sides.
     *
     * @param probe Where the ground is.
     * @param x The column's x.
     * @param z The column's z.
     * @param step How far apart the grid's points are.
     * @param maxSpan The widest water bridged.
     * @return True if a bridge can cross it.
     */
    private static boolean bridgeable(TerrainProbe probe, long x, long z, int step, int maxSpan) {
        for (int[] line : LINES) {
            final double unit = Math.hypot(line[0], line[1]) * step;
            final int most = (int) (maxSpan / unit);
            final int ahead = dry(probe, x, z, line[0] * step, line[1] * step, most);
            if (ahead < 0) {
                continue;
            }
            final int behind = dry(probe, x, z, -line[0] * step, -line[1] * step, most - ahead);
            if (behind >= 0 && (ahead + behind) * unit <= maxSpan) {
                return true;
            }
        }
        return false;
    }

    /**
     * How many steps along a line from a column the first dry ground is.
     *
     * @param probe Where the ground is.
     * @param x The column's x.
     * @param z The column's z.
     * @param dx Each step's x.
     * @param dz Each step's z.
     * @param most The most steps to look.
     * @return The steps, or -1 if there is none that near.
     */
    private static int dry(TerrainProbe probe, long x, long z, int dx, int dz, int most) {
        for (int i = 1; i <= most; ++i) {
            final TerrainProbe.Column column = probe.column((int) (x + dx * i), (int) (z + dz * i));
            if (column.ground() != TerrainProbe.NONE && !column.wet()) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Whether a column is near either end, where a route leaves or reaches a settlement between its
     * houses.
     *
     * @param x The x.
     * @param z The z.
     * @param from The start.
     * @param to The goal.
     * @return True if near one.
     */
    private static boolean nearEnd(long x, long z, long[] from, long[] to) {
        return Math.hypot((double) x - from[0], (double) z - from[1]) <= END_CLEAR
                || Math.hypot((double) x - to[0], (double) z - to[1]) <= END_CLEAR;
    }

    /**
     * Whether a straight line between two columns passes through any of some boxes.
     *
     * @param areas The boxes.
     * @param x0 The first column's x.
     * @param z0 The first column's z.
     * @param x1 The second column's x.
     * @param z1 The second column's z.
     * @return True if it passes through one.
     */
    static boolean crossesAny(List<Area> areas, long x0, long z0, long x1, long z1) {
        for (int i = 0; i < areas.size(); ++i) {
            if (crosses(areas.get(i), x0, z0, x1, z1)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a straight line between two columns passes through a box, clipping it to the box's
     * sides in turn.
     *
     * @param area The box.
     * @param x0 The first column's x.
     * @param z0 The first column's z.
     * @param x1 The second column's x.
     * @param z1 The second column's z.
     * @return True if it does.
     */
    private static boolean crosses(Area area, long x0, long z0, long x1, long z1) {
        double low = 0;
        double high = 1;
        final double[] starts = {x0, z0};
        final double[] runs = {(double) x1 - x0, (double) z1 - z0};
        final double[] mins = {area.minX(), area.minZ()};
        final double[] maxes = {area.maxX(), area.maxZ()};
        for (int axis = 0; axis < 2; ++axis) {
            if (runs[axis] == 0) {
                if (starts[axis] < mins[axis] || starts[axis] > maxes[axis]) {
                    return false;
                }
                continue;
            }
            double enter = (mins[axis] - starts[axis]) / runs[axis];
            double leave = (maxes[axis] - starts[axis]) / runs[axis];
            if (enter > leave) {
                final double swap = enter;
                enter = leave;
                leave = swap;
            }
            low = Math.max(low, enter);
            high = Math.min(high, leave);
            if (low > high) {
                return false;
            }
        }
        return true;
    }

    /**
     * The distance between two grid points, in grid steps.
     *
     * @param ax The first's x.
     * @param az The first's z.
     * @param bx The second's x.
     * @param bz The second's z.
     * @return The distance.
     */
    private static double distance(long ax, long az, long bx, long bz) {
        return Math.hypot((double) ax - bx, (double) az - bz);
    }

    /**
     * Pack a grid point.
     *
     * @param x Its x.
     * @param z Its z.
     * @return The key.
     */
    private static long key(long x, long z) {
        return (z << Integer.SIZE) | (x & 0xffff_ffffL);
    }

    /**
     * A key's x.
     *
     * @param key The key.
     * @return The x.
     */
    private static long unpackX(long key) {
        return (int) key;
    }

    /**
     * A key's z.
     *
     * @param key The key.
     * @return The z.
     */
    private static long unpackZ(long key) {
        return key >> Integer.SIZE;
    }
}
