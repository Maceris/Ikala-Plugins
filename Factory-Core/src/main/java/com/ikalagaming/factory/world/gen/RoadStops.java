package com.ikalagaming.factory.world.gen;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Finds places for the stops along built roads: where each falls, and a spot beside the road near
 * there that it fits. See {@link Roads}.
 */
final class RoadStops {

    /** How many points either way a stop's direction across the road is taken over. */
    static final int STOP_AIM = 8;

    /** How far apart along the road the spots a stop tries are, in points. */
    private static final int STOP_SHIFT = 32;

    /** How many spots a stop tries each way along the road from where it falls. */
    private static final int STOP_SHIFTS = 16;

    /** How many spots a stop at a crossing, bridge or pass tries each way from it. */
    private static final int STOP_NEAR_SHIFTS = 2;

    /** The places a stop looks for near where it falls, in order, before standing anywhere. */
    private static final List<RoadKind.Place> SPECIAL_PLACES =
            List.of(RoadKind.Place.CROSSING, RoadKind.Place.BRIDGE, RoadKind.Place.PASS);

    /** How far along the road either way a stop looks for a crossing, bridge or pass, at least. */
    private static final int STOP_LOOK = 512;

    /** How far apart along the road the points a stop looks at for a place are. */
    private static final int PLACE_STEP = 4;

    /** How near another road's bed comes to a point where roads cross, in blocks. */
    private static final double CROSS_REACH = 8;

    /** How far above both ends of the stretch looked at a pass's top is at least, in blocks. */
    private static final int PASS_RISE = 48;

    /** A pass's top keeps this fraction of the stretch looked at from each of its ends. */
    private static final int PASS_EDGE = 4;

    /**
     * How far above or below a road's bed a stop beside it may stand, by the probe, before it is
     * fitted; steeper spots are passed over.
     */
    private static final int STOP_RISE = 12;

    /** How wide the path from a stop's door to the road is. */
    private static final int STOP_PATH_WIDTH = 2;

    /** Salt for where along the road each stop falls. */
    private static final long SALT_STOP_ALONG = 0x5370_0001L;

    /** Salt for the stops at a road's ends, added to the end's number. */
    private static final long SALT_STOP_END = 0x5370_3001L;

    /** How far along a road from each end what stands there is, in points. */
    private static final int STOP_END_AT = 24;

    /** Salt for what each stop is. */
    private static final long SALT_STOP_KIND = 0x5370_1001L;

    /** Salt for which side of the road each stop tries first. */
    private static final long SALT_STOP_SIDE = 0x5370_2001L;

    /** Mixes each stop's number into its seed, and each roll's salt into the road's hash. */
    private static final long SALT_STOP_SEED = 0x9E37_79B9_7F4A_7C15L;

    /** Half, for a coin toss. */
    private static final double HALF = 0.5;

    /** Drops a hash to the 53 bits a double holds. */
    private static final int UNIT_SHIFT = 11;

    /** Scales 53 bits to 0 up to 1. */
    private static final double UNIT_SCALE = 0x1.0p-53;

    /** The roads. */
    private final Roads roads;

    /** The kinds of road, in order. */
    private final List<RoadKind> kinds;

    /** The structures layer, which places the sites. */
    private final Structures structures;

    /** Where the ground is, roughly. */
    private final TerrainProbe probe;

    /**
     * Set up for some roads.
     *
     * @param roads The roads.
     * @param structures The structures layer, which fits the stops.
     * @param probe Where the ground is, roughly.
     */
    RoadStops(@NonNull Roads roads, @NonNull Structures structures, @NonNull TerrainProbe probe) {
        this.roads = roads;
        kinds = roads.kinds();
        this.structures = structures;
        this.probe = probe;
    }

    /**
     * Work out a road's stops: spread along it by distance from its own hash, each standing beside
     * it on one side or the other, facing it, with a path to its edge. A stop that doesn't fit
     * where it falls tries a little way along and across the road, and is left out if nothing fits;
     * the others stay where they are.
     *
     * @param key The road.
     * @return Its stops, in order along it.
     */
    List<Structures.Placement> stopsOn(Roads.RoadKey key) {
        final RoadKind kind = kinds.get(key.kind());
        final RoadKind.Stops wanted = kind.stops();
        final StopPlan plan = stopPlan(key);
        if (plan == null) {
            return List.of();
        }
        final Roads.Route route = roads.routeOf(key);
        final long hash = hash(kind, key);
        final int points = route.xs().length;
        final int look = plan.look();
        final List<Structures.Placement> out = new ArrayList<>();
        addEnd(out, key, plan, 0);
        for (int i = 1; i <= plan.ats().length; ++i) {
            final int at = plan.ats()[i - 1];
            // Only the roads near where it falls, so a long road's stops don't route every road
            // along it
            final List<Roads.Route> others =
                    wanted.has(RoadKind.Place.CROSSING)
                            ? othersNear(
                                    key,
                                    route,
                                    Math.max(0, at - look),
                                    Math.min(points - 1, at + look))
                            : null;
            final double roll = unit(hash, SALT_STOP_KIND + i);
            final int side = unit(hash, SALT_STOP_SIDE + i) < HALF ? -1 : 1;
            final long seed = WorldgenHash.mix64(hash ^ (i * SALT_STOP_SEED));
            // A crossing, a bridge or a pass near where it falls first, if anything stands there
            Structures.Placement stop = null;
            for (RoadKind.Place place : SPECIAL_PLACES) {
                if (!wanted.has(place)) {
                    continue;
                }
                final int there = placeNear(route, others, place, at, look);
                if (there >= 0) {
                    stop =
                            fitStop(
                                    route,
                                    kind,
                                    wanted.pick(roll, place),
                                    there,
                                    side,
                                    seed,
                                    STOP_NEAR_SHIFTS);
                }
                if (stop != null) {
                    break;
                }
            }
            final Structure anywhere = wanted.pick(roll, RoadKind.Place.ANYWHERE);
            if (stop == null && anywhere != null) {
                stop = fitStop(route, kind, anywhere, at, side, seed, STOP_SHIFTS);
            }
            if (stop != null) {
                out.add(stop);
            }
        }
        addEnd(out, key, plan, 1);
        return List.copyOf(out);
    }

    /**
     * Fit what stands beside one end of a road, if anything does and it fits.
     *
     * @param out The road's stops, which it is added to.
     * @param key The road.
     * @param plan Where its stops fall.
     * @param end Which end: 0 for its first, 1 for its last.
     */
    private void addEnd(List<Structures.Placement> out, Roads.RoadKey key, StopPlan plan, int end) {
        if (plan.ends().length == 0) {
            return;
        }
        final RoadKind kind = kinds.get(key.kind());
        final long salt = SALT_STOP_END + end;
        final long hash = hash(kind, key);
        final double roll = unit(hash, salt);
        final Structures.Placement stop =
                fitStop(
                        roads.routeOf(key),
                        kind,
                        kind.stops().pick(roll, RoadKind.Place.END),
                        plan.ends()[end],
                        roll < HALF ? -1 : 1,
                        WorldgenHash.mix64(hash ^ (salt * SALT_STOP_SEED)),
                        STOP_NEAR_SHIFTS);
        if (stop != null) {
            out.add(stop);
        }
    }

    /**
     * Where a road's stops fall, before any is fitted, from the road and its own hash alone: spread
     * along it by distance, as many as keep every gap within the most spacing, counting the
     * settlements at its ends as stops.
     *
     * @param ats The point each stop falls at, in order along the road.
     * @param look How far either way from there each looks for a kind of place, in points.
     * @param ends The points of what stands at its two ends; empty for nothing.
     */
    private record StopPlan(int[] ats, int look, int[] ends) {}

    /**
     * Work out where a road's stops fall.
     *
     * @param key The road.
     * @return Where they fall, or null if it has none or isn't built.
     */
    private StopPlan stopPlan(Roads.RoadKey key) {
        final RoadKind kind = kinds.get(key.kind());
        final RoadKind.Stops wanted = kind.stops();
        if (wanted == null) {
            return null;
        }
        final Roads.Route route = roads.routeOf(key);
        if (!route.built()) {
            return null;
        }
        final long hash = hash(kind, key);
        final int points = route.xs().length;
        final int[] ends =
                wanted.has(RoadKind.Place.END) && points > 4 * STOP_END_AT
                        ? new int[] {STOP_END_AT, points - 1 - STOP_END_AT}
                        : new int[0];
        final int count =
                wanted.spread() ? (int) Math.ceil(route.length() / wanted.maxSpacing()) - 1 : 0;
        if (count < 1 || route.length() / (count + 1) < wanted.minSpacing()) {
            return ends.length == 0 ? null : new StopPlan(new int[0], 0, ends);
        }
        final double gap = route.length() / (count + 1);
        final double sway = (gap - wanted.minSpacing()) / 2;
        final int[] ats = new int[count];
        for (int i = 1; i <= count; ++i) {
            final double along = gap * i + (unit(hash, SALT_STOP_ALONG + i) * 2 - 1) * sway;
            ats[i - 1] = (int) Math.clamp(Math.round(along), STOP_AIM, points - 1L - STOP_AIM);
        }
        return new StopPlan(ats, (int) Math.max(sway, STOP_LOOK), ends);
    }

    /**
     * Work out the areas a road's stops can stand in: around the stretch of road each can be fitted
     * beside, from where it looks for a kind of place to as far as it shifts from there, out as far
     * as a stop and its clearing reach from the road.
     *
     * @param key The road.
     * @return The areas, one for each stop; empty if it has none.
     */
    List<Footprint> stopWindowsOf(Roads.RoadKey key) {
        final StopPlan plan = stopPlan(key);
        if (plan == null) {
            return List.of();
        }
        final RoadKind kind = kinds.get(key.kind());
        final Roads.Route route = roads.routeOf(key);
        int widest = 0;
        for (Structure structure : kind.stops().structures()) {
            widest =
                    Math.max(
                            widest,
                            structure.clearance()
                                    + 2 * Math.max(structure.largestX(), structure.largestZ()));
        }
        final long out = (kind.width() + 1) / 2 + Roads.HOUSE_CLEAR + widest + 2L;
        final int points = route.xs().length;
        final List<Footprint> windows = new ArrayList<>();
        final int spread = plan.ats().length;
        for (int n = 0; n < spread + plan.ends().length; ++n) {
            final int at = n < spread ? plan.ats()[n] : plan.ends()[n - spread];
            final int reach =
                    n < spread
                            ? plan.look() + STOP_SHIFTS * STOP_SHIFT
                            : STOP_NEAR_SHIFTS * STOP_SHIFT;
            double minX = Double.MAX_VALUE;
            double minZ = Double.MAX_VALUE;
            double maxX = -Double.MAX_VALUE;
            double maxZ = -Double.MAX_VALUE;
            for (int i = Math.max(0, at - reach); i <= Math.min(points - 1, at + reach); ++i) {
                minX = Math.min(minX, route.xs()[i]);
                minZ = Math.min(minZ, route.zs()[i]);
                maxX = Math.max(maxX, route.xs()[i]);
                maxZ = Math.max(maxZ, route.zs()[i]);
            }
            windows.add(
                    new Footprint(
                            (long) Math.floor(minX) - out,
                            route.bounds().minY(),
                            (long) Math.floor(minZ) - out,
                            (long) Math.ceil(maxX) + out,
                            route.bounds().maxY(),
                            (long) Math.ceil(maxZ) + out));
        }
        return List.copyOf(windows);
    }

    /**
     * The other built roads whose squares a stretch of a road's squares share: those it could cross
     * there.
     *
     * @param key The road.
     * @param route Its route.
     * @param lo The stretch's first point.
     * @param hi Its last point.
     * @return Their routes.
     */
    private List<Roads.Route> othersNear(Roads.RoadKey key, Roads.Route route, int lo, int hi) {
        final Set<Roads.RegionKey> squares = new LinkedHashSet<>();
        for (int i = lo; i <= hi; i = i == hi ? hi + 1 : Math.min(hi, i + Roads.REGION / 4)) {
            for (int k = 0; k < kinds.size(); ++k) {
                squares.add(
                        new Roads.RegionKey(
                                k,
                                Math.floorDiv(Math.round(route.xs()[i]), Roads.REGION),
                                Math.floorDiv(Math.round(route.zs()[i]), Roads.REGION)));
            }
        }
        final Set<Roads.RoadKey> seen = new LinkedHashSet<>();
        for (Roads.RegionKey square : squares) {
            seen.addAll(roads.reaching(square));
        }
        seen.remove(key);
        final List<Roads.Route> out = new ArrayList<>();
        for (Roads.RoadKey road : seen) {
            out.add(roads.routeOf(road));
        }
        return out;
    }

    /**
     * The point nearest where a stop falls, within a reach along the road either way, at a kind of
     * place: where another road comes within a few blocks, a little way off a bridge's end, or the
     * top of a climb, a point higher than any within the reach and well above both its ends.
     *
     * @param route The road.
     * @param others The other roads near it, for crossings.
     * @param place The kind of place.
     * @param at Where the stop falls.
     * @param look How far either way to look, in points.
     * @return The point's index, or -1 if there is none.
     */
    private static int placeNear(
            Roads.Route route, List<Roads.Route> others, RoadKind.Place place, int at, int look) {
        final int points = route.xs().length;
        final int lo = Math.max(STOP_AIM, at - look);
        final int hi = Math.min(points - 1 - STOP_AIM, at + look);
        if (place == RoadKind.Place.PASS) {
            int top = lo;
            for (int j = lo; j <= hi; ++j) {
                if (route.beds()[j] > route.beds()[top]) {
                    top = j;
                }
            }
            final int edge = (hi - lo) / PASS_EDGE;
            final boolean inside = top - lo >= edge && hi - top >= edge;
            final int rise = route.beds()[top] - Math.max(route.beds()[lo], route.beds()[hi]);
            return inside && rise >= PASS_RISE ? top : -1;
        }
        for (int d = 0; d <= look; d += PLACE_STEP) {
            for (int j : new int[] {at - d, at + d}) {
                if (j < lo || j > hi) {
                    continue;
                }
                if (place == RoadKind.Place.CROSSING) {
                    for (Roads.Route other : others) {
                        if (RoadLayer.nearest(
                                        other,
                                        Math.round(route.xs()[j]),
                                        Math.round(route.zs()[j]),
                                        CROSS_REACH)
                                >= 0) {
                            return j;
                        }
                    }
                } else if (route.bridges()[j]) {
                    // Off the end of the bridge nearer where the stop falls
                    final int way = j <= at ? 1 : -1;
                    int end = j;
                    while (end + way >= 0 && end + way < points && route.bridges()[end + way]) {
                        end += way;
                    }
                    final int off = end + way * (STOP_AIM + 2);
                    return off >= STOP_AIM && off < points - STOP_AIM ? off : -1;
                }
            }
        }
        return -1;
    }

    /**
     * Fit one stop beside a road near a point along it: on the side given first, then the other, at
     * the point and then further along and back in turn, up to {@value #STOP_SHIFTS} spots each way
     * {@value #STOP_SHIFT} blocks apart, passing over spots the probe finds far above or below the
     * road or under water.
     *
     * @param route The road.
     * @param kind Its kind.
     * @param structure What stands there.
     * @param at The point's index.
     * @param side Which side it tries first: 1 for the right going along the road, -1 for the left.
     * @param seed Its own seed.
     * @param shifts How many spots it tries each way along the road.
     * @return The stop, or null if it fits nowhere near.
     */
    private Structures.Placement fitStop(
            Roads.Route route,
            RoadKind kind,
            Structure structure,
            int at,
            int side,
            long seed,
            int shifts) {
        final int points = route.xs().length;
        final int half = (kind.width() + 1) / 2;
        final int across = Math.max(structure.largestX(), structure.largestZ());
        final double off = half + Roads.HOUSE_CLEAR + structure.clearance() + across / 2.0 + 1;
        for (int n = 0; n <= 2 * shifts; ++n) {
            // Where it falls, then further along and back in turn
            final int i = at + (n + 1) / 2 * STOP_SHIFT * (n % 2 == 0 ? -1 : 1);
            if (i < STOP_AIM || i >= points - STOP_AIM || nearBridgeOrTunnel(route, i)) {
                continue;
            }
            // Across the road: its direction over a few points either way, turned a quarter
            final double dx = route.xs()[i + STOP_AIM] - route.xs()[i - STOP_AIM];
            final double dz = route.zs()[i + STOP_AIM] - route.zs()[i - STOP_AIM];
            final double length = Math.hypot(dx, dz);
            if (length == 0) {
                continue;
            }
            for (int s : new int[] {side, -side}) {
                final double nx = -dz / length * s;
                final double nz = dx / length * s;
                final long midX = Math.round(route.xs()[i] + nx * off);
                final long midZ = Math.round(route.zs()[i] + nz * off);
                final long[] edge = {
                    Math.round(route.xs()[i] + nx * (half + 1)),
                    route.beds()[i],
                    Math.round(route.zs()[i] + nz * (half + 1))
                };
                final TerrainProbe.Column ground = probe.column((int) midX, (int) midZ);
                if (ground.ground() == TerrainProbe.NONE
                        || ground.wet()
                        || Math.abs(ground.ground() - route.beds()[i]) > STOP_RISE) {
                    continue;
                }
                final int turns = StructurePlanner.facing(edge[0] - midX, edge[2] - midZ);
                final Structures.Placement stop =
                        structures
                                .planner()
                                .placeStop(
                                        structure,
                                        turns,
                                        midX,
                                        midZ,
                                        edge,
                                        STOP_PATH_WIDTH,
                                        kind.surface(),
                                        seed);
                if (stop.structure() != null && clearOfAll(stop)) {
                    return stop;
                }
            }
        }
        return null;
    }

    /**
     * Whether a point of a road is on or near a bridge or in or near a tunnel, where nothing stands
     * beside it.
     *
     * @param route The road.
     * @param i The point's index.
     * @return True if a bridge or tunnel is within {@link #STOP_AIM} points.
     */
    private static boolean nearBridgeOrTunnel(Roads.Route route, int i) {
        for (int j = i - STOP_AIM; j <= i + STOP_AIM; ++j) {
            if (route.bridges()[j] || route.tunnels()[j]) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a stop's building keeps out of every road's bed near it and every structure's pieces.
     *
     * @param stop The stop.
     * @return True if it is clear.
     */
    private boolean clearOfAll(Structures.Placement stop) {
        final Footprint mine = stop.pieces().getFirst().footprint();
        for (Footprint piece : structures.pieceBounds(mine)) {
            if (mine.overlaps(piece)) {
                return false;
            }
        }
        final long rx0 = Math.floorDiv(mine.minX(), Roads.REGION);
        final long rz0 = Math.floorDiv(mine.minZ(), Roads.REGION);
        final long rx1 = Math.floorDiv(mine.maxX(), Roads.REGION);
        final long rz1 = Math.floorDiv(mine.maxZ(), Roads.REGION);
        for (int k = 0; k < kinds.size(); ++k) {
            for (long rx = rx0; rx <= rx1; ++rx) {
                for (long rz = rz0; rz <= rz1; ++rz) {
                    for (Roads.RoadKey road : roads.reaching(new Roads.RegionKey(k, rx, rz))) {
                        for (Footprint bed : roads.routeOf(road).footprints()) {
                            if (mine.overlaps(bed)) {
                                return false;
                            }
                        }
                    }
                }
            }
        }
        return true;
    }

    /**
     * A road's own hash, from its kind's salt and its ends.
     *
     * @param kind Its kind.
     * @param key The road.
     * @return The hash.
     */
    private static long hash(RoadKind kind, Roads.RoadKey key) {
        long hash = kind.salt();
        for (long part :
                new long[] {key.setA(), key.ax(), key.az(), key.setB(), key.bx(), key.bz()}) {
            hash = WorldgenHash.mix64(hash ^ part);
        }
        return hash;
    }

    /**
     * One of a road's rolls, as a number from 0 up to 1.
     *
     * @param hash The road's hash.
     * @param salt Which roll.
     * @return The roll.
     */
    private static double unit(long hash, long salt) {
        return (WorldgenHash.mix64(hash ^ (salt * SALT_STOP_SEED)) >>> UNIT_SHIFT) * UNIT_SCALE;
    }
}
