package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * The structures layer: structure sets place at most one structure in each of their cells, fit it
 * to the ground and stamp it into every chunk it reaches. See the Features and Structures design
 * doc.
 *
 * <ol>
 *   <li>Each cell rolls whether it tries, which structure, how it turns and where it starts, from
 *       {@code hash(seed, set, cell)}. It starts far enough in from the cell's east and south edges
 *       that neighboring cells' structures never touch.
 *   <li>Its anchor is the top of the ground in its middle column, the first open position with
 *       solid ground under it looking down from the top of the set's height range. The anchor must
 *       be in one of the set's biomes, with open air above it.
 *   <li>Every column of its footprint finds its own ground near the anchor's height. Ground that
 *       rises or falls more than the structure allows, water, or more cutting and filling than its
 *       budget rejects it. Otherwise it fills under itself down to the ground with its foundation
 *       and clears the ground above itself.
 * </ol>
 *
 * <p>A group places several structures together: its middle piece is placed as above, and the
 * others are put in a ring around it, each turned to face the middle and fitted to its own ground
 * near the middle's height. Paths run from their doors to the middle.
 *
 * <p>Where a {@link SettlementStyle} is for the biome a structure's middle stands in, the structure
 * and everything it places are built in that style.
 *
 * <p>A village places its middle piece the same way, then walks lanes out from it over the ground,
 * with side lanes off them, and lines both sides of every lane with houses facing it, nearest the
 * middle first, then its outskirts past them. Each piece and each lane is laid out on its own, the
 * first time a chunk it reaches needs it, and later layers keep out of each one's footprint rather
 * than the whole village's.
 *
 * <p>Its terrain edits are blocks in its own layout, inside its footprint. The layers after it keep
 * out of that footprint, so they never stand on ground a structure changed. Candidates look at the
 * ground as the terrain and block rules make it, through chunks generated to {@link
 * Stage#BLOCK_RULES}, so every chunk sees the same structures whichever is generated first.
 *
 * <p>This class keeps what each cell holds and finds what reaches a chunk. {@link StructurePlanner}
 * and {@link VillagePlanner} work out what a cell holds, {@link StructureFitter} fits it to the
 * ground, and {@link StructureLayer} turns it into blocks.
 */
final class Structures {

    /** How many cells' placements to keep. */
    private static final int CELL_CAPACITY = 16_384;

    /** How many pieces' and lanes' layouts to keep. */
    private static final int LAYOUT_CAPACITY = 8192;

    /** Bits dropped to turn a hash into a fraction with a double's precision. */
    private static final int UNIT_SHIFT = 11;

    /** One over 2^53. */
    private static final double UNIT_SCALE = 0x1.0p-53;

    /** Salt for whether a cell tries. */
    private static final long SALT_CHANCE = 1;

    /** Salt for which structure. */
    private static final long SALT_PICK = 2;

    /** A column with no ground in the heights looked at. */
    static final long NO_GROUND = Long.MIN_VALUE;

    /** A column whose ground is under water. */
    static final long UNDER_WATER = Long.MIN_VALUE + 1;

    /**
     * A structure set's cell.
     *
     * @param set The set's index.
     * @param x The cell's x.
     * @param z The cell's z.
     */
    record CellKey(int set, long x, long z) {}

    /**
     * A structure that fits where it was placed.
     *
     * @param structure What it is.
     * @param sizeX Its template's size west to east, turned.
     * @param sizeY Its template's height.
     * @param sizeZ Its template's size north to south, turned.
     * @param turns How many quarter turns, clockwise.
     * @param x The west edge of its template.
     * @param y The bottom of its template.
     * @param z The north edge of its template.
     * @param grounds Each footprint column's ground: the first open position, x fastest.
     * @param seed Its own seed.
     * @param bounds Every block it changes.
     * @param footprint Where later layers keep away: its bounds and clearance.
     */
    record Instance(
            Structure structure,
            int sizeX,
            int sizeY,
            int sizeZ,
            int turns,
            long x,
            long y,
            long z,
            long[] grounds,
            long seed,
            Footprint bounds,
            Footprint footprint) {}

    /**
     * A path or lane laid over the top of the ground through some points, around the pieces of its
     * structure.
     *
     * @param from The piece whose door it starts from, or -1 to start at its first point.
     * @param to The piece it stops at when it reaches it, or -1 to run to its last point.
     * @param xs Its points' x.
     * @param zs Its points' z.
     * @param ys The ground's height at each point, about which it looks for the ground.
     * @param width How wide it is, in blocks.
     * @param block What it is made of.
     * @param slack How far above and below its points' heights it looks for the ground.
     * @param round Whether it levels and paves every column within half its width of its one point
     *     at that point's height, as a town's square, instead of running through its points.
     * @param works How it gets over rough ground and water, or null to lie on the ground.
     * @param decks Whether the stretch up to each of its points is a bridge.
     * @param bounds Every block it can change.
     */
    record Lane(
            int from,
            int to,
            long[] xs,
            long[] zs,
            long[] ys,
            int width,
            Block block,
            int slack,
            boolean round,
            LaneWorks works,
            boolean[] decks,
            Footprint bounds) {}

    /**
     * One piece or lane of a cell, laid out on its own.
     *
     * @param cell The cell.
     * @param part The piece's index, or a lane's index plus one, negated.
     */
    record PartKey(CellKey cell, int part) {}

    /**
     * What a cell holds: a structure, or why it has none.
     *
     * @param structure What it holds, or null.
     * @param pieces The pieces fitted to the ground: the structure itself, or a group's or
     *     village's middle first and then the rest; empty when the cell holds nothing.
     * @param lanes Its paths and lanes, laid over the ground.
     * @param bounds Every block it changes, or null.
     * @param footprint Its bounds and clearance, which later sets' structures keep out of, or null.
     * @param parts Where later layers keep away: its footprint, or each of a village's pieces' and
     *     lanes' own.
     * @param reason Why there is none, or null.
     */
    record Placement(
            Structure structure,
            List<Instance> pieces,
            List<Lane> lanes,
            Footprint bounds,
            Footprint footprint,
            List<Footprint> parts,
            String reason) {

        /** A cell that doesn't try. */
        static final Placement NONE = rejected("no roll");

        /**
         * A cell that holds nothing.
         *
         * @param reason Why.
         * @return The placement.
         */
        static Placement rejected(String reason) {
            return new Placement(null, List.of(), List.of(), null, null, List.of(), reason);
        }

        /**
         * A cell that holds one structure, its footprint whole.
         *
         * @param structure What it holds.
         * @param pieces Its pieces.
         * @param lanes Its paths.
         * @param bounds Every block it changes.
         * @param footprint Its bounds and clearance.
         * @return The placement.
         */
        static Placement whole(
                Structure structure,
                List<Instance> pieces,
                List<Lane> lanes,
                Footprint bounds,
                Footprint footprint) {
            return new Placement(
                    structure,
                    List.copyOf(pieces),
                    List.copyOf(lanes),
                    bounds,
                    footprint,
                    List.of(footprint),
                    null);
        }

        /**
         * The structure fitted to the ground, or a group's first piece.
         *
         * @return The piece, or null when the cell holds nothing.
         */
        Instance instance() {
            return pieces.isEmpty() ? null : pieces.getFirst();
        }
    }

    /** The structure sets, in order. */
    private final List<StructureSet> sets;

    /** The farthest any set's structure reaches across from its cell's corner, by set. */
    private final int[] reach;

    /** The widest clearance any set's structure keeps, by set, which also reaches the other way. */
    private final int[] clearances;

    /** Finds what the terrain and fluids make a position. */
    @FunctionalInterface
    interface ShapeAt {
        /**
         * The block at a position, as the terrain and fluids make it.
         *
         * @param x The x.
         * @param y The y.
         * @param z The z.
         * @return Air, a fluid's block, or some solid block, not necessarily the one the block
         *     rules choose.
         */
        Block block(long x, long y, long z);
    }

    /** Finds the biome at a position. */
    @FunctionalInterface
    interface BiomeAt {
        /**
         * The biome at a position.
         *
         * @param x The x.
         * @param y The y.
         * @param z The z.
         * @return The biome's ID.
         */
        String biome(long x, long y, long z);
    }

    /** Fits structures to the ground, in the style of the biome they stand in. */
    private final StructureFitter fitter;

    /** Works out what each cell holds. */
    private final StructurePlanner planner;

    /** Turns pieces and lanes into blocks. */
    private final StructureLayer layer;

    /** Each cell's placement. */
    private final ComputeCache<CellKey, Placement> placements =
            new ComputeCache<>(CELL_CAPACITY, this::place);

    /** Each piece's and lane's blocks, by chunk. */
    private final ComputeCache<PartKey, Map<ChunkPos, ChunkParts.Part>> layouts =
            new ComputeCache<>(LAYOUT_CAPACITY, this::layout);

    /** The roads between the settlements, or null if there are none. */
    private final Roads roads;

    /** The lowest any set's structure can change a block, by set. */
    private final int[] bottoms;

    /** The highest any set's structure can change a block, by set. */
    private final int[] tops;

    /**
     * Set up the layer.
     *
     * @param sets The structure sets, in order.
     * @param base Finds a chunk generated to the block rules stage.
     * @param fluidBlocks The names of blocks fluids fill with.
     */
    Structures(
            @NonNull List<StructureSet> sets,
            @NonNull Function<ChunkPos, Chunk> base,
            @NonNull Set<String> fluidBlocks) {
        this(sets, base, fluidBlocks, List.of(), null);
    }

    /**
     * Set up the layer, with roads between its settlements.
     *
     * @param sets The structure sets, in order.
     * @param base Finds a chunk generated to the block rules stage.
     * @param fluidBlocks The names of blocks fluids fill with.
     * @param roadKinds The kinds of road, in order; empty for none.
     * @param probe Where the ground is roughly, for finding it quickly and for the roads; or null.
     */
    Structures(
            @NonNull List<StructureSet> sets,
            @NonNull Function<ChunkPos, Chunk> base,
            @NonNull Set<String> fluidBlocks,
            @NonNull List<RoadKind> roadKinds,
            TerrainProbe probe) {
        this(
                sets,
                base,
                (x, y, z) ->
                        base.apply(ChunkPos.containing(x, y, z))
                                .getBlock(
                                        (int) x & (World.CHUNK_SIZE - 1),
                                        (int) y & (World.CHUNK_SIZE - 1),
                                        (int) z & (World.CHUNK_SIZE - 1)),
                null,
                fluidBlocks,
                roadKinds,
                probe,
                List.of());
    }

    /**
     * Set up the layer, with roads between its settlements, fitting structures to cheaper chunks.
     *
     * @param sets The structure sets, in order.
     * @param base Finds a chunk generated to the block rules stage, for the roads.
     * @param shape Finds what the terrain and fluids make a position, for fitting structures.
     * @param biomeAt Finds the biome at a position; null to read it from the chunks {@code base}
     *     finds.
     * @param fluidBlocks The names of blocks fluids fill with.
     * @param roadKinds The kinds of road, in order; empty for none.
     * @param probe Where the ground is roughly, for finding it quickly and for the roads; or null.
     * @param styles How structures look in some biomes; no two share a biome.
     */
    Structures(
            @NonNull List<StructureSet> sets,
            @NonNull Function<ChunkPos, Chunk> base,
            @NonNull ShapeAt shape,
            BiomeAt biomeAt,
            @NonNull Set<String> fluidBlocks,
            @NonNull List<RoadKind> roadKinds,
            TerrainProbe probe,
            @NonNull List<SettlementStyle> styles) {
        this.sets = List.copyOf(sets);
        fitter = new StructureFitter(this.sets, base, shape, biomeAt, fluidBlocks, probe);
        planner = new StructurePlanner(this, fitter, probe);
        layer = new StructureLayer(fitter);
        reach = new int[sets.size()];
        clearances = new int[sets.size()];
        for (int s = 0; s < sets.size(); ++s) {
            final StructureSet set = sets.get(s);
            int most = 0;
            for (Structure structure : set.structures()) {
                fitter.turnTemplates(structure);
                structure.members().forEach(fitter::turnTemplates);
                most =
                        Math.max(
                                most,
                                Math.max(structure.largestX(), structure.largestZ())
                                        + structure.clearance());
            }
            reach[s] = set.spacing() + most;
            clearances[s] =
                    set.structures().stream().mapToInt(Structure::clearance).max().orElse(0);
        }
        for (RoadKind kind : roadKinds) {
            if (kind.stops() != null) {
                for (Structure structure : kind.stops().structures()) {
                    fitter.turnTemplates(structure);
                    structure.members().forEach(fitter::turnTemplates);
                }
            }
        }
        fitter.styleAll(styles, roadKinds);
        bottoms = new int[sets.size()];
        tops = new int[sets.size()];
        for (int s = 0; s < sets.size(); ++s) {
            bottoms[s] = sets.get(s).minY() - lowest(sets.get(s));
            tops[s] = sets.get(s).maxY() + highest(sets.get(s));
        }
        roads =
                roadKinds.isEmpty() || probe == null
                        ? null
                        : new Roads(roadKinds, this, probe, base, fluidBlocks);
    }

    /**
     * The roads between the settlements.
     *
     * @return The road layer, or null if there are none.
     */
    Roads roads() {
        return roads;
    }

    /**
     * What fits structures to the ground.
     *
     * @return The fitter.
     */
    StructureFitter fitter() {
        return fitter;
    }

    /**
     * What works out where structures go.
     *
     * @return The planner.
     */
    StructurePlanner planner() {
        return planner;
    }

    /**
     * What turns pieces and lanes into blocks.
     *
     * @return The layer.
     */
    StructureLayer layer() {
        return layer;
    }

    /**
     * Stamp every structure that reaches a chunk into it, over whatever is there.
     *
     * @param chunk The chunk, generated to the block rules stage.
     * @param pos Where it is.
     */
    void stamp(@NonNull Chunk chunk, @NonNull ChunkPos pos) {
        stamp(chunk, pos, true);
    }

    /**
     * Stamp every structure that reaches a chunk into it, over whatever is there.
     *
     * @param chunk The chunk, generated to the block rules stage.
     * @param pos Where it is.
     * @param withRoads Whether the roads go in too; without them, nothing waits on routing.
     */
    void stamp(@NonNull Chunk chunk, @NonNull ChunkPos pos, boolean withRoads) {
        // Roads first, so a settlement's own blocks win where they meet
        if (roads != null && withRoads) {
            roads.stamp(chunk, pos);
        }
        for (int s = 0; s < sets.size(); ++s) {
            forEachCell(
                    s,
                    pos,
                    (key, placement) -> {
                        if (!placement.bounds().reaches(pos)) {
                            return;
                        }
                        for (int l = 0; l < placement.lanes().size(); ++l) {
                            if (placement.lanes().get(l).bounds().reaches(pos)) {
                                stampPart(chunk, pos, new PartKey(key, -(l + 1)));
                            }
                        }
                        for (int p = 0; p < placement.pieces().size(); ++p) {
                            if (placement.pieces().get(p).bounds().reaches(pos)) {
                                stampPart(chunk, pos, new PartKey(key, p));
                            }
                        }
                    });
        }
    }

    /**
     * Stamp one piece's or lane's blocks into a chunk.
     *
     * @param chunk The chunk.
     * @param pos Where it is.
     * @param key The piece or lane.
     */
    private void stampPart(Chunk chunk, ChunkPos pos, PartKey key) {
        final ChunkParts.Part part = layouts.get(key).get(pos);
        if (part != null) {
            part.stamp(chunk);
        }
    }

    /**
     * The footprints that reach a chunk, which later layers keep out of.
     *
     * @param pos The chunk.
     * @return The footprints; usually empty.
     */
    List<Footprint> footprints(@NonNull ChunkPos pos) {
        return footprints(pos, true);
    }

    /**
     * The footprints that reach a chunk, which later layers keep out of.
     *
     * @param pos The chunk.
     * @param withRoads Whether the roads' footprints are among them.
     * @return The footprints; usually empty.
     */
    List<Footprint> footprints(@NonNull ChunkPos pos, boolean withRoads) {
        final List<Footprint> out = new ArrayList<>(0);
        for (int s = 0; s < sets.size(); ++s) {
            forEachCell(
                    s,
                    pos,
                    (key, placement) -> {
                        if (!placement.footprint().reaches(pos)) {
                            return;
                        }
                        for (Footprint part : placement.parts()) {
                            if (part.reaches(pos)) {
                                out.add(part);
                            }
                        }
                    });
        }
        if (roads != null && withRoads) {
            roads.footprints(pos, out);
        }
        return out;
    }

    /**
     * The boxes of every structure's pieces that reach across an area, for roads to keep out of.
     *
     * @param area The area; its heights are ignored.
     * @return The pieces' bounds.
     */
    List<Footprint> pieceBounds(@NonNull Footprint area) {
        final List<Footprint> out = new ArrayList<>();
        for (int s = 0; s < sets.size(); ++s) {
            for (CellKey cell : triedCells(s, area)) {
                for (Instance piece : placements.get(cell).pieces()) {
                    if (piece.bounds().overlaps(area)) {
                        out.add(piece.bounds());
                    }
                }
            }
        }
        return out;
    }

    /**
     * A set's cells that try a structure which could reach an area, before fitting any of them to
     * the ground. A structure starts inside its cell and reaches east and south from there.
     *
     * @param set The set's index.
     * @param area The area; its heights are ignored.
     * @return The cells, west to east in rows from north to south.
     */
    List<CellKey> triedCells(int set, @NonNull Footprint area) {
        final int spacing = sets.get(set).spacing();
        final long lowX = Math.floorDiv(area.minX() - reach[set], spacing);
        final long highX = Math.floorDiv(area.maxX(), spacing);
        final long highZ = Math.floorDiv(area.maxZ(), spacing);
        final List<CellKey> out = new ArrayList<>(0);
        for (long cz = Math.floorDiv(area.minZ() - reach[set], spacing); cz <= highZ; ++cz) {
            for (long cx = lowX; cx <= highX; ++cx) {
                if (rolled(set, cx, cz) != null) {
                    out.add(new CellKey(set, cx, cz));
                }
            }
        }
        return out;
    }

    /**
     * Whether a position, or anything within some distance of it across, is in any structure's
     * footprint.
     *
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @param reach How far across around it to look, in blocks.
     * @return True if a later layer must keep away.
     */
    boolean covers(long x, long y, long z, int reach) {
        return covers(x, y, z, reach, true);
    }

    /**
     * Whether a position, or anything within some distance of it across, is in any structure's
     * footprint.
     *
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @param reach How far across around it to look, in blocks.
     * @param withRoads Whether the roads' footprints count.
     * @return True if a later layer must keep away.
     */
    boolean covers(long x, long y, long z, int reach, boolean withRoads) {
        final long lowX = Math.floorDiv(x - reach, World.CHUNK_SIZE);
        final long highX = Math.floorDiv(x + reach, World.CHUNK_SIZE);
        final long lowZ = Math.floorDiv(z - reach, World.CHUNK_SIZE);
        final long highZ = Math.floorDiv(z + reach, World.CHUNK_SIZE);
        final long cy = Math.floorDiv(y, World.CHUNK_SIZE);
        for (long cz = lowZ; cz <= highZ; ++cz) {
            for (long cx = lowX; cx <= highX; ++cx) {
                for (Footprint footprint :
                        footprints(new ChunkPos((int) cx, (int) cy, (int) cz), withRoads)) {
                    if (footprint.widened(reach).contains(x, y, z)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * What a set's cell holds, for tests and the command line tools.
     *
     * @param set The set's index.
     * @param cellX The cell's x.
     * @param cellZ The cell's z.
     * @return The placement.
     */
    Placement placement(int set, long cellX, long cellZ) {
        return placements.get(new CellKey(set, cellX, cellZ));
    }

    /**
     * Which structure a set's cell would try, from its rolls alone, without fitting it to the
     * ground: cheap, for searches that only want to fit the cells that could hold what they look
     * for.
     *
     * @param set The set's index.
     * @param cellX The cell's x.
     * @param cellZ The cell's z.
     * @return The structure it tries, or null if it doesn't try one.
     */
    Structure rolled(int set, long cellX, long cellZ) {
        final StructureSet structureSet = sets.get(set);
        final long hash = cellHash(structureSet, cellX, cellZ);
        if (unit(hash, SALT_CHANCE) >= structureSet.chance()) {
            return null;
        }
        return structureSet.pick(unit(hash, SALT_PICK));
    }

    /**
     * The farthest a set's structure reaches across from its cell's corner.
     *
     * @param set The set's index.
     * @return The distance, in blocks.
     */
    int reach(int set) {
        return reach[set];
    }

    /**
     * A cell's hash, which all its rolls come from.
     *
     * @param set The set.
     * @param cellX The cell's x.
     * @param cellZ The cell's z.
     * @return The hash.
     */
    static long cellHash(StructureSet set, long cellX, long cellZ) {
        return WorldgenHash.combine(set.salt(), WorldgenHash.combine(cellX, cellZ));
    }

    /**
     * How many households live in a piece: its building's, by how many storeys it was rolled; none
     * in a template.
     *
     * @param instance The piece.
     * @return The households.
     */
    static int households(@NonNull Instance instance) {
        final BuildingPlan plan = instance.structure().building();
        if (plan == null) {
            return 0;
        }
        return plan.householdsIn(Buildings.size(plan, instance.seed()).storeys());
    }

    /**
     * How many households live in a placement's pieces.
     *
     * @param placement The placement.
     * @return The households.
     */
    static int households(@NonNull Placement placement) {
        int total = 0;
        for (Instance piece : placement.pieces()) {
            total += households(piece);
        }
        return total;
    }

    /**
     * The structure sets.
     *
     * @return The sets, in order.
     */
    List<StructureSet> sets() {
        return sets;
    }

    /**
     * What to do with a placement whose cell is near a chunk.
     *
     * @see Structures#forEachCell
     */
    @FunctionalInterface
    private interface CellAction {

        /**
         * Act on a placement.
         *
         * @param key Its cell.
         * @param placement The placement, which holds a structure.
         */
        void accept(CellKey key, Placement placement);
    }

    /**
     * Visit the placements of every cell of a set whose structure could reach a chunk.
     *
     * @param s The set's index.
     * @param pos The chunk.
     * @param action What to do with each placement.
     */
    private void forEachCell(int s, ChunkPos pos, CellAction action) {
        if (pos.blockY() + World.CHUNK_SIZE - 1 < bottoms[s] || pos.blockY() > tops[s]) {
            return;
        }
        // Clearance reaches west and north of a cell as well
        final Footprint area =
                Footprint.area(
                        pos.blockX(),
                        pos.blockZ(),
                        pos.blockX() + World.CHUNK_SIZE - 1L + reach[s],
                        pos.blockZ() + World.CHUNK_SIZE - 1L + reach[s]);
        for (CellKey key : triedCells(s, area)) {
            final Placement placement = placements.get(key);
            if (placement.structure() != null) {
                action.accept(key, placement);
            }
        }
    }

    /**
     * How far below its anchors a set's structures can reach.
     *
     * @param set The set.
     * @return The distance, in blocks.
     */
    private int lowest(StructureSet set) {
        int most = 0;
        for (Structure structure : fitter.inEveryStyle(set)) {
            most = Math.max(most, lowest(structure));
        }
        return most;
    }

    /**
     * How far below its anchor a structure can reach.
     *
     * @param structure The structure.
     * @return The distance, in blocks.
     */
    private static int lowest(Structure structure) {
        if (structure.village() != null) {
            int most = 0;
            for (Structure member : structure.members()) {
                most = Math.max(most, lowest(member));
            }
            return structure.maxStep()
                    + VillagePlanner.PLOT_STEP
                    + VillagePlanner.LANE_SLACK
                    + VillagePlanner.laneSlack(structure.village())
                    + most
                    + structure.clearance();
        }
        if (structure.group() != null) {
            int most = StructurePlanner.PATH_SLACK + StructurePlanner.GROUP_CUT + 2;
            for (Structure member : structure.group().members()) {
                most = Math.max(most, lowest(member));
            }
            return structure.maxStep() + most + structure.clearance();
        }
        return structure.ground()
                + structure.maxStep()
                + structure.foundationDepth()
                + structure.clearance()
                + 1;
    }

    /**
     * How far above its anchors a set's structures can reach.
     *
     * @param set The set.
     * @return The distance, in blocks.
     */
    private int highest(StructureSet set) {
        int most = 0;
        for (Structure structure : fitter.inEveryStyle(set)) {
            most = Math.max(most, highest(structure));
        }
        return most;
    }

    /**
     * How far above its anchor a structure can reach.
     *
     * @param structure The structure.
     * @return The distance, in blocks.
     */
    private static int highest(Structure structure) {
        if (structure.village() != null) {
            int most = 0;
            for (Structure member : structure.members()) {
                most = Math.max(most, highest(member));
            }
            return structure.maxStep()
                    + VillagePlanner.PLOT_STEP
                    + VillagePlanner.LANE_SLACK
                    + VillagePlanner.laneSlack(structure.village())
                    + most
                    + structure.clearance();
        }
        if (structure.group() != null) {
            int most = StructurePlanner.PATH_SLACK + StructurePlanner.GROUP_CUT + 1;
            for (Structure member : structure.group().members()) {
                most = Math.max(most, highest(member));
            }
            return structure.maxStep() + most + structure.clearance();
        }
        return structure.largestY()
                + structure.maxStep()
                + structure.carveHeight()
                + structure.clearance();
    }

    /**
     * Work out what a cell holds.
     *
     * @param key The cell.
     * @return Its placement.
     */
    private Placement place(CellKey key) {
        final Placement placement = planner.placeAlone(key);
        if (placement.structure() == null) {
            return placement;
        }
        final String near = nearEarlier(key.set(), placement.footprint());
        return near == null ? placement : Placement.rejected("too near " + near);
    }

    /**
     * Find the structure an earlier set placed that a footprint would overlap, since earlier sets
     * keep their places.
     *
     * @param set The later set's index.
     * @param footprint The later structure's footprint.
     * @return The earlier structure's ID, or null if none is in the way.
     */
    private String nearEarlier(int set, Footprint footprint) {
        for (int s = 0; s < set; ++s) {
            // One starting just past the footprint, to the east or south, can have it in its
            // clearance
            final Footprint area =
                    Footprint.area(
                            footprint.minX(),
                            footprint.minZ(),
                            footprint.maxX() + clearances[s],
                            footprint.maxZ() + clearances[s]);
            for (CellKey cell : triedCells(s, area)) {
                final Placement other = placements.get(cell);
                if (other.footprint() != null && other.footprint().intersects(footprint)) {
                    return other.structure().id();
                }
            }
        }
        return null;
    }

    /**
     * Lay out one piece's or lane's blocks, sorted by chunk.
     *
     * @param key The piece or lane.
     * @return Its blocks in each chunk it reaches.
     */
    private Map<ChunkPos, ChunkParts.Part> layout(PartKey key) {
        return layer.layout(placements.get(key.cell()), key.part());
    }

    /**
     * One of a cell's rolls, as a number from 0 up to 1.
     *
     * @param hash The cell's hash.
     * @param salt Which roll.
     * @return The roll.
     */
    static double unit(long hash, long salt) {
        return (WorldgenHash.mix64(hash ^ (salt * 0x9E37_79B9_7F4A_7C15L)) >>> UNIT_SHIFT)
                * UNIT_SCALE;
    }
}
