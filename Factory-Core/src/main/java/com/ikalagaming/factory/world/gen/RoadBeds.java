package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.World;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Works out a road's route and bed: the way {@link RoadRouter} finds, smoothed, folded into
 * switchbacks where it climbs too fast, with heights held to its grade, bridges and tunnels. See
 * {@link Roads}.
 */
final class RoadBeds {

    /** How many passes of smoothing the route's points get. */
    private static final int SMOOTH_PASSES = 3;

    /** How far along the bed its height is averaged over each way, in points. */
    private static final int BED_SMOOTH = 12;

    /** How far along the bed it blends to a lane's height at each end, in points. */
    private static final int END_BLEND = 24;

    /** How much room a switchback's turn needs past the road's width, in blocks. */
    private static final double TURN_ROOM = 8;

    /** The farthest a switchback's turn swings out from the straight line up a climb, in blocks. */
    private static final double MAX_SWING = 40;

    /**
     * How much longer than the straight line a steep stretch may need to be before it gets
     * switchbacks, as a part: shorter than that, the bed's grade is made up by cutting and filling.
     */
    private static final double SWITCHBACK_SLACK = 1.15;

    /**
     * How much longer switchbacks are than their climb needs at the greatest grade, so the bed can
     * follow the ground rather than climb at the greatest grade all the way, and its turns, which
     * cut corners, don't leave it short.
     */
    private static final double LEG_SLACK = 1.1;

    /** How far each way from a switchback's turn the ground is probed for the slope, in blocks. */
    private static final int SLOPE_PROBE = 8;

    /**
     * How much the ground must rise across twice {@link #SLOPE_PROBE} for a turn to follow the
     * slope rather than swing straight out from the route, in blocks.
     */
    private static final double FLAT_RISE = 2;

    /**
     * How far along a road its steepest grade is measured over, in blocks: long enough that
     * rounding the bed to whole blocks hardly shows.
     */
    static final int GRADE_SPAN = 64;

    /**
     * How many samples per block of a stretch of the road's spline are taken to space its points.
     */
    private static final int SPLINE_MEASURE = 4;

    /**
     * How closely the level way across a slope must line up with the way straight out from the
     * route for a switchback's turn to follow it, as the cosine of the angle between them.
     */
    private static final double LEVEL_ACROSS = 0.5;

    /**
     * The most points between two runs of a tunnel that are tunnel too, so a dip in a ridge doesn't
     * open a skylight.
     */
    static final int TUNNEL_JOIN = 16;

    /** The fewest points a tunnel runs; shorter runs stay cuttings. */
    static final int TUNNEL_MIN = 8;

    /** How many bed points past water or a high bed a bridge reaches. */
    private static final int BRIDGE_EXTRA = 3;

    /** How many of the bed's points share one footprint box. */
    private static final int FOOTPRINT_POINTS = 8;

    /** How wide the tiles are that a route's obstacles are found in, in blocks. */
    private static final int OBSTACLE_TILE = 64;

    /** How many swings a switchback's turn tries, shorter each time, before keeping the first. */
    private static final int SWING_TRIES = 4;

    /** How many times a road is routed at most, keeping further off the pieces it ran into. */
    private static final int KEEPOUT_TRIES = 4;

    /** How much further off a piece a road ran into is kept on each try, in blocks. */
    private static final int KEEPOUT_WIDEN = 8;

    /** The kinds of road, in order. */
    private final List<RoadKind> kinds;

    /** Which settlements are joined. */
    private final RoadLinks links;

    /** The structures layer, which places the sites. */
    private final Structures structures;

    /** Where the ground is, roughly. */
    private final TerrainProbe probe;

    /**
     * Set up for some kinds of road.
     *
     * @param kinds The kinds of road, in order.
     * @param links Which settlements they join.
     * @param structures The structures layer, whose pieces the roads keep out of.
     * @param probe Where the ground is, roughly.
     */
    RoadBeds(
            @NonNull List<RoadKind> kinds,
            @NonNull RoadLinks links,
            @NonNull Structures structures,
            @NonNull TerrainProbe probe) {
        this.kinds = kinds;
        this.links = links;
        this.structures = structures;
        this.probe = probe;
    }

    /**
     * Work out a road's route and bed.
     *
     * @param key The road.
     * @return The route.
     */
    Roads.Route route(Roads.RoadKey key) {
        final Roads.Site a = links.end(key, false);
        final Roads.Site b = links.end(key, true);
        if (a == null || b == null) {
            return Roads.Route.none(key, 0, 0, "an end holds no settlement");
        }
        final double straight = RoadLinks.distance(a, b);
        if (!links.joins(key.kind(), a, b)) {
            return Roads.Route.none(key, straight, 0, "the kind doesn't join them");
        }
        final RoadKind kind = kinds.get(key.kind());
        final long[] from = a.endToward(b.x(), b.z());
        final long[] to = b.endToward(a.x(), a.z());
        final long margin = RoadLinks.margin(straight);
        final Footprint corridor =
                Footprint.area(
                        Math.min(from[0], to[0]) - margin,
                        Math.min(from[2], to[2]) - margin,
                        Math.max(from[0], to[0]) + margin,
                        Math.max(from[2], to[2]) + margin);
        // Where the bed, smoothed and swung into switchbacks, still runs into a piece, that piece
        // is kept further off and the road routed again
        final Keepout keepout = new Keepout(kind);
        int visits = 0;
        for (int attempt = 1; ; ++attempt) {
            final RoadRouter.Result found =
                    new RoadRouter(
                                    probe,
                                    new long[] {from[0], from[2]},
                                    new long[] {to[0], to[2]},
                                    corridor,
                                    keepout,
                                    kind.maxGrade(),
                                    fords(kind),
                                    kind.bridge() == null ? 0 : kind.bridge().maxSpan())
                            .route();
            visits += found.visits();
            if (found.points() == null) {
                return Roads.Route.none(key, straight, visits, found.reason());
            }
            final Roads.Route route =
                    bed(key, kind, found.points(), from[1], to[1], straight, visits, keepout);
            if (attempt == KEEPOUT_TRIES || keepout.avoid(route, attempt * KEEPOUT_WIDEN) == 0) {
                return route;
            }
        }
    }

    /**
     * Whether a kind of road fords shallow water rather than bridging it.
     *
     * @param kind The kind.
     * @return True if it fords.
     */
    private static boolean fords(RoadKind kind) {
        return kind.width() <= RoadRouter.FORD_WIDTH;
    }

    /**
     * What a route keeps out of: the pieces of every structure, its own two settlements' houses
     * among them, each widened by {@link Roads#HOUSE_CLEAR} and half the road's width; and the
     * pieces an earlier try ran into, widened further. Pieces are found lazily, a tile at a time,
     * so only the cells near where the search looks are fitted. Used by one routing thread.
     */
    private final class Keepout implements RoadRouter.Obstacles {

        /** How far every piece is widened, in blocks. */
        private final int clear;

        /** Half the road's width. */
        private final double half;

        /** The pieces that reach each tile and its margin, by packed tile column. */
        private final Map<Long, List<Footprint>> tiles = new HashMap<>();

        /** The pieces an earlier try ran into, widened further. */
        private final List<Footprint> avoided = new ArrayList<>();

        /** The pieces already in {@link #avoided}. */
        private final Set<Footprint> known = new HashSet<>();

        /**
         * Keep a kind of road out of the structures.
         *
         * @param kind The road's kind.
         */
        Keepout(RoadKind kind) {
            half = kind.width() / 2.0;
            clear = Roads.HOUSE_CLEAR + (int) Math.ceil(half);
        }

        @Override
        public boolean crosses(long x0, long z0, long x1, long z1) {
            if (RoadRouter.crossesAny(avoided, x0, z0, x1, z1)) {
                return true;
            }
            final long lowX = Math.floorDiv(Math.min(x0, x1), OBSTACLE_TILE);
            final long highX = Math.floorDiv(Math.max(x0, x1), OBSTACLE_TILE);
            final long lowZ = Math.floorDiv(Math.min(z0, z1), OBSTACLE_TILE);
            final long highZ = Math.floorDiv(Math.max(z0, z1), OBSTACLE_TILE);
            for (long tz = lowZ; tz <= highZ; ++tz) {
                for (long tx = lowX; tx <= highX; ++tx) {
                    for (Footprint piece : tile(tx, tz)) {
                        if (RoadRouter.crosses(piece.widened(clear), x0, z0, x1, z1)) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }

        /**
         * The pieces that reach a tile, or come within the widening of it.
         *
         * @param tx The tile's x, in tiles.
         * @param tz The tile's z, in tiles.
         * @return The pieces.
         */
        private List<Footprint> tile(long tx, long tz) {
            return tiles.computeIfAbsent(
                    Roads.column(tx, tz),
                    t -> {
                        final long x = tx * OBSTACLE_TILE;
                        final long z = tz * OBSTACLE_TILE;
                        return structures.pieceBounds(
                                new Footprint(
                                        x - clear,
                                        0,
                                        z - clear,
                                        x + OBSTACLE_TILE - 1 + clear,
                                        0,
                                        z + OBSTACLE_TILE - 1 + clear));
                    });
        }

        /**
         * Find the pieces a bed runs into away from its ends, and keep later tries further off
         * them.
         *
         * @param route The road.
         * @param widen How far past the usual widening to keep off them, in blocks.
         * @return How many pieces were newly found.
         */
        int avoid(Roads.Route route, int widen) {
            final int n = route.xs().length;
            final double[] xs = route.xs();
            final double[] zs = route.zs();
            int found = 0;
            for (int i = 0; i < n; ++i) {
                if (Math.hypot(xs[i] - xs[0], zs[i] - zs[0]) <= RoadRouter.END_CLEAR
                        || Math.hypot(xs[i] - xs[n - 1], zs[i] - zs[n - 1])
                                <= RoadRouter.END_CLEAR) {
                    continue;
                }
                final long x = Math.round(xs[i]);
                final long z = Math.round(zs[i]);
                for (Footprint piece :
                        tile(Math.floorDiv(x, OBSTACLE_TILE), Math.floorDiv(z, OBSTACLE_TILE))) {
                    final double dx =
                            Math.max(0, Math.max(piece.minX() - xs[i], xs[i] - piece.maxX()));
                    final double dz =
                            Math.max(0, Math.max(piece.minZ() - zs[i], zs[i] - piece.maxZ()));
                    if (Math.hypot(dx, dz) <= half && known.add(piece)) {
                        final int far = clear + widen;
                        avoided.add(piece.widened(far));
                        ++found;
                    }
                }
            }
            return found;
        }
    }

    /**
     * Turn a route's points into its bed: a smooth line a block apart, and the height along it.
     *
     * @param key The road.
     * @param kind Its kind.
     * @param points The route's points, {x, z}.
     * @param fromY The lane's height at its start.
     * @param toY The lane's height at its end.
     * @param straight How far apart its ends are.
     * @param visits How many points its search looked at.
     * @param blocked What its switchbacks' turns keep out of.
     * @return The route.
     */
    private Roads.Route bed(
            Roads.RoadKey key,
            RoadKind kind,
            List<long[]> points,
            long fromY,
            long toY,
            double straight,
            int visits,
            RoadRouter.Obstacles blocked) {
        // Smooth the grid's corners, keeping the ends and the tunnels' ends
        final int count = points.size();
        double[] px = new double[count];
        double[] pz = new double[count];
        final boolean[] kept = new boolean[count];
        for (int i = 0; i < count; ++i) {
            px[i] = points.get(i)[0];
            pz[i] = points.get(i)[1];
            if (through(points.get(i))) {
                kept[i] = true;
                kept[i - 1] = true;
            }
        }
        for (int pass = 0; pass < SMOOTH_PASSES; ++pass) {
            final double[] nx = px.clone();
            final double[] nz = pz.clone();
            for (int i = 1; i < count - 1; ++i) {
                if (kept[i]) {
                    continue;
                }
                nx[i] = (px[i - 1] + 2 * px[i] + px[i + 1]) / 4;
                nz[i] = (pz[i - 1] + 2 * pz[i] + pz[i + 1]) / 4;
            }
            px = nx;
            pz = nz;
        }
        // Switchbacks whose legs would run under the ground are left out: the road goes straight
        // through instead
        final Set<Integer> unfolded = new HashSet<>();
        Shape shape = shape(kind, px, pz, fromY, toY, unfolded, blocked);
        while (!unfolded.containsAll(shape.buried())) {
            unfolded.addAll(shape.buried());
            shape = shape(kind, px, pz, fromY, toY, unfolded, blocked);
        }
        final int n = shape.xs().length;
        final double[] xs = shape.xs();
        final double[] zs = shape.zs();
        final int[] beds = shape.beds();
        final double[] ground = shape.ground();
        final int[] grounds = shape.grounds();
        final boolean[] bridges = shape.bridges();
        final boolean[] tunnels = shape.tunnels();
        int deepest = 0;
        int outside = 0;
        for (int i = 0; i < n; ++i) {
            final int off = (int) Math.round(beds[i] - ground[i]);
            if (bridges[i] || tunnels[i]) {
                continue;
            }
            deepest = Math.max(deepest, Math.abs(off));
            if (off > Roads.FILL_LIMIT || -off > Roads.CUT_LIMIT) {
                ++outside;
            }
            grounds[i] = (int) Math.round(ground[i]);
        }
        return finish(
                key, kind, xs, zs, beds, grounds, bridges, tunnels, straight, visits, deepest,
                outside);
    }

    /**
     * The folded run a corner belongs to.
     *
     * @param corner The corner, {x, z} or {x, z, run}.
     * @return The run's first point, or -1.
     */
    private static int fold(double[] corner) {
        return corner.length > 2 ? (int) corner[2] : -1;
    }

    /**
     * Whether the search reached a point of a route through a tunnel from the point before it.
     *
     * @param point The point, {x, z, through}.
     * @return True if a tunnel leads to it.
     */
    private static boolean through(long[] point) {
        return point.length > 2 && point[2] == RoadRouter.THROUGH;
    }

    /**
     * Which points of a bed are in a tunnel: those deeper under the ground than a cutting goes,
     * with short gaps between them closed and short runs of them left as cuttings.
     *
     * @param beds Each point's bed.
     * @param ground The ground at each point.
     * @param bridges Whether each point is on a bridge.
     * @return Whether each point is in a tunnel.
     */
    static boolean[] tunnels(int[] beds, double[] ground, boolean[] bridges) {
        final int n = beds.length;
        final boolean[] out = new boolean[n];
        for (int i = 0; i < n; ++i) {
            out[i] = !bridges[i] && ground[i] - beds[i] > Roads.CUT_LIMIT;
        }
        // Close short gaps between runs, where nothing is bridged
        int last = -1;
        for (int i = 0; i < n; ++i) {
            if (!out[i]) {
                continue;
            }
            if (last >= 0 && i - last - 1 < TUNNEL_JOIN) {
                boolean dry = true;
                for (int j = last + 1; j < i; ++j) {
                    dry &= !bridges[j];
                }
                for (int j = last + 1; dry && j < i; ++j) {
                    out[j] = true;
                }
            }
            last = i;
        }
        // Leave short runs as cuttings
        int start = -1;
        for (int i = 0; i <= n; ++i) {
            final boolean in = i < n && out[i];
            if (in && start < 0) {
                start = i;
            } else if (!in && start >= 0) {
                if (i - start < TUNNEL_MIN) {
                    for (int j = start; j < i; ++j) {
                        out[j] = false;
                    }
                }
                start = -1;
            }
        }
        return out;
    }

    /**
     * Hold heights along a line to a grade, from its start: each no more than the grade above or
     * below the one before.
     *
     * @param heights The heights, changed in place.
     * @param xs Each point's x.
     * @param zs Each point's z.
     * @param grade The greatest grade.
     */
    private static void clampForward(double[] heights, double[] xs, double[] zs, double grade) {
        for (int i = 1; i < heights.length; ++i) {
            final double run = Math.hypot(xs[i] - xs[i - 1], zs[i] - zs[i - 1]);
            heights[i] =
                    Math.clamp(
                            heights[i], heights[i - 1] - grade * run, heights[i - 1] + grade * run);
        }
    }

    /**
     * Hold heights along a line to a grade, from its end.
     *
     * @param heights The heights, changed in place.
     * @param xs Each point's x.
     * @param zs Each point's z.
     * @param grade The greatest grade.
     */
    private static void clampBack(double[] heights, double[] xs, double[] zs, double grade) {
        for (int i = heights.length - 2; i >= 0; --i) {
            final double run = Math.hypot(xs[i + 1] - xs[i], zs[i + 1] - zs[i]);
            heights[i] =
                    Math.clamp(
                            heights[i], heights[i + 1] - grade * run, heights[i + 1] + grade * run);
        }
    }

    /**
     * A road's bed along its corners.
     *
     * @param xs Each point's x, a block apart along it.
     * @param zs Each point's z.
     * @param beds Each point's bed.
     * @param ground The height the road crosses each point at by the probe, ground or water.
     * @param grounds The ground's height at each point, by the probe.
     * @param bridges Whether each point is on a bridge.
     * @param tunnels Whether each point is in a tunnel.
     * @param buried The folded runs, by their first point, with a leg or turn in a tunnel.
     */
    private record Shape(
            double[] xs,
            double[] zs,
            int[] beds,
            double[] ground,
            int[] grounds,
            boolean[] bridges,
            boolean[] tunnels,
            Set<Integer> buried) {}

    /**
     * Lay a road's bed along its smoothed points: switchbacks where it climbs too fast, a spline
     * through the corners a block apart, the ground under it averaged and held to its grade, and
     * its bridges and tunnels.
     *
     * @param kind The road's kind.
     * @param px The smoothed points' x.
     * @param pz The smoothed points' z.
     * @param fromY The start's height.
     * @param toY The goal's height.
     * @param unfolded The steep runs, by their first point, to go straight up rather than fold.
     * @param blocked What the switchbacks' turns keep out of.
     * @return The bed.
     */
    private Shape shape(
            RoadKind kind,
            double[] px,
            double[] pz,
            long fromY,
            long toY,
            Set<Integer> unfolded,
            RoadRouter.Obstacles blocked) {
        final List<double[]> corners = switchbacks(px, pz, kind, unfolded, blocked);
        final int cornerCount = corners.size();
        final double[] cx = new double[cornerCount];
        final double[] cz = new double[cornerCount];
        for (int i = 0; i < cornerCount; ++i) {
            cx[i] = corners.get(i)[0];
            cz[i] = corners.get(i)[1];
        }
        // A spline through them, a block apart
        final List<double[]> line = new ArrayList<>();
        final List<Integer> segments = new ArrayList<>();
        for (int i = 0; i < cornerCount - 1; ++i) {
            final int before = Math.max(0, i - 1);
            final int after = Math.min(cornerCount - 1, i + 2);
            // Points a block or less apart along the curve itself, which bulges past the straight
            // line at tight turns and doesn't move evenly with its parameter
            final double chord = Math.hypot(cx[i + 1] - cx[i], cz[i + 1] - cz[i]);
            final int samples = Math.max(1, (int) Math.ceil(chord) * SPLINE_MEASURE);
            final double[] sx = new double[samples + 1];
            final double[] sz = new double[samples + 1];
            final double[] at = new double[samples + 1];
            for (int t = 0; t <= samples; ++t) {
                final double u = (double) t / samples;
                sx[t] = spline(cx[before], cx[i], cx[i + 1], cx[after], u);
                sz[t] = spline(cz[before], cz[i], cz[i + 1], cz[after], u);
                if (t > 0) {
                    at[t] = at[t - 1] + Math.hypot(sx[t] - sx[t - 1], sz[t] - sz[t - 1]);
                }
            }
            final int steps = Math.max(1, (int) Math.ceil(at[samples]));
            int sample = 1;
            for (int t = 0; t < steps; ++t) {
                final double target = at[samples] * t / steps;
                while (sample < samples && at[sample] < target) {
                    ++sample;
                }
                final double piece = at[sample] - at[sample - 1];
                final double f =
                        piece > 0 ? Math.clamp((target - at[sample - 1]) / piece, 0, 1) : 0;
                line.add(
                        new double[] {
                            sx[sample - 1] + (sx[sample] - sx[sample - 1]) * f,
                            sz[sample - 1] + (sz[sample] - sz[sample - 1]) * f
                        });
                segments.add(i);
            }
        }
        line.add(new double[] {cx[cornerCount - 1], cz[cornerCount - 1]});
        segments.add(cornerCount - 1);
        final int n = line.size();
        final double[] xs = new double[n];
        final double[] zs = new double[n];
        final double[] ground = new double[n];
        final int[] grounds = new int[n];
        final boolean[] wet = new boolean[n];
        final boolean fords = fords(kind);
        for (int i = 0; i < n; ++i) {
            xs[i] = line.get(i)[0];
            zs[i] = line.get(i)[1];
            final TerrainProbe.Column column =
                    probe.column((int) Math.round(xs[i]), (int) Math.round(zs[i]));
            if (column.ground() == TerrainProbe.NONE) {
                ground[i] = Double.NaN;
                grounds[i] = Integer.MIN_VALUE;
                continue;
            }
            // Over water a bridge stands high enough for a boat
            ground[i] = RoadRouter.level(column, fords);
            grounds[i] = column.ground();
            wet[i] = ground[i] != column.ground();
        }
        fillGaps(ground, fromY, toY);
        // Average the ground along it, then blend to the lanes' heights at the ends
        final double[] smooth = new double[n];
        double sum = 0;
        int window = 0;
        for (int i = 0; i < n; ++i) {
            while (window < n && window <= i + BED_SMOOTH) {
                sum += ground[window++];
            }
            final int low = i - BED_SMOOTH - 1;
            if (low >= 0) {
                sum -= ground[low];
            }
            smooth[i] = sum / (window - Math.max(0, low + 1));
        }
        final double[] heights = new double[n];
        for (int i = 0; i < n; ++i) {
            double height = smooth[i];
            if (i < END_BLEND) {
                height = fromY + (height - fromY) * i / END_BLEND;
            }
            if (n - 1 - i < END_BLEND) {
                height = toY + (height - toY) * (n - 1 - i) / END_BLEND;
            }
            heights[i] = height;
        }
        // Held to the greatest grade: the ground held to it from each end, averaged so it cuts and
        // fills about evenly, then held to it from each end again for the lanes' heights
        heights[0] = fromY;
        heights[n - 1] = toY;
        final double grade = kind.maxGrade();
        final double[] forward = heights.clone();
        final double[] back = heights.clone();
        clampForward(forward, xs, zs, grade);
        clampBack(back, xs, zs, grade);
        for (int i = 0; i < n; ++i) {
            heights[i] = (forward[i] + back[i]) / 2;
        }
        heights[0] = fromY;
        clampForward(heights, xs, zs, grade);
        heights[n - 1] = toY;
        clampBack(heights, xs, zs, grade);
        final int[] beds = new int[n];
        for (int i = 0; i < n; ++i) {
            beds[i] = (int) Math.round(heights[i]);
        }
        // Bridges over water and where the bed stands too high to fill under, a little past each
        final boolean[] bridges = new boolean[n];
        if (kind.bridge() != null) {
            for (int i = 0; i < n; ++i) {
                if (wet[i] || beds[i] - ground[i] > Roads.FILL_LIMIT) {
                    for (int j = Math.max(0, i - BRIDGE_EXTRA);
                            j <= Math.min(n - 1, i + BRIDGE_EXTRA);
                            ++j) {
                        bridges[j] = true;
                    }
                }
            }
        }
        final boolean[] tunnels = tunnels(beds, ground, bridges);
        // The folded runs with a leg or turn in a tunnel
        final Set<Integer> buried = new HashSet<>();
        for (int i = 0; i < n; ++i) {
            final int segment = segments.get(i);
            if (!tunnels[i] || segment + 1 >= cornerCount) {
                continue;
            }
            final int run = fold(corners.get(segment));
            if (run >= 0 && run == fold(corners.get(segment + 1))) {
                buried.add(run);
            }
        }
        return new Shape(xs, zs, beds, ground, grounds, bridges, tunnels, buried);
    }

    /**
     * Replace each stretch of a route that climbs faster than its kind's greatest grade with
     * switchbacks: legs back and forth across the climb, long enough together to make it at that
     * grade.
     *
     * @param px The route's points' x.
     * @param pz The route's points' z.
     * @param kind The road's kind.
     * @param unfolded The steep runs, by their first point, to leave straight.
     * @param blocked What the turns keep out of.
     * @return The route's corners, {x, z, run}: run is the first point of the folded run a turn or
     *     the end of its last leg belongs to, or -1.
     */
    private List<double[]> switchbacks(
            double[] px,
            double[] pz,
            RoadKind kind,
            Set<Integer> unfolded,
            RoadRouter.Obstacles blocked) {
        final int count = px.length;
        final double[] heights = new double[count];
        for (int i = 0; i < count; ++i) {
            final TerrainProbe.Column column =
                    probe.column((int) Math.round(px[i]), (int) Math.round(pz[i]));
            heights[i] =
                    column.ground() == TerrainProbe.NONE
                            ? (i > 0 ? heights[i - 1] : 0)
                            : column.ground();
        }
        final double grade = kind.maxGrade();
        final double least = kind.width() + TURN_ROOM;
        final List<double[]> out = new ArrayList<>();
        out.add(new double[] {px[0], pz[0]});
        int i = 0;
        while (i < count - 1) {
            // The run of steep steps from here, if any
            int end = i;
            while (end < count - 1
                    && Math.abs(heights[end + 1] - heights[end])
                            > grade * Math.hypot(px[end + 1] - px[end], pz[end + 1] - pz[end])) {
                ++end;
            }
            if (end == i) {
                out.add(new double[] {px[i + 1], pz[i + 1]});
                ++i;
                continue;
            }
            final double dx = px[end] - px[i];
            final double dz = pz[end] - pz[i];
            final double across = Math.hypot(dx, dz);
            final double needed = Math.abs(heights[end] - heights[i]) / grade;
            if (across < 1 || needed <= across * SWITCHBACK_SLACK || unfolded.contains(i)) {
                for (int j = i + 1; j <= end; ++j) {
                    out.add(new double[] {px[j], pz[j]});
                }
                i = end;
                continue;
            }
            // Legs of equal length, as many as keeps each turn's swing between the least and most
            final double length = needed * LEG_SLACK;
            int legs = Math.max(1, (int) Math.ceil(length / (2 * MAX_SWING)));
            while (legs > 1 && swing(length, across, legs) < least) {
                --legs;
            }
            final int first = out.size();
            addLegs(out, px, pz, heights, new int[] {i, end}, legs, length / legs, blocked);
            out.add(new double[] {px[end], pz[end]});
            for (int j = first; j < out.size(); ++j) {
                out.set(j, new double[] {out.get(j)[0], out.get(j)[1], i});
            }
            i = end;
        }
        return out;
    }

    /**
     * Lay the turns of some switchbacks along a steep stretch of a route. Each leg climbs an equal
     * share of the stretch's height, so legs crowd together where the ground is steepest, and each
     * turn swings out from the route along the slope there, level with where it leaves the route,
     * far enough that its leg is as long as its climb needs. Where the ground is about flat, turns
     * swing out across the way the route goes. A turn whose leg would run into something blocked
     * swings out less, and as far as it would where nothing short of it is clear.
     *
     * @param out Where the turns go, as {x, z}.
     * @param px The route's points' x.
     * @param pz The route's points' z.
     * @param heights The ground at each of the route's points.
     * @param stretch The points the stretch starts and ends at.
     * @param legs How many legs.
     * @param leg How long each leg is.
     * @param blocked What the legs keep out of.
     */
    private void addLegs(
            List<double[]> out,
            double[] px,
            double[] pz,
            double[] heights,
            int[] stretch,
            int legs,
            double leg,
            RoadRouter.Obstacles blocked) {
        final int from = stretch[0];
        final int to = stretch[1];
        // How far along the route, and how much it has climbed or fallen, at each point
        final int count = to - from + 1;
        final double[] distance = new double[count];
        final double[] climb = new double[count];
        for (int j = 1; j < count; ++j) {
            final int at = from + j;
            distance[j] = distance[j - 1] + Math.hypot(px[at] - px[at - 1], pz[at] - pz[at - 1]);
            climb[j] = climb[j - 1] + Math.abs(heights[at] - heights[at - 1]);
        }
        final double total = climb[count - 1];
        for (int k = 0; k < legs; ++k) {
            final double start = along(distance, climb, total * k / legs);
            final double finish = along(distance, climb, total * (k + 1) / legs);
            final double middle = along(distance, climb, total * (k + 0.5) / legs);
            final double ahead = finish - start;
            final double swing =
                    Math.min(MAX_SWING, Math.sqrt(Math.max(0, leg * leg - ahead * ahead)) / 2);
            final double side = k % 2 == 0 ? swing : -swing;
            // The point that far along, and the way the route goes there
            int j = 1;
            while (j < count - 1 && distance[j] < middle) {
                ++j;
            }
            final double piece = distance[j] - distance[j - 1];
            final double t = piece > 0 ? Math.clamp((middle - distance[j - 1]) / piece, 0, 1) : 0;
            final double x0 = px[from + j - 1];
            final double z0 = pz[from + j - 1];
            final double ux = piece > 0 ? (px[from + j] - x0) / piece : 0;
            final double uz = piece > 0 ? (pz[from + j] - z0) / piece : 0;
            final double mx = x0 + ux * piece * t;
            final double mz = z0 + uz * piece * t;
            final double[] level = level(mx, mz, -uz, ux);
            final double[] last = out.get(out.size() - 1);
            double[] turn = {mx + level[0] * side, mz + level[1] * side};
            for (int f = 1; f < SWING_TRIES; ++f) {
                if (!blocked.crosses(
                        Math.round(last[0]),
                        Math.round(last[1]),
                        Math.round(turn[0]),
                        Math.round(turn[1]))) {
                    break;
                }
                final double shorter = side * (SWING_TRIES - f) / SWING_TRIES;
                turn = new double[] {mx + level[0] * shorter, mz + level[1] * shorter};
            }
            if (blocked.crosses(
                    Math.round(last[0]),
                    Math.round(last[1]),
                    Math.round(turn[0]),
                    Math.round(turn[1]))) {
                turn = new double[] {mx + level[0] * side, mz + level[1] * side};
            }
            out.add(turn);
        }
    }

    /**
     * The level way across a slope at a point: across the way the ground falls, turned to lie on
     * the same side as a given way, or that way where the ground is about flat or has none, or
     * where the level way is far from it.
     *
     * @param x The point's x.
     * @param z The point's z.
     * @param sideX The given way's x, a unit vector with sideZ.
     * @param sideZ The given way's z.
     * @return The level way, {x, z}, a unit vector.
     */
    private double[] level(double x, double z, double sideX, double sideZ) {
        final int cx = (int) Math.round(x);
        final int cz = (int) Math.round(z);
        final int east = probe.column(cx + SLOPE_PROBE, cz).ground();
        final int west = probe.column(cx - SLOPE_PROBE, cz).ground();
        final int south = probe.column(cx, cz + SLOPE_PROBE).ground();
        final int north = probe.column(cx, cz - SLOPE_PROBE).ground();
        if (east == TerrainProbe.NONE
                || west == TerrainProbe.NONE
                || south == TerrainProbe.NONE
                || north == TerrainProbe.NONE) {
            return new double[] {sideX, sideZ};
        }
        final double gx = east - west;
        final double gz = south - north;
        final double length = Math.hypot(gx, gz);
        if (length < FLAT_RISE) {
            return new double[] {sideX, sideZ};
        }
        double lx = -gz / length;
        double lz = gx / length;
        final double facing = lx * sideX + lz * sideZ;
        if (Math.abs(facing) < LEVEL_ACROSS) {
            // The route already runs along the slope here, so swinging along it would fold the
            // road back on itself
            return new double[] {sideX, sideZ};
        }
        if (facing < 0) {
            lx = -lx;
            lz = -lz;
        }
        return new double[] {lx, lz};
    }

    /**
     * How far along a route it has climbed some height.
     *
     * @param distance How far along each point is.
     * @param climb How much it has climbed or fallen by each point, never less than the one before.
     * @param height How much climbing to look for.
     * @return The distance along the route.
     */
    private static double along(double[] distance, double[] climb, double height) {
        int j = 1;
        while (j < climb.length - 1 && climb[j] < height) {
            ++j;
        }
        final double rise = climb[j] - climb[j - 1];
        final double t = rise > 0 ? Math.clamp((height - climb[j - 1]) / rise, 0, 1) : 0;
        return distance[j - 1] + (distance[j] - distance[j - 1]) * t;
    }

    /**
     * How far each turn of some switchbacks swings out from the straight line up a climb.
     *
     * @param needed How long the climb has to be at the greatest grade.
     * @param across How far the climb goes straight.
     * @param legs How many legs.
     * @return The distance out from the line, in blocks.
     */
    private static double swing(double needed, double across, int legs) {
        final double leg = needed / legs;
        final double ahead = across / legs;
        return Math.sqrt(Math.max(0, leg * leg - ahead * ahead)) / 2;
    }

    /**
     * Fill points with no ground from their neighbors.
     *
     * @param ground The ground at each point, NaN where there is none.
     * @param fromY The height at the start, for a gap there.
     * @param toY The height at the end, for a gap there.
     */
    private static void fillGaps(double[] ground, long fromY, long toY) {
        final int n = ground.length;
        int last = -1;
        for (int i = 0; i < n; ++i) {
            if (Double.isNaN(ground[i])) {
                continue;
            }
            final double before = last < 0 ? fromY : ground[last];
            for (int j = last + 1; j < i; ++j) {
                ground[j] = before + (ground[i] - before) * (j - last) / (i - last);
            }
            last = i;
        }
        final double before = last < 0 ? fromY : ground[last];
        for (int j = last + 1; j < n; ++j) {
            ground[j] = before + (toY - before) * (j - last) / (n - last);
        }
    }

    /**
     * A point on a Catmull-Rom spline.
     *
     * @param p0 The point before the segment.
     * @param p1 The segment's start.
     * @param p2 The segment's end.
     * @param p3 The point after it.
     * @param t How far along the segment, from 0 to 1.
     * @return The value.
     */
    private static double spline(double p0, double p1, double p2, double p3, double t) {
        final double t2 = t * t;
        final double t3 = t2 * t;
        return 0.5
                * (2 * p1
                        + (-p0 + p2) * t
                        + (2 * p0 - 5 * p1 + 4 * p2 - p3) * t2
                        + (-p0 + 3 * p1 - 3 * p2 + p3) * t3);
    }

    /**
     * Put together a route from its bed: its bounds, stretches, footprints and index.
     *
     * @param key The road.
     * @param kind Its kind.
     * @param xs Each point's x.
     * @param zs Each point's z.
     * @param beds Each point's bed height.
     * @param grounds The ground's height at each point.
     * @param bridges Whether each point is on a bridge.
     * @param straight How far apart its ends are.
     * @param visits How many points its search looked at.
     * @param deepest How far its bed is from the ground at most.
     * @param outside How many of its points are further than its earthworks reach.
     * @return The route.
     */
    private Roads.Route finish(
            Roads.RoadKey key,
            RoadKind kind,
            double[] xs,
            double[] zs,
            int[] beds,
            int[] grounds,
            boolean[] bridges,
            boolean[] tunnels,
            double straight,
            int visits,
            int deepest,
            int outside) {
        final int n = xs.length;
        final double half = kind.width() / 2.0;
        final int reach = (int) Math.ceil(half) + Roads.SLOPE;
        final List<Footprint> stretches = new ArrayList<>();
        for (int start = 0; start < n; start += Roads.STRETCH) {
            stretches.add(
                    box(xs, zs, beds, start, Math.min(n, start + Roads.STRETCH), reach, true));
        }
        final List<Footprint> footprints = new ArrayList<>();
        final int edge = (int) Math.ceil(half);
        for (int start = 0; start < n; start += FOOTPRINT_POINTS) {
            footprints.add(
                    box(xs, zs, beds, start, Math.min(n, start + FOOTPRINT_POINTS), edge, false));
        }
        final Footprint bounds = box(xs, zs, beds, 0, n, reach, true);
        final Map<Long, List<Integer>> cells = new HashMap<>();
        for (int i = 0; i < n; ++i) {
            cells.computeIfAbsent(
                            Roads.column(
                                    Math.floorDiv((long) Math.floor(xs[i]), World.CHUNK_SIZE),
                                    Math.floorDiv((long) Math.floor(zs[i]), World.CHUNK_SIZE)),
                            c -> new ArrayList<>())
                    .add(i);
        }
        final Map<Long, int[]> index = new HashMap<>();
        cells.forEach(
                (cell, list) ->
                        index.put(cell, list.stream().mapToInt(Integer::intValue).toArray()));
        double length = 0;
        double steepest = 0;
        final int span = GRADE_SPAN;
        for (int i = 1; i < n; ++i) {
            length += Math.hypot(xs[i] - xs[i - 1], zs[i] - zs[i - 1]);
        }
        // Over each stretch at least that long along the road
        final double[] along = new double[n];
        for (int i = 1; i < n; ++i) {
            along[i] = along[i - 1] + Math.hypot(xs[i] - xs[i - 1], zs[i] - zs[i - 1]);
        }
        int back = 0;
        for (int i = 1; i < n; ++i) {
            while (back + 1 < i && along[i] - along[back + 1] >= span) {
                ++back;
            }
            if (along[i] - along[back] >= span) {
                steepest =
                        Math.max(
                                steepest,
                                Math.abs(beds[i] - beds[back]) / (along[i] - along[back]));
            }
        }
        return new Roads.Route(
                key,
                xs,
                zs,
                beds,
                grounds,
                bridges,
                tunnels,
                bounds,
                List.copyOf(stretches),
                List.copyOf(footprints),
                Map.copyOf(index),
                length,
                straight,
                steepest,
                deepest,
                outside,
                visits,
                null);
    }

    /**
     * The box around some of a bed's points.
     *
     * @param xs Each point's x.
     * @param zs Each point's z.
     * @param beds Each point's bed height.
     * @param from The first point.
     * @param until Past the last point.
     * @param reach How far across it reaches past the points.
     * @param works Whether to take in the earthworks above and below, or only the bed.
     * @return The box.
     */
    private static Footprint box(
            double[] xs, double[] zs, int[] beds, int from, int until, int reach, boolean works) {
        double minX = Double.MAX_VALUE;
        double minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE;
        double maxZ = -Double.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxY = Integer.MIN_VALUE;
        for (int i = from; i < until; ++i) {
            minX = Math.min(minX, xs[i]);
            maxX = Math.max(maxX, xs[i]);
            minZ = Math.min(minZ, zs[i]);
            maxZ = Math.max(maxZ, zs[i]);
            minY = Math.min(minY, beds[i]);
            maxY = Math.max(maxY, beds[i]);
        }
        return new Footprint(
                (long) Math.floor(minX) - reach,
                minY - (works ? Roads.FILL_LIMIT + Roads.SLOPE + 1 : 1),
                (long) Math.floor(minZ) - reach,
                (long) Math.ceil(maxX) + reach,
                maxY + (works ? Roads.CUT_LIMIT + Roads.SLOPE + Roads.HEADROOM : Roads.HEADROOM),
                (long) Math.ceil(maxZ) + reach);
    }
}
