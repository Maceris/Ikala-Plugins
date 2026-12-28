package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.World;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.DoubleFunction;

/** Works out where a village's lanes run and what stands along them. See {@link Structures}. */
final class VillagePlanner {

    /** How far apart a village lane's points are, in blocks. */
    private static final int LANE_STEP = 4;

    /** How far a village lane may climb or fall from one point to the next, in blocks. */
    private static final int LANE_CLIMB = 2;

    /** The most a back lane climbs or falls from one point to the next, in blocks. */
    private static final int BACK_CLIMB = 3;

    /** How far above or below its main lane's point a back lane looks for the ground. */
    private static final int BACK_REACH = 12;

    /** The fewest points a back lane has; shorter runs are left out. */
    private static final int BACK_MIN_POINTS = 4;

    /** How far past its points' heights a village lane looks for the ground, in blocks. */
    static final int LANE_SLACK = 3;

    /** How far a village lane turns at most from one point to the next, in radians. */
    private static final double LANE_TURN = 0.12;

    /** How far a village lane turns at most to get around something in its way, in radians. */
    private static final double LANE_DETOUR = 0.8;

    /** The turns a village lane tries, in order, when the way ahead is blocked. */
    private static final double[] DETOURS = {0, 0.4, -0.4, 0.8, -0.8};

    /** How far a village lane bends at most from the way it set out, in radians. */
    private static final double LANE_BEND = 0.6;

    /** How far a village piece's anchor may be from its lane's height, past its own steps. */
    static final int PLOT_STEP = 4;

    /** How many sites in its cell a village tries, keeping the first where it fits. */
    private static final int VILLAGE_SITES = 6;

    /** How many times a village tries to fit each house or outskirt it wants, at most. */
    private static final int FITS_PER_PIECE = 3;

    /** How many more times a village may try to fit pieces, past that. */
    private static final int EXTRA_FITS = 40;

    /** How far apart columns are sampled to find a town square's height. */
    private static final int SQUARE_SAMPLE = 2;

    /** How far past a town square's edge houses keep. */
    private static final int SQUARE_MARGIN = 2;

    /** Finds a village's spots and paths to its doors. */
    private final StructurePlanner planner;

    /** Fits structures to the ground. */
    private final StructureFitter fitter;

    /**
     * Set up for a planner.
     *
     * @param planner Finds a village's spots and paths to its doors.
     * @param fitter Fits structures to the ground.
     */
    VillagePlanner(@NonNull StructurePlanner planner, @NonNull StructureFitter fitter) {
        this.planner = planner;
        this.fitter = fitter;
    }

    /**
     * How far past its points' heights a village's lanes change the ground.
     *
     * @param village The village.
     * @return The distance, in blocks.
     */
    static int laneSlack(StructureVillage village) {
        return village.works() == null
                ? LANE_SLACK
                : Math.max(LANE_SLACK, village.works().maxCut() + 1);
    }

    /**
     * A lane being walked out over the ground while a village is placed.
     *
     * @param points Its points: x, z and where a walker stands.
     * @param width How wide it is, in blocks.
     * @param block What it is made of.
     * @param decks Which points it reaches over a bridge.
     */
    private record Walk(List<long[]> points, int width, Block block, Set<Integer> decks) {

        /**
         * A lane with no bridges.
         *
         * @param points Its points.
         * @param width How wide it is.
         * @param block What it is made of.
         */
        Walk(List<long[]> points, int width, Block block) {
            this(points, width, block, Set.of());
        }
    }

    /**
     * A place beside a village lane where a piece may stand, facing the lane.
     *
     * @param point The lane's point it faces: x, z and the ground's height.
     * @param nx Which way is out from the lane: x.
     * @param nz Which way is out from the lane: z.
     * @param distance How far the point is from the village's middle.
     * @param width How wide its lane is.
     */
    private record Plot(long[] point, double nx, double nz, double distance, int width) {}

    /**
     * Work out what a village's cell holds: its middle piece fitted like any structure, lanes
     * walked out from it over the ground, public places around its green, and houses and then
     * outskirts beside the lanes, nearest the middle first, each facing its lane and fitted to its
     * own ground.
     *
     * @param set The set.
     * @param key The cell.
     * @param hash The cell's hash.
     * @param structure The village.
     * @param seed Its own seed.
     * @return Its placement.
     */
    Structures.Placement placeVillage(
            StructureSet set, Structures.CellKey key, long hash, Structure structure, long seed) {
        final int across = structure.village().across();
        final int room = set.spacing() - set.separation();
        Structures.Placement best = null;
        int bestHouses = -1;
        final List<long[]> spots = new ArrayList<>();
        spots.add(
                new long[] {
                    key.x() * set.spacing()
                            + (long)
                                    (Structures.unit(hash, StructurePlanner.SALT_X)
                                            * Math.max(1, room - across + 1)),
                    key.z() * set.spacing()
                            + (long)
                                    (Structures.unit(hash, StructurePlanner.SALT_Z)
                                            * Math.max(1, room - across + 1))
                });
        spots.addAll(planner.otherSpots(set, key, hash, across, VILLAGE_SITES - 1));
        for (int site = 0; site < spots.size(); ++site) {
            final long x = spots.get(site)[0];
            final long z = spots.get(site)[1];
            final int[] houses = new int[1];
            final Structures.Placement placement =
                    placeVillageAt(
                            set,
                            structure,
                            x + across / 2,
                            z + across / 2,
                            WorldgenHash.mix64(seed + site),
                            houses);
            if (placement.structure() != null) {
                return placement;
            }
            if (houses[0] > bestHouses) {
                best = placement;
                bestHouses = houses[0];
            }
        }
        return best;
    }

    /**
     * Try a village at one site in its cell.
     *
     * @param set The set.
     * @param written The village, as written.
     * @param midX Where its middle is: x.
     * @param midZ Where its middle is: z.
     * @param seed Its own seed at this site.
     * @param fitted Where to put how many houses fit, for choosing which site's reason to give.
     * @return Its placement, or why it doesn't fit there.
     */
    private Structures.Placement placeVillageAt(
            StructureSet set, Structure written, long midX, long midZ, long seed, int[] fitted) {
        final Structure structure = fitter.styled(written, midX, midZ, set.maxY(), set.minY());
        final StructureVillage village = structure.village();
        final Random random = new Random(seed);

        // The middle of the green
        final Structure center = village.center();
        final int centerTurns = center.turns() ? random.nextInt(Template.TURNS) : 0;
        final long centerSeed = random.nextLong();
        final int[] centerSize = fitter.size(center, centerTurns, centerSeed);
        final StructureFitter.Fit middle =
                fitter.fit(
                        center,
                        centerSize,
                        centerTurns,
                        midX - centerSize[0] / 2,
                        midZ - centerSize[2] / 2,
                        centerSeed,
                        set.maxY(),
                        set.minY(),
                        set.biomes());
        if (middle.instance() == null) {
            return Structures.Placement.rejected("middle: " + middle.reason());
        }
        final List<Structures.Instance> pieces = new ArrayList<>();
        pieces.add(middle.instance());
        long ground = middle.instance().y() + center.ground();
        if (village.square() != null) {
            // A town's square is flat at the height most of its ground is at, its middle on it
            final long level = squareLevel(midX, midZ, ground, village.green());
            if (level != ground) {
                final StructureFitter.Fit leveled =
                        fitter.fitAt(
                                center,
                                centerSize,
                                centerTurns,
                                midX - centerSize[0] / 2,
                                midZ - centerSize[2] / 2,
                                centerSeed,
                                level);
                if (leveled.instance() != null) {
                    pieces.set(0, leveled.instance());
                    ground = level;
                }
            }
        }
        final long anchor = ground;

        // Public places around the green, facing its middle, a little further out each try
        final List<long[]> targets = new ArrayList<>();
        targets.add(null);
        for (Structure piece : village.around()) {
            final long pieceSeed = random.nextLong();
            for (int tries = 0; tries < 2 * StructurePlanner.PIECE_TRIES; ++tries) {
                final double angle = random.nextDouble() * 2 * Math.PI;
                final double radius =
                        village.green() * (0.5 + 0.5 * random.nextDouble())
                                + village.largestPiece() / 2.0
                                + tries;
                final long pieceX = midX + Math.round(radius * Math.cos(angle));
                final long pieceZ = midZ + Math.round(radius * Math.sin(angle));
                final int turns =
                        piece.turns() ? StructurePlanner.facing(midX - pieceX, midZ - pieceZ) : 0;
                final int[] size = fitter.size(piece, turns, pieceSeed);
                final long px = pieceX - size[0] / 2;
                final long pz = pieceZ - size[2] / 2;
                if (StructurePlanner.overlaps(pieces, px, pz, size, village.gap())) {
                    continue;
                }
                // On a town's square, at its height
                final boolean onSquare =
                        village.square() != null
                                && onGreen(px, pz, size, midX, midZ, village.green());
                final StructureFitter.Fit fit =
                        onSquare
                                ? fitter.fitAt(piece, size, turns, px, pz, pieceSeed, anchor)
                                : fitter.fit(
                                        piece,
                                        size,
                                        turns,
                                        px,
                                        pz,
                                        pieceSeed,
                                        anchor + piece.maxStep() + PLOT_STEP,
                                        anchor - piece.maxStep() - PLOT_STEP,
                                        null);
                if (fit.instance() != null) {
                    pieces.add(fit.instance());
                    targets.add(new long[] {midX, midZ, anchor});
                    break;
                }
            }
        }
        final int publicPlaces = pieces.size();

        // Lanes out from the middle between the public places, then side lanes off them
        final int spread = 2 * (village.largestPiece() + village.setback()) + village.laneWidth();
        final List<Walk> walks = new ArrayList<>();
        final int laneCount = roll(random, village.minLanes(), village.maxLanes());
        final double first = random.nextDouble() * 2 * Math.PI;
        for (int i = 0; i < laneCount; ++i) {
            final double heading =
                    first
                            + i * 2 * Math.PI / laneCount
                            + (random.nextDouble() - 0.5) * Math.PI / laneCount * 0.6;
            final int length = roll(random, village.minLength(), village.maxLength());
            walk(
                    walks,
                    new long[] {midX, midZ, anchor},
                    heading,
                    length,
                    anchor,
                    structure,
                    spread + village.green(),
                    pieces,
                    random,
                    village.laneWidth(),
                    village.lane(),
                    midX,
                    midZ);
        }
        final int mains = walks.size();
        final int branchCount =
                mains == 0 ? 0 : roll(random, village.minBranches(), village.maxBranches());
        final int skip = (village.green() + spread) / LANE_STEP + 1;
        for (int b = 0; b < branchCount; ++b) {
            final Walk parent = walks.get(random.nextInt(mains));
            final int length = roll(random, village.minBranchLength(), village.maxBranchLength());
            final double side = random.nextBoolean() ? 1 : -1;
            final double jitter = (random.nextDouble() - 0.5) * 0.4;
            if (parent.points().size() <= skip + 1) {
                continue;
            }
            final int at = skip + random.nextInt(parent.points().size() - skip - 1);
            final long[] from = parent.points().get(at);
            final long[] next = parent.points().get(at + 1);
            final double heading =
                    Math.atan2(next[1] - from[1], next[0] - from[0]) + side * Math.PI / 2 + jitter;
            walk(
                    walks,
                    from,
                    heading,
                    length,
                    anchor,
                    structure,
                    spread,
                    pieces,
                    random,
                    village.sideWidth(),
                    village.side(),
                    midX,
                    midZ);
        }
        if (walks.isEmpty()) {
            return Structures.Placement.rejected("no lane fits");
        }
        if (village.backLanes()) {
            backLanes(walks, walks.size(), skip, structure, anchor, pieces);
        }

        // Outskirts at the lanes' far ends, then houses beside the lanes, nearest the middle first
        final List<Plot> plots = plots(walks, midX, midZ, village.green(), village.coreRadius());
        final int houseTarget = roll(random, village.minHouses(), village.maxHouses());
        final int outskirtTarget = roll(random, village.minOutskirts(), village.maxOutskirts());
        linePlots(
                plots.reversed(),
                outskirtTarget,
                village::pickOutskirt,
                null,
                0,
                random,
                village,
                walks,
                pieces,
                targets,
                midX,
                midZ);
        final int houses =
                linePlots(
                        plots,
                        houseTarget,
                        village::pickHouse,
                        village.core().isEmpty() ? null : village::pickCore,
                        village.coreRadius(),
                        random,
                        village,
                        walks,
                        pieces,
                        targets,
                        midX,
                        midZ);
        if (houses < village.minHouses()) {
            fitted[0] = houses;
            return Structures.Placement.rejected(
                    houses == 1 ? "only 1 house fits" : "only " + houses + " houses fit");
        }
        return villagePlacement(structure, pieces, walks, targets, publicPlaces, anchor);
    }

    /**
     * Stand pieces beside a village's lanes, each facing its lane and fitted to its own ground,
     * going through the places in order until enough stand or too many tries have failed.
     *
     * @param plots The places beside the lanes, in the order to try them.
     * @param target How many pieces to stand.
     * @param pick Chooses a piece from a roll.
     * @param core Chooses a piece from a roll for places nearer the middle than the core's radius,
     *     or null for no core.
     * @param coreRadius How far the core reaches.
     * @param random The village's numbers.
     * @param village The village.
     * @param walks Its lanes.
     * @param pieces The pieces standing so far, which this adds to.
     * @param targets Where each piece's door path goes, which this adds to.
     * @param midX The village's middle: x.
     * @param midZ The village's middle: z.
     * @return How many it stood.
     */
    private int linePlots(
            List<Plot> plots,
            int target,
            DoubleFunction<Structure> pick,
            DoubleFunction<Structure> core,
            int coreRadius,
            Random random,
            StructureVillage village,
            List<Walk> walks,
            List<Structures.Instance> pieces,
            List<long[]> targets,
            long midX,
            long midZ) {
        if (target == 0) {
            return 0;
        }
        int fitsLeft = FITS_PER_PIECE * target + EXTRA_FITS;
        int placed = 0;
        double roll = random.nextDouble();
        long nextSeed = random.nextLong();
        for (Plot plot : plots) {
            if (placed >= target || fitsLeft <= 0) {
                break;
            }
            final long[] point = plot.point();
            final boolean inCore = core != null && plot.distance() < coreRadius;
            final Structure next = (inCore ? core : pick).apply(roll);
            final int turns =
                    next.turns()
                            ? StructurePlanner.facing(
                                    -Math.round(plot.nx() * 100), -Math.round(plot.nz() * 100))
                            : 0;
            final int[] size = fitter.size(next, turns, nextSeed);
            final double depth = Math.abs(plot.nx()) > Math.abs(plot.nz()) ? size[0] : size[2];
            final double out = plot.width() / 2.0 + village.setback() + depth / 2.0 + 0.5;
            final long px = Math.round(point[0] + plot.nx() * out) - size[0] / 2;
            final long pz = Math.round(point[1] + plot.nz() * out) - size[2] / 2;
            if (StructurePlanner.overlaps(
                            pieces, px, pz, size, inCore ? village.coreGap() : village.gap())
                    || nearLane(walks, px, pz, size)
                    || village.square() != null
                            && onGreen(px, pz, size, midX, midZ, village.green() + SQUARE_MARGIN)) {
                continue;
            }
            --fitsLeft;
            final StructureFitter.Fit fit =
                    fitter.fit(
                            next,
                            size,
                            turns,
                            px,
                            pz,
                            nextSeed,
                            point[2] + next.maxStep() + PLOT_STEP,
                            point[2] - next.maxStep() - PLOT_STEP,
                            null);
            if (fit.instance() == null) {
                continue;
            }
            pieces.add(fit.instance());
            targets.add(point);
            ++placed;
            roll = random.nextDouble();
            nextSeed = random.nextLong();
        }
        return placed;
    }

    /**
     * Put a village's placement together once its pieces stand: its lanes and paths, its bounds,
     * and each part's footprint.
     *
     * @param structure The village.
     * @param pieces Its pieces, the middle first.
     * @param walks Its lanes.
     * @param targets Where each piece's door path goes: the middle for the public places, a lane's
     *     point for the rest; null for the middle itself.
     * @param publicPlaces How many pieces, the middle included, stand around the green.
     * @param anchor The height of the village's middle.
     * @return The placement.
     */
    private static Structures.Placement villagePlacement(
            Structure structure,
            List<Structures.Instance> pieces,
            List<Walk> walks,
            List<long[]> targets,
            int publicPlaces,
            long anchor) {
        final StructureVillage village = structure.village();
        final int clear = structure.clearance();
        final int slack = laneSlack(village);
        final List<Structures.Lane> lanes = new ArrayList<>();
        final List<Footprint> parts = new ArrayList<>();
        if (village.square() != null && village.green() > 0) {
            // First, so the lanes are laid over it
            final Structures.Instance middle = pieces.getFirst();
            final long x = middle.x() + middle.sizeX() / 2;
            final long z = middle.z() + middle.sizeZ() / 2;
            final int green = village.green();
            final Structures.Lane square =
                    new Structures.Lane(
                            -1,
                            -1,
                            new long[] {x},
                            new long[] {z},
                            new long[] {anchor},
                            2 * green + 1,
                            village.square(),
                            StructureLayer.SQUARE_REACH,
                            true,
                            null,
                            new boolean[1],
                            new Footprint(
                                    x - green - StructureLayer.SQUARE_RINGS,
                                    anchor - StructureLayer.SQUARE_REACH - 1,
                                    z - green - StructureLayer.SQUARE_RINGS,
                                    x + green + StructureLayer.SQUARE_RINGS,
                                    anchor + StructureLayer.SQUARE_REACH,
                                    z + green + StructureLayer.SQUARE_RINGS));
            lanes.add(square);
            parts.add(square.bounds().cleared(clear));
        }
        for (Walk walk : walks) {
            final int half = walk.width() / 2 + 1;
            final int n = walk.points().size();
            final long[] xs = new long[n];
            final long[] zs = new long[n];
            final long[] ys = new long[n];
            final boolean[] decks = new boolean[n];
            Footprint box = null;
            Footprint last = null;
            for (int i = 0; i < n; ++i) {
                final long[] point = walk.points().get(i);
                xs[i] = point[0];
                zs[i] = point[1];
                ys[i] = point[2];
                decks[i] = walk.decks().contains(i);
                final Footprint here =
                        new Footprint(
                                point[0] - half,
                                point[2] - slack - 1,
                                point[1] - half,
                                point[0] + half,
                                point[2] + slack,
                                point[1] + half);
                box = box == null ? here : box.union(here);
                if (last != null) {
                    parts.add(last.union(here).cleared(clear));
                }
                last = here;
            }
            lanes.add(
                    new Structures.Lane(
                            -1,
                            -1,
                            xs,
                            zs,
                            ys,
                            walk.width(),
                            walk.block(),
                            slack,
                            false,
                            village.works(),
                            decks,
                            box));
        }
        if (village.path() != null) {
            for (int p = 1; p < pieces.size(); ++p) {
                final long[] target = targets.get(p);
                final Structures.Lane path =
                        StructurePlanner.doorPath(
                                pieces.get(p),
                                p,
                                p < publicPlaces ? 0 : -1,
                                target[0],
                                target[1],
                                target[2],
                                village.pathWidth(),
                                village.path(),
                                pieces.get(p).structure().maxStep() + PLOT_STEP + LANE_SLACK,
                                village.works());
                lanes.add(path);
                parts.add(path.bounds().cleared(clear));
            }
        }
        for (Structures.Instance piece : pieces) {
            parts.add(piece.footprint());
        }
        Footprint bounds = pieces.getFirst().bounds();
        for (Structures.Instance piece : pieces) {
            bounds = bounds.union(piece.bounds());
        }
        for (Structures.Lane lane : lanes) {
            bounds = bounds.union(lane.bounds());
        }
        return new Structures.Placement(
                structure,
                List.copyOf(pieces),
                List.copyOf(lanes),
                bounds,
                bounds.cleared(clear),
                List.copyOf(parts),
                null);
    }

    /**
     * A whole number from a range, both ends included.
     *
     * @param random The numbers.
     * @param least The low end.
     * @param most The high end.
     * @return The number.
     */
    private static int roll(Random random, int least, int most) {
        return least + random.nextInt(most - least + 1);
    }

    /**
     * Walk a village lane out over the ground, a point at a time, turning a little at each. It
     * stops at its length, where the ground climbs or falls too fast or is under water and the
     * village's {@link LaneWorks}, if any, can't cut, bank or bridge its way on, where it strays
     * too far above or below the village's middle, or where it comes too near another lane to leave
     * room for houses between them. A lane of one point is dropped.
     *
     * @param walks The lanes so far, which it joins.
     * @param start Where it sets out: x, z and the ground's height.
     * @param heading Which way it sets out, in radians from east toward south.
     * @param length How far it goes, in blocks.
     * @param anchor The height of the village's middle.
     * @param structure The village.
     * @param spread How near other lanes it may come, past where they set out.
     * @param pieces The pieces standing so far, which it goes around; the first, where lanes meet,
     *     it crosses.
     * @param random The village's numbers.
     * @param width How wide the lane is.
     * @param block What it is made of.
     * @param midX The village's middle: x.
     * @param midZ The village's middle: z.
     */
    private void walk(
            List<Walk> walks,
            long[] start,
            double heading,
            int length,
            long anchor,
            Structure structure,
            int spread,
            List<Structures.Instance> pieces,
            Random random,
            int width,
            Block block,
            long midX,
            long midZ) {
        // A town's square is crossed at its height, and its steps climb further than a lane
        final int square = structure.village().square() == null ? -1 : structure.village().green();
        final List<long[]> points = new ArrayList<>();
        points.add(start);
        double px = start[0];
        double pz = start[1];
        long y = start[2];
        double h = heading;
        final int steps = length / LANE_STEP;
        final int near = 2 * structure.village().largestPiece() + width;
        final LaneWorks works = structure.village().works();
        final int cut = works == null ? 0 : works.maxCut();
        final Set<Integer> decks = new HashSet<>();
        for (int step = 1; step <= steps; ++step) {
            h += (random.nextDouble() - 0.5) * 2 * LANE_TURN;
            h = Math.clamp(h, heading - LANE_BEND, heading + LANE_BEND);
            // Ahead, or turning further each way around water, a steep rise or another lane
            long[] found = null;
            for (double turn : DETOURS) {
                final double way = h + turn;
                if (Math.abs(way - heading) > LANE_BEND + LANE_DETOUR) {
                    continue;
                }
                final long gx = Math.round(px + Math.cos(way) * LANE_STEP);
                final long gz = Math.round(pz + Math.sin(way) * LANE_STEP);
                final long reach = Math.max(Math.abs(gx - midX), Math.abs(gz - midZ));
                final boolean stepped =
                        square >= 0 && reach <= square + StructureLayer.SQUARE_RINGS;
                final int climb = stepped ? StructureLayer.SQUARE_REACH : LANE_CLIMB + cut;
                final long here =
                        reach <= square ? anchor : fitter.ground(gx, gz, y + climb, y - climb);
                if (here != Structures.NO_GROUND
                        && here != Structures.UNDER_WATER
                        && Math.abs(here - anchor) <= structure.maxStep()
                        && !tooNear(walks, gx, gz, start, spread, near)
                        && !blocks(pieces, gx, gz, width)) {
                    // Past what it can climb, it is cut into the ground or banked up from it
                    found =
                            new long[] {
                                gx,
                                gz,
                                stepped ? here : Math.clamp(here, y - LANE_CLIMB, y + LANE_CLIMB)
                            };
                    h = way;
                    break;
                }
            }
            if (found == null) {
                final List<long[]> bridge =
                        works == null || works.deck() == null
                                ? List.of()
                                : bridge(
                                        px,
                                        pz,
                                        y,
                                        h,
                                        Math.min(steps - step + 1, works.maxBridge() / LANE_STEP),
                                        cut);
                boolean clear = !bridge.isEmpty();
                for (long[] point : bridge) {
                    clear &=
                            Math.abs(point[2] - anchor) <= structure.maxStep()
                                    && !tooNear(walks, point[0], point[1], start, spread, near)
                                    && !blocks(pieces, point[0], point[1], width);
                }
                if (!clear) {
                    break;
                }
                for (long[] point : bridge) {
                    decks.add(points.size());
                    points.add(point);
                }
                px += Math.cos(h) * LANE_STEP * bridge.size();
                pz += Math.sin(h) * LANE_STEP * bridge.size();
                y = points.getLast()[2];
                step += bridge.size() - 1;
                continue;
            }
            px += Math.cos(h) * LANE_STEP;
            pz += Math.sin(h) * LANE_STEP;
            y = found[2];
            points.add(found);
        }
        if (points.size() > 1) {
            walks.add(new Walk(points, width, block, decks));
        }
    }

    /**
     * Run a level bridge straight on from a lane's point to the first dry ground.
     *
     * @param px Where it sets out: x.
     * @param pz Where it sets out: z.
     * @param y Where a walker stands there.
     * @param heading Which way it goes, in radians.
     * @param most The most points it may take.
     * @param cut How deep the lane may be cut or banked where it lands.
     * @return Its points, the last on the far bank; empty if there is no bank near enough or
     *     something is in the way.
     */
    private List<long[]> bridge(double px, double pz, long y, double heading, int most, int cut) {
        final List<long[]> out = new ArrayList<>();
        for (int i = 1; i <= most; ++i) {
            final long x = Math.round(px + Math.cos(heading) * LANE_STEP * i);
            final long z = Math.round(pz + Math.sin(heading) * LANE_STEP * i);
            final int climb = LANE_CLIMB + cut;
            final long here = fitter.ground(x, z, y + climb, y - climb);
            if (here != Structures.NO_GROUND && here != Structures.UNDER_WATER) {
                // Nothing was bridged if the bank is the next point
                if (i == 1) {
                    return List.of();
                }
                out.add(new long[] {x, z, Math.clamp(here, y - LANE_CLIMB, y + LANE_CLIMB)});
                return out;
            }
            if (!World.AIR.equals(fitter.block(x, y, z))) {
                return List.of();
            }
            out.add(new long[] {x, z, y});
        }
        return List.of();
    }

    /**
     * Lay back lanes behind the rows of houses along a village's lanes, on both sides of each: the
     * lane's points moved out by a row of houses, where the ground lets them stand. A back lane
     * breaks where a point would be off the ground, under water, too far above or below the middle,
     * too steep from the last, in a piece, or too near another lane, as where a side lane leaves;
     * each run of enough points is joined to its main lane at both ends by a short lane through the
     * row. A town's back lanes thus join its streets, which the roads meet.
     *
     * @param walks The lanes so far, which back lanes join.
     * @param count How many of them, first, get back lanes.
     * @param skip How many of a lane's points, from where it sets out, have no back lane beside
     *     them.
     * @param structure The village.
     * @param anchor The height of the village's middle.
     * @param pieces The pieces standing so far, which back lanes go around.
     */
    private void backLanes(
            List<Walk> walks,
            int count,
            int skip,
            Structure structure,
            long anchor,
            List<Structures.Instance> pieces) {
        final StructureVillage village = structure.village();
        final int width = village.sideWidth();
        final double out =
                village.laneWidth() / 2.0
                        + village.setback()
                        + village.largestHouse()
                        + Math.max(village.gap(), village.coreGap())
                        + width / 2.0
                        + 1;
        final double clear = out - LANE_STEP;
        final List<Walk> added = new ArrayList<>();
        for (int m = 0; m < count; ++m) {
            final List<long[]> street = walks.get(m).points();
            for (int side = -1; side <= 1; side += 2) {
                List<long[]> run = new ArrayList<>();
                int first = -1;
                for (int i = Math.max(1, skip); i <= street.size(); ++i) {
                    final long[] here = i < street.size() ? backPoint(street, i, side, out) : null;
                    final boolean fits =
                            here != null
                                    && Math.abs(here[2] - anchor) <= structure.maxStep()
                                    && (run.isEmpty()
                                            || Math.abs(here[2] - run.getLast()[2]) <= BACK_CLIMB)
                                    && !blocks(pieces, here[0], here[1], width)
                                    && !nearAny(walks, here[0], here[1], clear)
                                    && !nearAny(added, here[0], here[1], clear);
                    if (fits) {
                        if (run.isEmpty()) {
                            first = i;
                        }
                        run.add(here);
                        continue;
                    }
                    if (run.size() >= BACK_MIN_POINTS) {
                        added.add(new Walk(run, width, village.side()));
                        added.add(
                                new Walk(
                                        List.of(street.get(first), run.getFirst()),
                                        width,
                                        village.side()));
                        added.add(
                                new Walk(
                                        List.of(street.get(i - 1), run.getLast()),
                                        width,
                                        village.side()));
                    }
                    run = new ArrayList<>();
                }
            }
        }
        walks.addAll(added);
    }

    /**
     * A main lane's point moved out to one side by a row of houses, on the ground there.
     *
     * @param street The main lane's points.
     * @param i Which point.
     * @param side Which side: 1 for the right going out, -1 for the left.
     * @param out How far out.
     * @return The point, x, z and the ground's height; or null if it has no ground or is under
     *     water.
     */
    private long[] backPoint(List<long[]> street, int i, int side, double out) {
        final long[] point = street.get(i);
        final long[] back = street.get(i - 1);
        final long[] ahead = street.get(Math.min(i + 1, street.size() - 1));
        final double hx = ahead[0] - back[0];
        final double hz = ahead[1] - back[1];
        final double length = Math.hypot(hx, hz);
        if (length == 0) {
            return null;
        }
        final long x = Math.round(point[0] - hz / length * side * out);
        final long z = Math.round(point[1] + hx / length * side * out);
        final long ground = fitter.ground(x, z, point[2] + BACK_REACH, point[2] - BACK_REACH);
        return ground == Structures.NO_GROUND || ground == Structures.UNDER_WATER
                ? null
                : new long[] {x, z, ground};
    }

    /**
     * Whether a point is nearer than a distance to any point of some lanes.
     *
     * @param walks The lanes.
     * @param x The point's x.
     * @param z The point's z.
     * @param distance How near is too near.
     * @return True if too near.
     */
    private static boolean nearAny(List<Walk> walks, long x, long z, double distance) {
        final double near2 = distance * distance;
        for (Walk walk : walks) {
            for (long[] point : walk.points()) {
                final double dx = point[0] - x;
                final double dz = point[1] - z;
                if (dx * dx + dz * dz < near2) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether a point on a lane being walked is too near another lane to leave room for houses
     * between them. Points of other lanes near where this one set out don't count, since lanes meet
     * there.
     *
     * @param walks The other lanes.
     * @param x The point's x.
     * @param z The point's z.
     * @param start Where this lane set out.
     * @param spread How far around where it set out other lanes don't count.
     * @param near How near other lanes may come.
     * @return True if too near.
     */
    private static boolean tooNear(
            List<Walk> walks, long x, long z, long[] start, int spread, int near) {
        final long spread2 = (long) spread * spread;
        final long near2 = (long) near * near;
        for (Walk walk : walks) {
            for (long[] point : walk.points()) {
                final long sx = point[0] - start[0];
                final long sz = point[1] - start[1];
                if (sx * sx + sz * sz < spread2) {
                    continue;
                }
                final long dx = point[0] - x;
                final long dz = point[1] - z;
                if (dx * dx + dz * dz < near2) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether a village lane's point would come within its width of a piece other than the middle.
     *
     * @param pieces The pieces, the middle first.
     * @param x The point's x.
     * @param z The point's z.
     * @param laneWidth How wide lanes are.
     * @return True if a piece is in the way.
     */
    private static boolean blocks(List<Structures.Instance> pieces, long x, long z, int laneWidth) {
        final int margin = laneWidth / 2 + 1;
        for (int i = 1; i < pieces.size(); ++i) {
            if (pieces.get(i).bounds().widened(margin).contains(x, z)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Every place beside a village's lanes a piece may stand, on both sides of every point past the
     * green, nearest the middle first.
     *
     * @param walks The lanes.
     * @param midX The middle's x.
     * @param midZ The middle's z.
     * @param green How far the green reaches.
     * @param coreRadius How far the core reaches, where there is a place every block along the
     *     lanes instead of at every point, so its houses can stand side by side.
     * @return The places.
     */
    private static List<Plot> plots(
            List<Walk> walks, long midX, long midZ, int green, int coreRadius) {
        final List<Plot> out = new ArrayList<>();
        for (Walk walk : walks) {
            final List<long[]> points = walk.points();
            for (int i = 1; i < points.size(); ++i) {
                final long[] point = points.get(i);
                final double distance = Math.hypot(point[0] - midX, point[1] - midZ);
                if (distance < green) {
                    continue;
                }
                final long[] back = points.get(i - 1);
                final long[] ahead = points.get(Math.min(i + 1, points.size() - 1));
                final double hx = ahead[0] - back[0];
                final double hz = ahead[1] - back[1];
                final double length = Math.hypot(hx, hz);
                if (length == 0) {
                    continue;
                }
                out.add(new Plot(point, -hz / length, hx / length, distance, walk.width()));
                out.add(new Plot(point, hz / length, -hx / length, distance, walk.width()));
                if (distance >= coreRadius) {
                    continue;
                }
                // Between this point and the last, a place every block
                for (int step = 1; step < LANE_STEP; ++step) {
                    final double t = (double) step / LANE_STEP;
                    final long[] between = {
                        Math.round(back[0] + (point[0] - back[0]) * t),
                        Math.round(back[1] + (point[1] - back[1]) * t),
                        Math.round(back[2] + (point[2] - back[2]) * t)
                    };
                    final double away = Math.hypot(between[0] - midX, between[1] - midZ);
                    if (away < green) {
                        continue;
                    }
                    out.add(new Plot(between, -hz / length, hx / length, away, walk.width()));
                    out.add(new Plot(between, hz / length, -hx / length, away, walk.width()));
                }
            }
        }
        // A stable sort keeps the lanes' order between plots as far out
        out.sort(Comparator.comparingDouble(Plot::distance));
        return out;
    }

    /**
     * Whether any column of a box is on a town's square, a square of columns {@code green} each way
     * from the middle.
     *
     * @param x The box's west edge.
     * @param z The box's north edge.
     * @param size Its size.
     * @param midX The middle's x.
     * @param midZ The middle's z.
     * @param green How far the green reaches.
     * @return True if so.
     */
    private static boolean onGreen(long x, long z, int[] size, long midX, long midZ, int green) {
        return x <= midX + green
                && x + size[0] - 1 >= midX - green
                && z <= midZ + green
                && z + size[2] - 1 >= midZ - green;
    }

    /**
     * The height a town's square is flat at: the middle of the heights of the ground under it, so
     * it cuts about as much as it fills.
     *
     * @param midX The middle's x.
     * @param midZ The middle's z.
     * @param ground The ground's height at the middle.
     * @param green How far the square reaches each way.
     * @return The height, the first open position above the square.
     */
    private long squareLevel(long midX, long midZ, long ground, int green) {
        final List<Long> heights = new ArrayList<>();
        for (long dz = -green; dz <= green; dz += SQUARE_SAMPLE) {
            for (long dx = -green; dx <= green; dx += SQUARE_SAMPLE) {
                final long here =
                        fitter.ground(
                                midX + dx,
                                midZ + dz,
                                ground + StructureLayer.SQUARE_SLACK,
                                ground - StructureLayer.SQUARE_SLACK);
                if (here != Structures.NO_GROUND && here != Structures.UNDER_WATER) {
                    heights.add(here);
                }
            }
        }
        if (heights.isEmpty()) {
            return ground;
        }
        heights.sort(null);
        return heights.get(heights.size() / 2);
    }

    /**
     * Whether a box would cover any block of a village lane, along every block between its points.
     *
     * @param walks The lanes.
     * @param x The box's west edge.
     * @param z The box's north edge.
     * @param size Its size.
     * @return True if it would.
     */
    private static boolean nearLane(List<Walk> walks, long x, long z, int[] size) {
        for (Walk walk : walks) {
            final long margin = walk.width() / 2;
            final long minX = x - margin;
            final long minZ = z - margin;
            final long maxX = x + size[0] - 1 + margin;
            final long maxZ = z + size[2] - 1 + margin;
            final List<long[]> points = walk.points();
            for (int i = 1; i < points.size(); ++i) {
                final long[] a = points.get(i - 1);
                final long[] b = points.get(i);
                if (Math.max(a[0], b[0]) < minX
                        || Math.min(a[0], b[0]) > maxX
                        || Math.max(a[1], b[1]) < minZ
                        || Math.min(a[1], b[1]) > maxZ) {
                    continue;
                }
                final long steps = Math.max(Math.abs(b[0] - a[0]), Math.abs(b[1] - a[1]));
                for (long step = 0; step <= steps; ++step) {
                    final double t = steps == 0 ? 0 : (double) step / steps;
                    final long px = a[0] + Math.round((b[0] - a[0]) * t);
                    final long pz = a[1] + Math.round((b[1] - a[1]) * t);
                    if (px >= minX && px <= maxX && pz >= minZ && pz <= maxZ) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Whether a column is on a town's square.
     *
     * @param square The square.
     * @param x The column's x.
     * @param z The column's z.
     * @return True if within its reach each way.
     */
    private static boolean onSquare(Structures.Lane square, long x, long z) {
        final long reach = square.width() / 2;
        return Math.abs(x - square.xs()[0]) <= reach && Math.abs(z - square.zs()[0]) <= reach;
    }
}
