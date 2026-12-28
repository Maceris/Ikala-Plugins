package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Block;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Works out what a cell holds: a structure on its own, a group's pieces around its middle or a
 * village, and the stops beside roads. See {@link Structures}.
 */
final class StructurePlanner {

    /** Salt for how it turns. */
    private static final long SALT_TURN = 3;

    /** Salt for where it starts across. */
    static final long SALT_X = 4;

    /** Salt for where it starts deep. */
    static final long SALT_Z = 5;

    /** Salt for its own seed. */
    private static final long SALT_SEED = 6;

    /** How far apart the salts of a village's sites' rolls are. */
    private static final long SALT_SITE = 16;

    /** How many places a group tries for each piece. */
    static final int PIECE_TRIES = 12;

    /** How many other spots in a cell are measured, when its first spot fails. */
    private static final int SPOT_CANDIDATES = 12;

    /** How many of the flattest other spots a lone structure or a group tries. */
    private static final int OTHER_SPOTS = 3;

    /** The least distance from a spot's middle at which its slope is measured, in blocks. */
    private static final int SLOPE_RADIUS = 8;

    /**
     * The greatest distance from a spot's middle at which its slope is measured, in blocks: a
     * town's middle is what must be flattish, and its edges may run into hills or water.
     */
    private static final int SLOPE_RADIUS_MAX = 48;

    /** How many points around a spot its slope is measured at. */
    private static final int SLOPE_POINTS = 8;

    /** How far past a group's steps its paths look for the ground, in blocks. */
    static final int PATH_SLACK = 4;

    /** How far above and below the road a stop beside it looks for the ground, in blocks. */
    private static final int STOP_REACH = 16;

    /** The deepest a group's paths with steps are cut or banked, in blocks. */
    static final int GROUP_CUT = 2;

    /** The structures layer. */
    private final Structures structures;

    /** The structure sets, in order. */
    private final List<StructureSet> sets;

    /** Fits structures to the ground. */
    private final StructureFitter fitter;

    /** Places villages. */
    private final VillagePlanner villages;

    /** Where the ground is roughly, for choosing flatter spots; or null. */
    private final TerrainProbe probe;

    /**
     * Set up for a structures layer.
     *
     * @param structures The layer.
     * @param fitter Fits structures to the ground.
     * @param probe Where the ground is roughly, or null.
     */
    StructurePlanner(
            @NonNull Structures structures, @NonNull StructureFitter fitter, TerrainProbe probe) {
        this.structures = structures;
        sets = structures.sets();
        this.fitter = fitter;
        villages = new VillagePlanner(this, fitter);
        this.probe = probe;
    }

    /**
     * Work out what a cell would hold if no other set were near.
     *
     * @param key The cell.
     * @return Its placement.
     */
    Structures.Placement placeAlone(Structures.CellKey key) {
        final Structure structure = structures.rolled(key.set(), key.x(), key.z());
        if (structure == null) {
            return Structures.Placement.NONE;
        }
        final StructureSet set = sets.get(key.set());
        final long hash = Structures.cellHash(set, key.x(), key.z());
        final long seed = WorldgenHash.mix64(hash ^ SALT_SEED);
        if (structure.group() != null) {
            return placeGroup(set, key, hash, structure, seed);
        }
        if (structure.village() != null) {
            return villages.placeVillage(set, key, hash, structure, seed);
        }
        final int turns =
                structure.turns() ? (int) (Structures.unit(hash, SALT_TURN) * Template.TURNS) : 0;
        final int[] size = fitter.size(structure, turns, seed);
        final int room = set.spacing() - set.separation();
        final long x =
                key.x() * set.spacing()
                        + (long) (Structures.unit(hash, SALT_X) * Math.max(1, room - size[0] + 1));
        final long z =
                key.z() * set.spacing()
                        + (long) (Structures.unit(hash, SALT_Z) * Math.max(1, room - size[2] + 1));
        final Structures.Placement first = placeAloneAt(set, structure, size, turns, x, z, seed);
        if (first.structure() != null) {
            return first;
        }
        for (long[] spot : otherSpots(set, key, hash, Math.max(size[0], size[2]), OTHER_SPOTS)) {
            final Structures.Placement other =
                    placeAloneAt(set, structure, size, turns, spot[0], spot[1], seed);
            if (other.structure() != null) {
                return other;
            }
        }
        return first;
    }

    /**
     * Fit a lone structure at one spot in its cell.
     *
     * @param set The set.
     * @param structure The structure.
     * @param size Its size once turned.
     * @param turns How many quarter turns.
     * @param x Its west edge.
     * @param z Its north edge.
     * @param seed Its own seed.
     * @return Its placement, or why it doesn't fit there.
     */
    private Structures.Placement placeAloneAt(
            StructureSet set,
            Structure structure,
            int[] size,
            int turns,
            long x,
            long z,
            long seed) {
        final Structure here =
                fitter.styled(structure, x + size[0] / 2, z + size[2] / 2, set.maxY(), set.minY());
        final StructureFitter.Fit fit =
                fitter.fit(
                        here,
                        fitter.size(here, turns, seed),
                        turns,
                        x,
                        z,
                        seed,
                        set.maxY(),
                        set.minY(),
                        set.biomes());
        if (fit.instance() == null) {
            return Structures.Placement.rejected(fit.reason());
        }
        final Structures.Instance instance = fit.instance();
        return Structures.Placement.whole(
                here, List.of(instance), List.of(), instance.bounds(), instance.footprint());
    }

    /**
     * Other spots in a cell for a structure whose first spot failed, flattest first by the terrain
     * functions: the steepest rise from each spot's middle to points around it. Spots under water
     * or with no ground are left out. Without a probe, they come in the order they are made.
     *
     * @param set The set.
     * @param key The cell.
     * @param hash The cell's hash.
     * @param across How wide the structure is, in blocks.
     * @param count The most spots to give.
     * @return Each spot's west and north edges.
     */
    List<long[]> otherSpots(
            StructureSet set, Structures.CellKey key, long hash, int across, int count) {
        final int room = set.spacing() - set.separation();
        final int radius = Math.clamp(across / 4, SLOPE_RADIUS, SLOPE_RADIUS_MAX);
        final List<long[]> spots = new ArrayList<>();
        final List<Double> rises = new ArrayList<>();
        for (int i = 1; i <= SPOT_CANDIDATES; ++i) {
            final long salt = (long) i * SALT_SITE;
            final long x =
                    key.x() * set.spacing()
                            + (long)
                                    (Structures.unit(hash, SALT_X + salt)
                                            * Math.max(1, room - across + 1));
            final long z =
                    key.z() * set.spacing()
                            + (long)
                                    (Structures.unit(hash, SALT_Z + salt)
                                            * Math.max(1, room - across + 1));
            final double rise =
                    probe == null ? i : steepest(x + across / 2, z + across / 2, radius);
            if (Double.isNaN(rise)) {
                continue;
            }
            int at = 0;
            while (at < rises.size() && rises.get(at) <= rise) {
                ++at;
            }
            spots.add(at, new long[] {x, z});
            rises.add(at, rise);
        }
        return spots.subList(0, Math.min(count, spots.size()));
    }

    /**
     * How steep the ground around a spot is, by the terrain functions: the greatest rise or fall
     * from its middle to the points around it that are on dry ground, over the distance.
     *
     * @param midX The middle's x.
     * @param midZ The middle's z.
     * @param radius How far out the points are.
     * @return The slope, or NaN if the middle has no ground or is under water, or every point
     *     around it is.
     */
    private double steepest(long midX, long midZ, int radius) {
        final TerrainProbe.Column middle = probe.column((int) midX, (int) midZ);
        if (middle.ground() == TerrainProbe.NONE || middle.wet()) {
            return Double.NaN;
        }
        double most = Double.NaN;
        for (int i = 0; i < SLOPE_POINTS; ++i) {
            final double angle = i * 2 * Math.PI / SLOPE_POINTS;
            final TerrainProbe.Column around =
                    probe.column(
                            (int) (midX + Math.round(radius * Math.cos(angle))),
                            (int) (midZ + Math.round(radius * Math.sin(angle))));
            if (around.ground() == TerrainProbe.NONE || around.wet()) {
                continue;
            }
            final double slope = Math.abs(around.ground() - middle.ground()) / (double) radius;
            most = Double.isNaN(most) ? slope : Math.max(most, slope);
        }
        return most;
    }

    /**
     * Work out what a group's cell holds: its middle piece fitted like any structure, then the
     * others in a ring around it, each facing the middle and fitted to its own ground.
     *
     * @param set The set.
     * @param key The cell.
     * @param hash The cell's hash.
     * @param structure The group.
     * @param seed Its own seed.
     * @return Its placement.
     */
    private Structures.Placement placeGroup(
            StructureSet set, Structures.CellKey key, long hash, Structure structure, long seed) {
        final int across = structure.group().across();
        final int room = set.spacing() - set.separation();
        final long x =
                key.x() * set.spacing()
                        + (long) (Structures.unit(hash, SALT_X) * Math.max(1, room - across + 1));
        final long z =
                key.z() * set.spacing()
                        + (long) (Structures.unit(hash, SALT_Z) * Math.max(1, room - across + 1));
        final Structures.Placement first = placeGroupAt(set, structure, seed, x, z);
        if (first.structure() != null) {
            return first;
        }
        for (long[] spot : otherSpots(set, key, hash, across, OTHER_SPOTS)) {
            final Structures.Placement other = placeGroupAt(set, structure, seed, spot[0], spot[1]);
            if (other.structure() != null) {
                return other;
            }
        }
        return first;
    }

    /**
     * Fit a group at one spot in its cell.
     *
     * @param set The set.
     * @param written The group, as written.
     * @param seed Its own seed.
     * @param x Its west edge.
     * @param z Its north edge.
     * @return Its placement, or why it doesn't fit there.
     */
    private Structures.Placement placeGroupAt(
            StructureSet set, Structure written, long seed, long x, long z) {
        final int across = written.group().across();
        final long midX = x + across / 2;
        final long midZ = z + across / 2;
        final Structure structure = fitter.styled(written, midX, midZ, set.maxY(), set.minY());
        final StructureGroup group = structure.group();
        final Random random = new Random(seed);
        final List<Structures.Instance> pieces = new ArrayList<>();
        final long anchor;
        if (group.center() != null) {
            final Structure center = group.center();
            final int turns = center.turns() ? random.nextInt(Template.TURNS) : 0;
            final long pieceSeed = random.nextLong();
            final int[] size = fitter.size(center, turns, pieceSeed);
            final StructureFitter.Fit fit =
                    fitter.fit(
                            center,
                            size,
                            turns,
                            midX - size[0] / 2,
                            midZ - size[2] / 2,
                            pieceSeed,
                            set.maxY(),
                            set.minY(),
                            set.biomes());
            if (fit.instance() == null) {
                return Structures.Placement.rejected("middle: " + fit.reason());
            }
            pieces.add(fit.instance());
            anchor = fit.instance().y() + center.ground();
        } else {
            anchor = fitter.ground(midX, midZ, set.maxY(), set.minY());
            if (anchor == Structures.NO_GROUND) {
                return Structures.Placement.rejected("no ground");
            }
            if (anchor == Structures.UNDER_WATER) {
                return Structures.Placement.rejected("under water");
            }
            final String biome = fitter.biome(midX, anchor, midZ);
            if (!set.biomes().contains(biome)) {
                return Structures.Placement.rejected("biome " + biome);
            }
        }
        final int count =
                group.minCount() + random.nextInt(group.maxCount() - group.minCount() + 1);
        int placed = 0;
        for (int i = 0; i < count; ++i) {
            final Structure piece =
                    i < group.always().size()
                            ? group.always().get(i)
                            : group.pick(random.nextDouble());
            final long pieceSeed = random.nextLong();
            for (int tries = 0; tries < PIECE_TRIES; ++tries) {
                final double angle = random.nextDouble() * 2 * Math.PI;
                final double radius =
                        group.minRadius()
                                + random.nextDouble() * (group.maxRadius() - group.minRadius());
                final long pieceX = midX + Math.round(radius * Math.cos(angle));
                final long pieceZ = midZ + Math.round(radius * Math.sin(angle));
                final int turns = piece.turns() ? facing(midX - pieceX, midZ - pieceZ) : 0;
                final int[] size = fitter.size(piece, turns, pieceSeed);
                final long px = pieceX - size[0] / 2;
                final long pz = pieceZ - size[2] / 2;
                if (overlaps(pieces, px, pz, size, group.gap())) {
                    continue;
                }
                final StructureFitter.Fit fit =
                        fitter.fit(
                                piece,
                                size,
                                turns,
                                px,
                                pz,
                                pieceSeed,
                                anchor + structure.maxStep(),
                                anchor - structure.maxStep(),
                                null);
                if (fit.instance() != null) {
                    pieces.add(fit.instance());
                    ++placed;
                    break;
                }
            }
        }
        if (placed < group.minCount()) {
            return Structures.Placement.rejected(
                    placed == 1 ? "only 1 piece fits" : "only " + placed + " pieces fit");
        }

        if (pieces.isEmpty()) {
            return Structures.Placement.rejected("no pieces fit");
        }

        // Everything it changes: its pieces, and the paths between them
        final Footprint middleBox = pieces.getFirst().bounds();
        Footprint box =
                new Footprint(
                        middleBox.minX(),
                        anchor - structure.maxStep() - PATH_SLACK - 1,
                        middleBox.minZ(),
                        middleBox.maxX(),
                        anchor + structure.maxStep() + PATH_SLACK,
                        middleBox.maxZ());
        for (Structures.Instance piece : pieces) {
            box = box.union(piece.bounds());
        }
        final Footprint bounds = box.widened(StructureGroup.MAX_PATH_WIDTH);

        // Paths from every door to the middle
        final List<Structures.Lane> lanes = new ArrayList<>();
        if (group.path() != null && group.center() != null) {
            final Structures.Instance middle = pieces.getFirst();
            final long endX = middle.x() + middle.sizeX() / 2;
            final long endZ = middle.z() + middle.sizeZ() / 2;
            for (int p = 1; p < pieces.size(); ++p) {
                lanes.add(
                        doorPath(
                                pieces.get(p),
                                p,
                                0,
                                endX,
                                endZ,
                                anchor,
                                group.pathWidth(),
                                group.path(),
                                structure.maxStep() + PATH_SLACK,
                                pathWorks(group)));
            }
        }
        return Structures.Placement.whole(
                structure, pieces, lanes, bounds, bounds.cleared(structure.clearance()));
    }

    /**
     * Fit a road's stop beside it: a structure turned to face the road, on the ground near a spot,
     * with a path from its door to the road's edge.
     *
     * @param written What stands there, as written; not a group or village.
     * @param turns How many quarter turns, so its front faces the road.
     * @param midX The spot's x, about where its middle goes.
     * @param midZ The spot's z.
     * @param edge Where its path meets the road: x, the bed's height, z.
     * @param width How wide its path is.
     * @param block What its path is made of.
     * @param seed Its own seed.
     * @return Its placement, or why it doesn't fit there.
     */
    Structures.Placement placeStop(
            @NonNull Structure written,
            int turns,
            long midX,
            long midZ,
            long @NonNull [] edge,
            int width,
            @NonNull Block block,
            long seed) {
        final Structure structure =
                fitter.styled(written, midX, midZ, edge[1] + STOP_REACH, edge[1] - STOP_REACH);
        final int[] size = fitter.size(structure, turns, seed);
        final long x = midX - size[0] / 2;
        final long z = midZ - size[2] / 2;
        final StructureFitter.Fit fit =
                fitter.fit(
                        structure,
                        size,
                        turns,
                        x,
                        z,
                        seed,
                        edge[1] + STOP_REACH,
                        edge[1] - STOP_REACH,
                        null);
        if (fit.instance() == null) {
            return Structures.Placement.rejected(fit.reason());
        }
        final Structures.Instance piece = fit.instance();
        final Structures.Lane lane =
                doorPath(
                        piece,
                        0,
                        -1,
                        edge[0],
                        edge[2],
                        edge[1],
                        width,
                        block,
                        structure.maxStep() + PATH_SLACK,
                        null);
        final Footprint bounds = piece.bounds().union(lane.bounds());
        return Structures.Placement.whole(
                structure,
                List.of(piece),
                List.of(lane),
                bounds,
                bounds.cleared(structure.clearance()));
    }

    /**
     * A path from a piece's door, or its middle if it has none, to a point.
     *
     * @param piece The piece.
     * @param index Its index among its structure's pieces.
     * @param to The piece the path stops at when it reaches it, or -1 for none.
     * @param endX Where it goes: x.
     * @param endZ Where it goes: z.
     * @param endY The ground's height there.
     * @param width How wide it is.
     * @param block What it is made of.
     * @param slack How far above and below its ends' heights it looks for the ground.
     * @param works How it gets over rough ground, or null to lie on it.
     * @return The path.
     */
    static Structures.Lane doorPath(
            Structures.Instance piece,
            int index,
            int to,
            long endX,
            long endZ,
            long endY,
            int width,
            Block block,
            int slack,
            LaneWorks works) {
        final int cut = works == null ? 0 : works.maxCut() + 1;
        final long low = Math.min(endY, piece.y()) - slack - cut - 1;
        final long high = Math.max(endY, piece.y() + piece.sizeY()) + slack + cut;
        // It may bend around what stands between its end and the side its door is on
        final int front = (2 + piece.turns()) % Template.TURNS;
        final long eastX = piece.x() + piece.sizeX() - 1L;
        final long southZ = piece.z() + piece.sizeZ() - 1L;
        final long fromX = LanePaver.wayX(front) > 0 ? eastX : piece.x();
        final long toX = LanePaver.wayX(front) < 0 ? piece.x() : eastX;
        final long fromZ = LanePaver.wayZ(front) > 0 ? southZ : piece.z();
        final long toZ = LanePaver.wayZ(front) < 0 ? piece.z() : southZ;
        final int bend = LanePaver.BEND + width;
        final Footprint bounds =
                new Footprint(
                        Math.min(Math.min(endX, fromX) - bend, piece.bounds().minX() - width),
                        low,
                        Math.min(Math.min(endZ, fromZ) - bend, piece.bounds().minZ() - width),
                        Math.max(Math.max(endX, toX) + bend, piece.bounds().maxX() + width),
                        high,
                        Math.max(Math.max(endZ, toZ) + bend, piece.bounds().maxZ() + width));
        return new Structures.Lane(
                index,
                to,
                new long[] {endX},
                new long[] {endZ},
                new long[] {endY},
                width,
                block,
                slack,
                false,
                works,
                new boolean[1],
                bounds);
    }

    /**
     * How a group's paths climb.
     *
     * @param group The group.
     * @return Their works, or null if they have no steps.
     */
    private static LaneWorks pathWorks(StructureGroup group) {
        return group.steps() == null
                ? null
                : new LaneWorks(group.steps(), group.path(), null, null, 0, GROUP_CUT);
    }

    /**
     * The quarter turns that face a structure's front, its south side as saved, toward a point.
     *
     * @param dx How far east the point is.
     * @param dz How far south the point is.
     * @return The turns, clockwise.
     */
    static int facing(long dx, long dz) {
        if (Math.abs(dx) > Math.abs(dz)) {
            return dx > 0 ? 3 : 1;
        }
        return dz >= 0 ? 0 : 2;
    }

    /**
     * Whether a box would come within a gap of any piece already placed.
     *
     * @param pieces The pieces.
     * @param x The box's west edge.
     * @param z The box's north edge.
     * @param size Its size.
     * @param gap How far apart they keep.
     * @return True if too close.
     */
    static boolean overlaps(List<Structures.Instance> pieces, long x, long z, int[] size, int gap) {
        final Footprint box = Footprint.area(x, z, x + size[0] - 1, z + size[2] - 1).widened(gap);
        for (Structures.Instance piece : pieces) {
            if (box.overlaps(piece.bounds())) {
                return true;
            }
        }
        return false;
    }
}
