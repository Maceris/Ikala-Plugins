package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.World;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Lays settlements' lanes and door paths block by block. A lane with {@link LaneWorks} runs at an
 * even slope between its points: the ground is cut down or banked up to it, stairs lie where it
 * climbs, and stretches over water are decks. A path from a door looks for the shortest easy way to
 * its lane around whatever stands between them.
 */
final class LanePaver {

    /** Finds the ground, as {@link Structures} does. */
    @FunctionalInterface
    interface Ground {
        /**
         * The first open position over the ground in a column.
         *
         * @param x The column's x.
         * @param z The column's z.
         * @param from The highest position to look at.
         * @param to The lowest position to look at.
         * @return The height, {@link Structures#NO_GROUND} or {@link Structures#UNDER_WATER}.
         */
        long at(long x, long z, long from, long to);
    }

    /** Whether something is so of a column. */
    @FunctionalInterface
    interface Columns {
        /**
         * Test a column.
         *
         * @param x The column's x.
         * @param z The column's z.
         * @return True if so.
         */
        boolean test(long x, long z);
    }

    /** Where blocks go. */
    @FunctionalInterface
    interface Out {
        /**
         * Put a block somewhere.
         *
         * @param x The x.
         * @param y The y.
         * @param z The z.
         * @param block The block.
         */
        void add(long x, long y, long z, Block block);
    }

    /** The four ways to step, in quarter turns clockwise from north, as offsets in x and z. */
    private static final int[][] WAYS = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};

    /** The way of a block that doesn't climb. */
    private static final int LEVEL = -1;

    /** How far above a lane the ground is cleared under a bridge's railing or a bank, in blocks. */
    private static final int HEADROOM = 3;

    /** How many columns out of the box between a door and its lane a path may wander. */
    static final int BEND = 6;

    /** What a block's climb or fall costs a door path, in blocks walked. */
    private static final int CLIMB_COST = 2;

    /** The most columns a door path looks at. */
    private static final int MAX_LOOKS = 1024;

    /** Finds the ground. */
    private final Ground ground;

    /** Columns that belong to something else, such as a house or a square. */
    private final Columns taken;

    /** Where the blocks go. */
    private final Out out;

    /**
     * Set up a paver.
     *
     * @param ground Finds the ground.
     * @param taken Which columns belong to something else.
     * @param out Where the blocks go.
     */
    LanePaver(@NonNull Ground ground, @NonNull Columns taken, @NonNull Out out) {
        this.ground = ground;
        this.taken = taken;
        this.out = out;
    }

    /**
     * How far a step one of the four ways goes east.
     *
     * @param way The way, in quarter turns clockwise from north.
     * @return 1 for east, -1 for west, or 0.
     */
    static int wayX(int way) {
        return WAYS[way][0];
    }

    /**
     * How far a step one of the four ways goes south.
     *
     * @param way The way, in quarter turns clockwise from north.
     * @return 1 for south, -1 for north, or 0.
     */
    static int wayZ(int way) {
        return WAYS[way][1];
    }

    /**
     * Whether a column is on any of some lanes, as they are laid.
     *
     * @param lanes The lanes, walked through their points.
     * @param x The column's x.
     * @param z The column's z.
     * @return True if so.
     */
    static boolean onAny(@NonNull List<Structures.Lane> lanes, long x, long z) {
        for (Structures.Lane lane : lanes) {
            final int low = -(lane.width() - 1) / 2;
            for (int i = 0; i + 1 < lane.xs().length; ++i) {
                final long dx = lane.xs()[i + 1] - lane.xs()[i];
                final long dz = lane.zs()[i + 1] - lane.zs()[i];
                final boolean alongX = Math.abs(dx) >= Math.abs(dz);
                final long length = alongX ? dx : dz;
                final long along = alongX ? x - lane.xs()[i] : z - lane.zs()[i];
                if (length == 0 || along * length < 0 || Math.abs(along) > Math.abs(length)) {
                    continue;
                }
                final double t = (double) along / length;
                final long side =
                        alongX
                                ? z - lane.zs()[i] - Math.round(dz * t)
                                : x - lane.xs()[i] - Math.round(dx * t);
                if (side >= low && side < low + lane.width()) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * One step along the middle of a lane.
     *
     * @param x Its x.
     * @param z Its z.
     * @param bed Where a walker stands.
     * @param way The way the lane goes, from {@link #WAYS}.
     * @param deck Whether it is on a bridge.
     */
    private record Step(long x, long z, long bed, int way, boolean deck) {}

    /**
     * Lay a lane at an even slope between its points.
     *
     * @param lane The lane, which has works.
     */
    void lay(@NonNull Structures.Lane lane) {
        final LaneWorks works = lane.works();
        final List<Step> steps = steps(lane);
        final Set<List<Long>> done = new HashSet<>();
        for (int n = 0; n < steps.size(); ++n) {
            final Step step = steps.get(n);
            // At a corner the next step is already on the next segment, going its way
            final Step next = n + 1 < steps.size() ? steps.get(n + 1) : step;
            final int climb =
                    climb(
                            step.bed(),
                            next.bed(),
                            next.way(),
                            n > 0 ? steps.get(n - 1).bed() : step.bed(),
                            (step.way() + 2) % WAYS.length);
            final int low = -(lane.width() - 1) / 2;
            final int extra = step.deck() && works.railing() != null ? 1 : 0;
            for (int side = low - extra; side < low + lane.width() + extra; ++side) {
                final boolean alongX = step.way() % 2 == 1;
                final long x = alongX ? step.x() : step.x() + side;
                final long z = alongX ? step.z() + side : step.z();
                if (taken.test(x, z) || !done.add(List.of(x, z))) {
                    continue;
                }
                if (step.deck()) {
                    final boolean edge = side < low || side >= low + lane.width();
                    layDeck(works, x, z, step.bed(), edge ? step.way() : LEVEL, climb);
                } else {
                    layColumn(works, lane.block(), x, z, step.bed(), climb);
                }
            }
        }
    }

    /**
     * Every step along a lane's middle, its bed rising evenly between its points.
     *
     * @param lane The lane.
     * @return The steps, in order.
     */
    private static List<Step> steps(Structures.Lane lane) {
        final List<Step> out = new ArrayList<>();
        for (int i = 0; i + 1 < lane.xs().length; ++i) {
            final long dx = lane.xs()[i + 1] - lane.xs()[i];
            final long dz = lane.zs()[i + 1] - lane.zs()[i];
            final long dy = lane.ys()[i + 1] - lane.ys()[i];
            final long count = Math.max(Math.abs(dx), Math.abs(dz));
            final int way = Math.abs(dx) >= Math.abs(dz) ? (dx >= 0 ? 1 : 3) : (dz >= 0 ? 2 : 0);
            // Each segment after the first starts where the last ended
            for (long step = i == 0 ? 0 : 1; step <= count; ++step) {
                final double t = count == 0 ? 0 : (double) step / count;
                out.add(
                        new Step(
                                lane.xs()[i] + Math.round(dx * t),
                                lane.zs()[i] + Math.round(dz * t),
                                lane.ys()[i] + Math.round(dy * t),
                                way,
                                lane.decks()[i + 1]));
            }
        }
        return out;
    }

    /**
     * Which way the stairs on a step rise.
     *
     * @param bed The step's bed.
     * @param next The next step's bed.
     * @param nextWay The way to the next step.
     * @param last The last step's bed.
     * @param lastWay The way to the last step.
     * @return The way, or {@link #LEVEL} for no stairs.
     */
    private static int climb(long bed, long next, int nextWay, long last, int lastWay) {
        if (next == bed + 1) {
            return nextWay;
        }
        return last == bed + 1 ? lastWay : LEVEL;
    }

    /**
     * Lay one column of a bridge.
     *
     * @param works What it is made of.
     * @param x The column's x.
     * @param z The column's z.
     * @param bed Where a walker stands.
     * @param edge The way the lane goes, on the bridge's edges, or {@link #LEVEL} between them.
     * @param climb The way its stairs rise, or {@link #LEVEL}.
     */
    private void layDeck(LaneWorks works, long x, long z, long bed, int edge, int climb) {
        out.add(x, bed - 1, z, works.deck());
        for (long y = bed; y < bed + HEADROOM; ++y) {
            out.add(x, y, z, World.AIR);
        }
        if (edge != LEVEL) {
            out.add(x, bed, z, railing(works.railing(), edge));
        } else if (climb != LEVEL && works.steps() != null) {
            out.add(x, bed, z, turned(works.steps(), climb));
        }
    }

    /**
     * A railing's block running along a lane, joined to the ones before and after it if it is a
     * fence.
     *
     * @param railing The block.
     * @param way The way the lane goes.
     * @return The block, joined.
     */
    private static Block railing(Block railing, int way) {
        final boolean alongX = way % 2 == 1;
        Block out = Buildings.withState(railing, alongX ? "east" : "north", "true");
        out = Buildings.withState(out, alongX ? "west" : "south", "true");
        return out;
    }

    /**
     * Lay one column of a lane or path at its bed: ground above it cut away, a gap under it filled,
     * and stairs on it where it climbs. A column whose ground is too far from the bed is left out.
     *
     * @param works What it is built with.
     * @param block The lane's block.
     * @param x The column's x.
     * @param z The column's z.
     * @param bed Where a walker stands.
     * @param climb The way its stairs rise, or {@link #LEVEL}.
     */
    private void layColumn(LaneWorks works, Block block, long x, long z, long bed, int climb) {
        final int reach = works.maxCut() + 1;
        final long here = ground.at(x, z, bed + reach, bed - reach);
        if (here == Structures.NO_GROUND || here == Structures.UNDER_WATER) {
            return;
        }
        for (long y = here; y < bed - 1; ++y) {
            out.add(x, y, z, works.fill());
        }
        for (long y = bed; y < here; ++y) {
            out.add(x, y, z, World.AIR);
        }
        out.add(x, bed - 1, z, block);
        if (climb != LEVEL && works.steps() != null) {
            out.add(x, bed, z, turned(works.steps(), climb));
        }
    }

    /**
     * Stairs written rising to the north, turned to rise another way.
     *
     * @param steps The stairs.
     * @param way The way.
     * @return The block, turned.
     */
    private static Block turned(Block steps, int way) {
        return way == 0 ? steps : Template.turnBlock(steps, way);
    }

    /**
     * Where a door path starts and what it looks for.
     *
     * @param x The first column outside the door's piece, in front of the door: x.
     * @param z The first column: z.
     * @param level Where a walker stands in front of the piece.
     * @param end The point it goes to: x, z and where a walker stands there.
     * @param slack How far above and below its ends the ground may be.
     */
    record Errand(long x, long z, long level, long @NonNull [] end, int slack) {}

    /**
     * Lay a path from a door by the shortest easy way, around whatever stands between.
     *
     * @param lane The path, whose works may be null to follow the ground without steps.
     * @param errand Where it goes from and to.
     * @param arrived Whether a column is where the path was going, such as its lane.
     * @return False if there is no way, with nothing laid.
     */
    boolean layPath(
            @NonNull Structures.Lane lane, @NonNull Errand errand, @NonNull Columns arrived) {
        if (arrived.test(errand.x(), errand.z())) {
            return true;
        }
        final List<long[]> way = way(errand, arrived);
        if (way.isEmpty()) {
            return false;
        }
        final LaneWorks works = lane.works();
        final int n = way.size();
        if (works != null) {
            // Hold it to a block's climb a step from both ends, as far as its length allows
            for (int i = 0; i < n; ++i) {
                final long[] at = way.get(i);
                at[2] = Math.clamp(at[2], errand.level() - i - 1, errand.level() + i + 1);
                at[2] = Math.clamp(at[2], errand.end()[2] - (n - i), errand.end()[2] + (n - i));
            }
        }
        final Set<List<Long>> done = new HashSet<>();
        for (int i = 0; i < n; ++i) {
            final long[] at = way.get(i);
            final long[] next = i + 1 < n ? way.get(i + 1) : errand.end();
            final long[] last =
                    i > 0 ? way.get(i - 1) : new long[] {errand.x(), errand.z(), errand.level()};
            final int on = i + 1 < n ? towards(at, next) : i > 0 ? towards(last, at) : LEVEL;
            final int back = i > 0 ? towards(at, last) : LEVEL;
            final int ahead = on == LEVEL ? towards(at, errand.end()) : on;
            final int climb =
                    climb(
                            at[2],
                            next[2],
                            ahead,
                            last[2],
                            back == LEVEL ? (ahead + 2) % WAYS.length : back);
            for (int w = 0; w < lane.width(); ++w) {
                final int side = w - (lane.width() - 1) / 2;
                final long x = ahead % 2 == 1 ? at[0] : at[0] + side;
                final long z = ahead % 2 == 1 ? at[1] + side : at[1];
                if (taken.test(x, z) || arrived.test(x, z) || !done.add(List.of(x, z))) {
                    continue;
                }
                if (works != null) {
                    layColumn(works, lane.block(), x, z, at[2], climb);
                    continue;
                }
                final long here = ground.at(x, z, at[2] + errand.slack(), at[2] - errand.slack());
                if (here != Structures.NO_GROUND && here != Structures.UNDER_WATER) {
                    out.add(x, here - 1, z, lane.block());
                }
            }
        }
        return true;
    }

    /**
     * The main way from one column to another.
     *
     * @param from The first column.
     * @param to The other.
     * @return The way.
     */
    private static int towards(long[] from, long[] to) {
        final long dx = to[0] - from[0];
        final long dz = to[1] - from[1];
        if (Math.abs(dx) >= Math.abs(dz)) {
            return dx >= 0 ? 1 : 3;
        }
        return dz >= 0 ? 2 : 0;
    }

    /**
     * A column a door path has reached.
     *
     * @param x Its x.
     * @param z Its z.
     * @param height The ground's height there.
     * @param cost What it took to get there.
     * @param guess The cost and the distance left.
     * @param order When it was found, which settles ties.
     */
    private record Reached(long x, long z, long height, int cost, long guess, int order) {}

    /**
     * Find the shortest easy way over the ground: climbing costs more, and other pieces, water and
     * drops too deep to step are gone around.
     *
     * @param errand Where it goes from and to.
     * @param arrived Whether a column is where the path was going.
     * @return Each column's x, z and height, without the one it arrives at; empty for no way.
     */
    private List<long[]> way(Errand errand, Columns arrived) {
        final long[] end = errand.end();
        final long minX = Math.min(errand.x(), end[0]) - BEND;
        final long maxX = Math.max(errand.x(), end[0]) + BEND;
        final long minZ = Math.min(errand.z(), end[1]) - BEND;
        final long maxZ = Math.max(errand.z(), end[1]) + BEND;
        final long top = Math.max(errand.level(), end[2]) + errand.slack();
        final long bottom = Math.min(errand.level(), end[2]) - errand.slack();
        final PriorityQueue<Reached> queue =
                new PriorityQueue<>(
                        Comparator.comparingLong(Reached::guess).thenComparingInt(Reached::order));
        final Map<List<Long>, Integer> costs = new HashMap<>();
        final Map<List<Long>, Reached> before = new HashMap<>();
        final long first = ground.at(errand.x(), errand.z(), top, bottom);
        if (taken.test(errand.x(), errand.z())
                || first == Structures.NO_GROUND
                || first == Structures.UNDER_WATER) {
            return List.of();
        }
        int order = 0;
        queue.add(new Reached(errand.x(), errand.z(), first, 0, 0, order++));
        costs.put(List.of(errand.x(), errand.z()), 0);
        int looks = 0;
        while (!queue.isEmpty() && looks++ < MAX_LOOKS) {
            final Reached at = queue.poll();
            if (at.cost() > costs.get(List.of(at.x(), at.z()))) {
                continue;
            }
            for (int[] way : WAYS) {
                final long x = at.x() + way[0];
                final long z = at.z() + way[1];
                if (arrived.test(x, z)) {
                    return trace(at, before);
                }
                if (x < minX || x > maxX || z < minZ || z > maxZ || taken.test(x, z)) {
                    continue;
                }
                final long here = ground.at(x, z, top, bottom);
                if (here == Structures.NO_GROUND || here == Structures.UNDER_WATER) {
                    continue;
                }
                final int cost = at.cost() + 1 + CLIMB_COST * (int) Math.abs(here - at.height());
                final List<Long> key = List.of(x, z);
                if (cost >= costs.getOrDefault(key, Integer.MAX_VALUE)) {
                    continue;
                }
                costs.put(key, cost);
                before.put(key, at);
                final long left = Math.abs(end[0] - x) + Math.abs(end[1] - z);
                queue.add(new Reached(x, z, here, cost, cost + left, order++));
            }
        }
        return List.of();
    }

    /**
     * Follow a way back to where it started.
     *
     * @param last Its last column.
     * @param before Each column's one before.
     * @return The columns, first to last.
     */
    private static List<long[]> trace(Reached last, Map<List<Long>, Reached> before) {
        final List<long[]> out = new ArrayList<>();
        Reached at = last;
        while (at != null) {
            out.add(new long[] {at.x(), at.z(), at.height()});
            at = before.get(List.of(at.x(), at.z()));
        }
        Collections.reverse(out);
        return out;
    }
}
