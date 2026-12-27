package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.DoubleFunction;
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

    /** Salt for how it turns. */
    private static final long SALT_TURN = 3;

    /** Salt for where it starts across. */
    private static final long SALT_X = 4;

    /** Salt for where it starts deep. */
    private static final long SALT_Z = 5;

    /** Salt for its own seed. */
    private static final long SALT_SEED = 6;

    /** A column with no ground in the heights looked at. */
    static final long NO_GROUND = Long.MIN_VALUE;

    /** A column whose ground is under water. */
    static final long UNDER_WATER = Long.MIN_VALUE + 1;

    /** How many places a group tries for each piece. */
    private static final int PIECE_TRIES = 12;

    /**
     * How far above and below the probe's answer the ground is looked for in chunks, in blocks: the
     * probe and chunks rarely disagree by more than the terrain lattice's height.
     */
    private static final int PROBE_WINDOW = 16;

    /** How many times wider the window is when the ground isn't in the first one. */
    private static final int PROBE_WIDER = 4;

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
    private static final int PATH_SLACK = 4;

    /** How far above and below the road a stop beside it looks for the ground, in blocks. */
    private static final int STOP_REACH = 16;

    /** The anchor a path starts from, at a piece's door. */
    static final String DOOR_ANCHOR = "door";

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
    private static final int LANE_SLACK = 3;

    /** The deepest a group's paths with steps are cut or banked, in blocks. */
    private static final int GROUP_CUT = 2;

    /** How far a village lane turns at most from one point to the next, in radians. */
    private static final double LANE_TURN = 0.12;

    /** How far a village lane turns at most to get around something in its way, in radians. */
    private static final double LANE_DETOUR = 0.8;

    /** The turns a village lane tries, in order, when the way ahead is blocked. */
    private static final double[] DETOURS = {0, 0.4, -0.4, 0.8, -0.8};

    /** How far a village lane bends at most from the way it set out, in radians. */
    private static final double LANE_BEND = 0.6;

    /** How far a village piece's anchor may be from its lane's height, past its own steps. */
    private static final int PLOT_STEP = 4;

    /** How many sites in its cell a village tries, keeping the first where it fits. */
    private static final int VILLAGE_SITES = 6;

    /** How far apart the salts of a village's sites' rolls are. */
    private static final long SALT_SITE = 16;

    /** How many times a village tries to fit each house or outskirt it wants, at most. */
    private static final int FITS_PER_PIECE = 3;

    /** How many more times a village may try to fit pieces, past that. */
    private static final int EXTRA_FITS = 40;

    /** The most a town square cuts or fills a column to bring it to the square's height. */
    private static final int SQUARE_SLACK = 8;

    /** How many rings of steps a town square may have around it, up or down to the ground. */
    private static final int SQUARE_RINGS = 8;

    /** How far above and below a town square's height it looks for the ground. */
    private static final int SQUARE_REACH = SQUARE_SLACK + SQUARE_RINGS;

    /** How far apart columns are sampled to find a town square's height. */
    private static final int SQUARE_SAMPLE = 2;

    /** How far past a town square's edge houses keep. */
    private static final int SQUARE_MARGIN = 2;

    /**
     * A structure set's cell.
     *
     * @param set The set's index.
     * @param x The cell's x.
     * @param z The cell's z.
     */
    record CellKey(int set, long x, long z) {}

    /**
     * A box of blocks, inclusive.
     *
     * @param minX The least x.
     * @param minY The least y.
     * @param minZ The least z.
     * @param maxX The greatest x.
     * @param maxY The greatest y.
     * @param maxZ The greatest z.
     */
    record Footprint(long minX, long minY, long minZ, long maxX, long maxY, long maxZ) {

        /**
         * Whether a position is inside.
         *
         * @param x The x.
         * @param y The y.
         * @param z The z.
         * @return True if inside.
         */
        boolean contains(long x, long y, long z) {
            return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
        }

        /**
         * Whether it shares any column with another box, whatever their heights.
         *
         * @param other The other box.
         * @return True if so.
         */
        boolean overlaps(@NonNull Footprint other) {
            return maxX >= other.minX
                    && minX <= other.maxX
                    && maxZ >= other.minZ
                    && minZ <= other.maxZ;
        }

        /**
         * Whether it reaches a chunk.
         *
         * @param pos The chunk.
         * @return True if they overlap.
         */
        boolean reaches(ChunkPos pos) {
            return maxX >= pos.blockX()
                    && minX < pos.blockX() + World.CHUNK_SIZE
                    && maxY >= pos.blockY()
                    && minY < pos.blockY() + World.CHUNK_SIZE
                    && maxZ >= pos.blockZ()
                    && minZ < pos.blockZ() + World.CHUNK_SIZE;
        }
    }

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

    /**
     * A structure fitted to the ground, or why it didn't fit.
     *
     * @param instance The structure, or null.
     * @param reason Why it didn't fit, or null.
     */
    private record Fit(Instance instance, String reason) {}

    /**
     * An instance's blocks in one chunk.
     *
     * @param indices Each block's index in the chunk.
     * @param blocks The blocks, air included.
     */
    record Part(int[] indices, Block[] blocks) {}

    /** The structure sets, in order. */
    private final List<StructureSet> sets;

    /** Each structure's template in each turn. */
    private final Map<Structure, Template[]> turned = new IdentityHashMap<>();

    /** The farthest any set's structure reaches across from its cell's corner, by set. */
    private final int[] reach;

    /** Chunks generated to the block rules stage. */
    private final Function<ChunkPos, Chunk> base;

    /**
     * Where the air, fluid and solid ground are, which is all a fit needs: no block rules or
     * biomes.
     */
    private final ShapeAt shape;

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

    /** The biome at a position, as generating its chunk chooses it. */
    private final BiomeAt biomeAt;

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

    /** The blocks fluids fill with, which aren't ground. */
    private final Set<String> fluidBlocks;

    /** Each cell's placement. */
    private final ComputeCache<CellKey, Placement> placements =
            new ComputeCache<>(CELL_CAPACITY, this::place);

    /** Each piece's and lane's blocks, by chunk. */
    private final ComputeCache<PartKey, Map<ChunkPos, Part>> layouts =
            new ComputeCache<>(LAYOUT_CAPACITY, this::layout);

    /** The roads between the settlements, or null if there are none. */
    private final Roads roads;

    /** Where the ground is roughly, so a cell can look for it over thousands of blocks; or null. */
    private final TerrainProbe probe;

    /** Each biome's structures in its style, by the structures as written; none in most biomes. */
    private final Map<String, Map<Structure, Structure>> styled = new HashMap<>();

    /** The style each structure that has one is in. */
    private final Map<Structure, String> styleNames = new IdentityHashMap<>();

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
        this.base = base;
        this.shape = shape;
        this.biomeAt = biomeAt;
        this.fluidBlocks = Set.copyOf(fluidBlocks);
        reach = new int[sets.size()];
        for (int s = 0; s < sets.size(); ++s) {
            final StructureSet set = sets.get(s);
            int most = 0;
            for (Structure structure : set.structures()) {
                turnTemplates(structure);
                structure.members().forEach(this::turnTemplates);
                most =
                        Math.max(
                                most,
                                Math.max(structure.largestX(), structure.largestZ())
                                        + structure.clearance());
            }
            reach[s] = set.spacing() + most;
        }
        for (RoadKind kind : roadKinds) {
            if (kind.stops() != null) {
                for (Structure structure : kind.stops().structures()) {
                    turnTemplates(structure);
                    structure.members().forEach(this::turnTemplates);
                }
            }
        }
        styleAll(styles, roadKinds);
        bottoms = new int[sets.size()];
        tops = new int[sets.size()];
        for (int s = 0; s < sets.size(); ++s) {
            bottoms[s] = sets.get(s).minY() - lowest(sets.get(s));
            tops[s] = sets.get(s).maxY() + highest(sets.get(s));
        }
        this.probe = probe;
        roads =
                roadKinds.isEmpty() || probe == null
                        ? null
                        : new Roads(roadKinds, this, probe, base, fluidBlocks);
    }

    /**
     * Make every structure's copy in each style, and keep their templates turned.
     *
     * @param styles The styles.
     * @param roadKinds The kinds of road, whose stops have styles too.
     */
    private void styleAll(List<SettlementStyle> styles, List<RoadKind> roadKinds) {
        final List<Structure> all = new ArrayList<>();
        sets.forEach(set -> all.addAll(set.structures()));
        for (RoadKind kind : roadKinds) {
            if (kind.stops() != null) {
                all.addAll(kind.stops().structures());
            }
        }
        for (SettlementStyle style : styles) {
            final Map<Structure, Structure> copies = style.apply(all);
            for (Structure copy : copies.values()) {
                turnTemplates(copy);
                styleNames.put(copy, style.id());
            }
            style.biomes().forEach(biome -> styled.put(biome, copies));
        }
    }

    /**
     * A structure as it is built in the biome where its middle stands.
     *
     * @param structure The structure.
     * @param midX Its middle's x.
     * @param midZ Its middle's z.
     * @param from The highest its anchor may be.
     * @param to The lowest its anchor may be.
     * @return Its copy in the biome's style, or the structure itself where there is none.
     */
    private Structure styled(Structure structure, long midX, long midZ, long from, long to) {
        if (styled.isEmpty()) {
            return structure;
        }
        final long ground = ground(midX, midZ, from, to);
        if (ground == NO_GROUND || ground == UNDER_WATER) {
            return structure;
        }
        return styled.getOrDefault(biome(midX, ground, midZ), Map.of())
                .getOrDefault(structure, structure);
    }

    /**
     * The style a structure is in.
     *
     * @param structure The structure.
     * @return The style's ID, or null for none.
     */
    String styleOf(@NonNull Structure structure) {
        return styleNames.get(structure);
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
     * Keep a template structure's template in each turn.
     *
     * @param structure The structure.
     */
    private void turnTemplates(Structure structure) {
        if (structure.template() == null || turned.containsKey(structure)) {
            return;
        }
        final Template[] each = new Template[Template.TURNS];
        for (int turn = 0; turn < Template.TURNS; ++turn) {
            each[turn] = structure.template().turned(turn);
        }
        turned.put(structure, each);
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
        final Part part = layouts.get(key).get(pos);
        if (part != null) {
            write(chunk, part);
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
            final int spacing = sets.get(s).spacing();
            for (long cz = Math.floorDiv(area.minZ() - reach[s], spacing);
                    cz <= Math.floorDiv(area.maxZ(), spacing);
                    ++cz) {
                for (long cx = Math.floorDiv(area.minX() - reach[s], spacing);
                        cx <= Math.floorDiv(area.maxX(), spacing);
                        ++cx) {
                    if (rolled(s, cx, cz) == null) {
                        continue;
                    }
                    for (Instance piece : placements.get(new CellKey(s, cx, cz)).pieces()) {
                        final Footprint box = piece.bounds();
                        if (box.maxX() >= area.minX()
                                && box.minX() <= area.maxX()
                                && box.maxZ() >= area.minZ()
                                && box.minZ() <= area.maxZ()) {
                            out.add(box);
                        }
                    }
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
                    if (x + reach >= footprint.minX()
                            && x - reach <= footprint.maxX()
                            && z + reach >= footprint.minZ()
                            && z - reach <= footprint.maxZ()
                            && y >= footprint.minY()
                            && y <= footprint.maxY()) {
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
    private static long cellHash(StructureSet set, long cellX, long cellZ) {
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
     * An instance's blocks: its template turned, or its building put together and turned.
     *
     * @param instance The instance.
     * @return Its template.
     */
    Template shape(@NonNull Instance instance) {
        final Structure structure = instance.structure();
        if (structure.template() != null) {
            return turned.get(structure)[instance.turns()];
        }
        return Buildings.make(structure.id(), structure.building(), instance.seed())
                .turned(instance.turns());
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
        final StructureSet set = sets.get(s);
        if (pos.blockY() + World.CHUNK_SIZE - 1 < bottoms[s] || pos.blockY() > tops[s]) {
            return;
        }
        final int spacing = set.spacing();
        final long minX = Math.floorDiv(pos.blockX() - reach[s], spacing);
        final long maxX = Math.floorDiv(pos.blockX() + World.CHUNK_SIZE - 1L + reach[s], spacing);
        final long minZ = Math.floorDiv(pos.blockZ() - reach[s], spacing);
        final long maxZ = Math.floorDiv(pos.blockZ() + World.CHUNK_SIZE - 1L + reach[s], spacing);
        for (long cz = minZ; cz <= maxZ; ++cz) {
            for (long cx = minX; cx <= maxX; ++cx) {
                final CellKey key = new CellKey(s, cx, cz);
                final Placement placement = placements.get(key);
                if (placement.structure() != null) {
                    action.accept(key, placement);
                }
            }
        }
    }

    /**
     * A set's structures as written and in every style.
     *
     * @param set The set.
     * @return The structures.
     */
    private List<Structure> inEveryStyle(StructureSet set) {
        final List<Structure> out = new ArrayList<>(set.structures());
        for (Map<Structure, Structure> copies : styled.values()) {
            set.structures().forEach(structure -> out.add(copies.get(structure)));
        }
        return out;
    }

    /**
     * How far below its anchors a set's structures can reach.
     *
     * @param set The set.
     * @return The distance, in blocks.
     */
    private int lowest(StructureSet set) {
        int most = 0;
        for (Structure structure : inEveryStyle(set)) {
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
                    + PLOT_STEP
                    + LANE_SLACK
                    + laneSlack(structure.village())
                    + most
                    + structure.clearance();
        }
        if (structure.group() != null) {
            int most = PATH_SLACK + GROUP_CUT + 2;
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
        for (Structure structure : inEveryStyle(set)) {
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
                    + PLOT_STEP
                    + LANE_SLACK
                    + laneSlack(structure.village())
                    + most
                    + structure.clearance();
        }
        if (structure.group() != null) {
            int most = PATH_SLACK + GROUP_CUT + 1;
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
        final Placement placement = placeAlone(key);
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
            final int spacing = sets.get(s).spacing();
            final long minX = Math.floorDiv(footprint.minX() - reach[s], spacing);
            final long maxX = Math.floorDiv(footprint.maxX(), spacing);
            final long minZ = Math.floorDiv(footprint.minZ() - reach[s], spacing);
            final long maxZ = Math.floorDiv(footprint.maxZ(), spacing);
            for (long cz = minZ; cz <= maxZ; ++cz) {
                for (long cx = minX; cx <= maxX; ++cx) {
                    final Placement other = placements.get(new CellKey(s, cx, cz));
                    final Footprint theirs = other.footprint();
                    if (theirs != null
                            && theirs.minX() <= footprint.maxX()
                            && theirs.maxX() >= footprint.minX()
                            && theirs.minY() <= footprint.maxY()
                            && theirs.maxY() >= footprint.minY()
                            && theirs.minZ() <= footprint.maxZ()
                            && theirs.maxZ() >= footprint.minZ()) {
                        return other.structure().id();
                    }
                }
            }
        }
        return null;
    }

    /**
     * Work out what a cell would hold if no other set were near.
     *
     * @param key The cell.
     * @return Its placement.
     */
    private Placement placeAlone(CellKey key) {
        final Structure structure = rolled(key.set(), key.x(), key.z());
        if (structure == null) {
            return Placement.NONE;
        }
        final StructureSet set = sets.get(key.set());
        final long hash = cellHash(set, key.x(), key.z());
        final long seed = WorldgenHash.mix64(hash ^ SALT_SEED);
        if (structure.group() != null) {
            return placeGroup(set, key, hash, structure, seed);
        }
        if (structure.village() != null) {
            return placeVillage(set, key, hash, structure, seed);
        }
        final int turns = structure.turns() ? (int) (unit(hash, SALT_TURN) * Template.TURNS) : 0;
        final int[] size = size(structure, turns, seed);
        final int room = set.spacing() - set.separation();
        final long x =
                key.x() * set.spacing()
                        + (long) (unit(hash, SALT_X) * Math.max(1, room - size[0] + 1));
        final long z =
                key.z() * set.spacing()
                        + (long) (unit(hash, SALT_Z) * Math.max(1, room - size[2] + 1));
        final Placement first = placeAloneAt(set, structure, size, turns, x, z, seed);
        if (first.structure() != null) {
            return first;
        }
        for (long[] spot : otherSpots(set, key, hash, Math.max(size[0], size[2]), OTHER_SPOTS)) {
            final Placement other =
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
    private Placement placeAloneAt(
            StructureSet set,
            Structure structure,
            int[] size,
            int turns,
            long x,
            long z,
            long seed) {
        final Structure here =
                styled(structure, x + size[0] / 2, z + size[2] / 2, set.maxY(), set.minY());
        final Fit fit =
                fit(
                        here,
                        size(here, turns, seed),
                        turns,
                        x,
                        z,
                        seed,
                        set.maxY(),
                        set.minY(),
                        set.biomes());
        if (fit.instance() == null) {
            return Placement.rejected(fit.reason());
        }
        final Instance instance = fit.instance();
        return Placement.whole(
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
    private List<long[]> otherSpots(
            StructureSet set, CellKey key, long hash, int across, int count) {
        final int room = set.spacing() - set.separation();
        final int radius = Math.clamp(across / 4, SLOPE_RADIUS, SLOPE_RADIUS_MAX);
        final List<long[]> spots = new ArrayList<>();
        final List<Double> rises = new ArrayList<>();
        for (int i = 1; i <= SPOT_CANDIDATES; ++i) {
            final long salt = (long) i * SALT_SITE;
            final long x =
                    key.x() * set.spacing()
                            + (long) (unit(hash, SALT_X + salt) * Math.max(1, room - across + 1));
            final long z =
                    key.z() * set.spacing()
                            + (long) (unit(hash, SALT_Z + salt) * Math.max(1, room - across + 1));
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
    private Placement placeGroup(
            StructureSet set, CellKey key, long hash, Structure structure, long seed) {
        final int across = structure.group().across();
        final int room = set.spacing() - set.separation();
        final long x =
                key.x() * set.spacing()
                        + (long) (unit(hash, SALT_X) * Math.max(1, room - across + 1));
        final long z =
                key.z() * set.spacing()
                        + (long) (unit(hash, SALT_Z) * Math.max(1, room - across + 1));
        final Placement first = placeGroupAt(set, structure, seed, x, z);
        if (first.structure() != null) {
            return first;
        }
        for (long[] spot : otherSpots(set, key, hash, across, OTHER_SPOTS)) {
            final Placement other = placeGroupAt(set, structure, seed, spot[0], spot[1]);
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
    private Placement placeGroupAt(StructureSet set, Structure written, long seed, long x, long z) {
        final int across = written.group().across();
        final long midX = x + across / 2;
        final long midZ = z + across / 2;
        final Structure structure = styled(written, midX, midZ, set.maxY(), set.minY());
        final StructureGroup group = structure.group();
        final Random random = new Random(seed);
        final List<Instance> pieces = new ArrayList<>();
        final long anchor;
        if (group.center() != null) {
            final Structure center = group.center();
            final int turns = center.turns() ? random.nextInt(Template.TURNS) : 0;
            final long pieceSeed = random.nextLong();
            final int[] size = size(center, turns, pieceSeed);
            final Fit fit =
                    fit(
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
                return Placement.rejected("middle: " + fit.reason());
            }
            pieces.add(fit.instance());
            anchor = fit.instance().y() + center.ground();
        } else {
            anchor = ground(midX, midZ, set.maxY(), set.minY());
            if (anchor == NO_GROUND) {
                return Placement.rejected("no ground");
            }
            if (anchor == UNDER_WATER) {
                return Placement.rejected("under water");
            }
            final String biome = biome(midX, anchor, midZ);
            if (!set.biomes().contains(biome)) {
                return Placement.rejected("biome " + biome);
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
                final int[] size = size(piece, turns, pieceSeed);
                final long px = pieceX - size[0] / 2;
                final long pz = pieceZ - size[2] / 2;
                if (overlaps(pieces, px, pz, size, group.gap())) {
                    continue;
                }
                final Fit fit =
                        fit(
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
            return Placement.rejected(
                    placed == 1 ? "only 1 piece fits" : "only " + placed + " pieces fit");
        }

        // Everything it changes: its pieces, and the paths between them
        long minX = Long.MAX_VALUE;
        long minY = anchor - structure.maxStep() - PATH_SLACK - 1;
        long minZ = Long.MAX_VALUE;
        long maxX = Long.MIN_VALUE;
        long maxY = anchor + structure.maxStep() + PATH_SLACK;
        long maxZ = Long.MIN_VALUE;
        for (Instance piece : pieces) {
            minX = Math.min(minX, piece.bounds().minX());
            minY = Math.min(minY, piece.bounds().minY());
            minZ = Math.min(minZ, piece.bounds().minZ());
            maxX = Math.max(maxX, piece.bounds().maxX());
            maxY = Math.max(maxY, piece.bounds().maxY());
            maxZ = Math.max(maxZ, piece.bounds().maxZ());
        }
        final int wide = StructureGroup.MAX_PATH_WIDTH;
        final Footprint bounds =
                new Footprint(minX - wide, minY, minZ - wide, maxX + wide, maxY, maxZ + wide);

        // Paths from every door to the middle
        final List<Lane> lanes = new ArrayList<>();
        if (group.path() != null && group.center() != null) {
            final Instance middle = pieces.getFirst();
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
        return Placement.whole(
                structure, pieces, lanes, bounds, around(bounds, structure.clearance()));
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
    Placement placeStop(
            @NonNull Structure written,
            int turns,
            long midX,
            long midZ,
            long @NonNull [] edge,
            int width,
            @NonNull Block block,
            long seed) {
        final Structure structure =
                styled(written, midX, midZ, edge[1] + STOP_REACH, edge[1] - STOP_REACH);
        final int[] size = size(structure, turns, seed);
        final long x = midX - size[0] / 2;
        final long z = midZ - size[2] / 2;
        final Fit fit =
                fit(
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
            return Placement.rejected(fit.reason());
        }
        final Instance piece = fit.instance();
        final Lane lane =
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
        final Footprint bounds =
                new Footprint(
                        Math.min(piece.bounds().minX(), lane.bounds().minX()),
                        Math.min(piece.bounds().minY(), lane.bounds().minY()),
                        Math.min(piece.bounds().minZ(), lane.bounds().minZ()),
                        Math.max(piece.bounds().maxX(), lane.bounds().maxX()),
                        Math.max(piece.bounds().maxY(), lane.bounds().maxY()),
                        Math.max(piece.bounds().maxZ(), lane.bounds().maxZ()));
        return Placement.whole(
                structure,
                List.of(piece),
                List.of(lane),
                bounds,
                around(bounds, structure.clearance()));
    }

    /**
     * A box and the room around it that later layers keep clear: its clearance across and above,
     * and one block below.
     *
     * @param bounds The box.
     * @param clear Its clearance.
     * @return The footprint.
     */
    private static Footprint around(Footprint bounds, int clear) {
        return new Footprint(
                bounds.minX() - clear,
                bounds.minY() - 1,
                bounds.minZ() - clear,
                bounds.maxX() + clear,
                bounds.maxY() + clear,
                bounds.maxZ() + clear);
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
    private static Lane doorPath(
            Instance piece,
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
        return new Lane(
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
     * Where a piece's door is, or its middle if it has none.
     *
     * @param piece The piece.
     * @return Its x and z.
     */
    private long[] door(Instance piece) {
        for (Template.Anchor door : shape(piece).anchors()) {
            if (DOOR_ANCHOR.equals(door.name())) {
                return new long[] {piece.x() + door.x(), piece.z() + door.z()};
            }
        }
        return new long[] {piece.x() + piece.sizeX() / 2, piece.z() + piece.sizeZ() / 2};
    }

    /**
     * How far past its points' heights a village's lanes change the ground.
     *
     * @param village The village.
     * @return The distance, in blocks.
     */
    private static int laneSlack(StructureVillage village) {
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
    private Placement placeVillage(
            StructureSet set, CellKey key, long hash, Structure structure, long seed) {
        final int across = structure.village().across();
        final int room = set.spacing() - set.separation();
        Placement best = null;
        int bestHouses = -1;
        final List<long[]> spots = new ArrayList<>();
        spots.add(
                new long[] {
                    key.x() * set.spacing()
                            + (long) (unit(hash, SALT_X) * Math.max(1, room - across + 1)),
                    key.z() * set.spacing()
                            + (long) (unit(hash, SALT_Z) * Math.max(1, room - across + 1))
                });
        spots.addAll(otherSpots(set, key, hash, across, VILLAGE_SITES - 1));
        for (int site = 0; site < spots.size(); ++site) {
            final long x = spots.get(site)[0];
            final long z = spots.get(site)[1];
            final int[] houses = new int[1];
            final Placement placement =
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
    private Placement placeVillageAt(
            StructureSet set, Structure written, long midX, long midZ, long seed, int[] fitted) {
        final Structure structure = styled(written, midX, midZ, set.maxY(), set.minY());
        final StructureVillage village = structure.village();
        final Random random = new Random(seed);

        // The middle of the green
        final Structure center = village.center();
        final int centerTurns = center.turns() ? random.nextInt(Template.TURNS) : 0;
        final long centerSeed = random.nextLong();
        final int[] centerSize = size(center, centerTurns, centerSeed);
        final Fit middle =
                fit(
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
            return Placement.rejected("middle: " + middle.reason());
        }
        final List<Instance> pieces = new ArrayList<>();
        pieces.add(middle.instance());
        long ground = middle.instance().y() + center.ground();
        if (village.square() != null) {
            // A town's square is flat at the height most of its ground is at, its middle on it
            final long level = squareLevel(midX, midZ, ground, village.green());
            if (level != ground) {
                final Fit leveled =
                        fitAt(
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
            for (int tries = 0; tries < 2 * PIECE_TRIES; ++tries) {
                final double angle = random.nextDouble() * 2 * Math.PI;
                final double radius =
                        village.green() * (0.5 + 0.5 * random.nextDouble())
                                + village.largestPiece() / 2.0
                                + tries;
                final long pieceX = midX + Math.round(radius * Math.cos(angle));
                final long pieceZ = midZ + Math.round(radius * Math.sin(angle));
                final int turns = piece.turns() ? facing(midX - pieceX, midZ - pieceZ) : 0;
                final int[] size = size(piece, turns, pieceSeed);
                final long px = pieceX - size[0] / 2;
                final long pz = pieceZ - size[2] / 2;
                if (overlaps(pieces, px, pz, size, village.gap())) {
                    continue;
                }
                // On a town's square, at its height
                final boolean onSquare =
                        village.square() != null
                                && onGreen(px, pz, size, midX, midZ, village.green());
                final Fit fit =
                        onSquare
                                ? fitAt(piece, size, turns, px, pz, pieceSeed, anchor)
                                : fit(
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
            return Placement.rejected("no lane fits");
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
            return Placement.rejected(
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
            List<Instance> pieces,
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
                            ? facing(-Math.round(plot.nx() * 100), -Math.round(plot.nz() * 100))
                            : 0;
            final int[] size = size(next, turns, nextSeed);
            final double depth = Math.abs(plot.nx()) > Math.abs(plot.nz()) ? size[0] : size[2];
            final double out = plot.width() / 2.0 + village.setback() + depth / 2.0 + 0.5;
            final long px = Math.round(point[0] + plot.nx() * out) - size[0] / 2;
            final long pz = Math.round(point[1] + plot.nz() * out) - size[2] / 2;
            if (overlaps(pieces, px, pz, size, inCore ? village.coreGap() : village.gap())
                    || nearLane(walks, px, pz, size)
                    || village.square() != null
                            && onGreen(px, pz, size, midX, midZ, village.green() + SQUARE_MARGIN)) {
                continue;
            }
            --fitsLeft;
            final Fit fit =
                    fit(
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
    private static Placement villagePlacement(
            Structure structure,
            List<Instance> pieces,
            List<Walk> walks,
            List<long[]> targets,
            int publicPlaces,
            long anchor) {
        final StructureVillage village = structure.village();
        final int clear = structure.clearance();
        final int slack = laneSlack(village);
        final List<Lane> lanes = new ArrayList<>();
        final List<Footprint> parts = new ArrayList<>();
        if (village.square() != null && village.green() > 0) {
            // First, so the lanes are laid over it
            final Instance middle = pieces.getFirst();
            final long x = middle.x() + middle.sizeX() / 2;
            final long z = middle.z() + middle.sizeZ() / 2;
            final int green = village.green();
            final Lane square =
                    new Lane(
                            -1,
                            -1,
                            new long[] {x},
                            new long[] {z},
                            new long[] {anchor},
                            2 * green + 1,
                            village.square(),
                            SQUARE_REACH,
                            true,
                            null,
                            new boolean[1],
                            new Footprint(
                                    x - green - SQUARE_RINGS,
                                    anchor - SQUARE_REACH - 1,
                                    z - green - SQUARE_RINGS,
                                    x + green + SQUARE_RINGS,
                                    anchor + SQUARE_REACH,
                                    z + green + SQUARE_RINGS));
            lanes.add(square);
            parts.add(around(square.bounds(), clear));
        }
        for (Walk walk : walks) {
            final int half = walk.width() / 2 + 1;
            final int n = walk.points().size();
            final long[] xs = new long[n];
            final long[] zs = new long[n];
            final long[] ys = new long[n];
            final boolean[] decks = new boolean[n];
            long minX = Long.MAX_VALUE;
            long minY = Long.MAX_VALUE;
            long minZ = Long.MAX_VALUE;
            long maxX = Long.MIN_VALUE;
            long maxY = Long.MIN_VALUE;
            long maxZ = Long.MIN_VALUE;
            for (int i = 0; i < n; ++i) {
                final long[] point = walk.points().get(i);
                xs[i] = point[0];
                zs[i] = point[1];
                ys[i] = point[2];
                decks[i] = walk.decks().contains(i);
                minX = Math.min(minX, point[0]);
                minY = Math.min(minY, point[2]);
                minZ = Math.min(minZ, point[1]);
                maxX = Math.max(maxX, point[0]);
                maxY = Math.max(maxY, point[2]);
                maxZ = Math.max(maxZ, point[1]);
                if (i > 0) {
                    final long[] last = walk.points().get(i - 1);
                    parts.add(
                            around(
                                    new Footprint(
                                            Math.min(last[0], point[0]) - half,
                                            Math.min(last[2], point[2]) - slack - 1,
                                            Math.min(last[1], point[1]) - half,
                                            Math.max(last[0], point[0]) + half,
                                            Math.max(last[2], point[2]) + slack,
                                            Math.max(last[1], point[1]) + half),
                                    clear));
                }
            }
            lanes.add(
                    new Lane(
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
                            new Footprint(
                                    minX - half,
                                    minY - slack - 1,
                                    minZ - half,
                                    maxX + half,
                                    maxY + slack,
                                    maxZ + half)));
        }
        if (village.path() != null) {
            for (int p = 1; p < pieces.size(); ++p) {
                final long[] target = targets.get(p);
                final Lane path =
                        doorPath(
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
                parts.add(around(path.bounds(), clear));
            }
        }
        for (Instance piece : pieces) {
            parts.add(piece.footprint());
        }
        long minX = Long.MAX_VALUE;
        long minY = Long.MAX_VALUE;
        long minZ = Long.MAX_VALUE;
        long maxX = Long.MIN_VALUE;
        long maxY = Long.MIN_VALUE;
        long maxZ = Long.MIN_VALUE;
        final List<Footprint> boxes = new ArrayList<>();
        pieces.forEach(piece -> boxes.add(piece.bounds()));
        lanes.forEach(lane -> boxes.add(lane.bounds()));
        for (Footprint box : boxes) {
            minX = Math.min(minX, box.minX());
            minY = Math.min(minY, box.minY());
            minZ = Math.min(minZ, box.minZ());
            maxX = Math.max(maxX, box.maxX());
            maxY = Math.max(maxY, box.maxY());
            maxZ = Math.max(maxZ, box.maxZ());
        }
        final Footprint bounds = new Footprint(minX, minY, minZ, maxX, maxY, maxZ);
        return new Placement(
                structure,
                List.copyOf(pieces),
                List.copyOf(lanes),
                bounds,
                around(bounds, clear),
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
            List<Instance> pieces,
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
                final boolean stepped = square >= 0 && reach <= square + SQUARE_RINGS;
                final int climb = stepped ? SQUARE_REACH : LANE_CLIMB + cut;
                final long here = reach <= square ? anchor : ground(gx, gz, y + climb, y - climb);
                if (here != NO_GROUND
                        && here != UNDER_WATER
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
            final long here = ground(x, z, y + climb, y - climb);
            if (here != NO_GROUND && here != UNDER_WATER) {
                // Nothing was bridged if the bank is the next point
                if (i == 1) {
                    return List.of();
                }
                out.add(new long[] {x, z, Math.clamp(here, y - LANE_CLIMB, y + LANE_CLIMB)});
                return out;
            }
            if (!World.AIR.equals(block(x, y, z))) {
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
            List<Instance> pieces) {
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
        final long ground = ground(x, z, point[2] + BACK_REACH, point[2] - BACK_REACH);
        return ground == NO_GROUND || ground == UNDER_WATER ? null : new long[] {x, z, ground};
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
    private static boolean blocks(List<Instance> pieces, long x, long z, int laneWidth) {
        final int margin = laneWidth / 2 + 1;
        for (int i = 1; i < pieces.size(); ++i) {
            final Footprint in = pieces.get(i).bounds();
            if (x >= in.minX() - margin
                    && x <= in.maxX() + margin
                    && z >= in.minZ() - margin
                    && z <= in.maxZ() + margin) {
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
                        ground(midX + dx, midZ + dz, ground + SQUARE_SLACK, ground - SQUARE_SLACK);
                if (here != NO_GROUND && here != UNDER_WATER) {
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
     * A structure's size once turned: a template's, or a building's rolled from its seed.
     *
     * @param structure The structure, not a group.
     * @param turns How many quarter turns.
     * @param seed Its own seed.
     * @return Its size west to east, its height and its size north to south.
     */
    private int[] size(Structure structure, int turns, long seed) {
        if (structure.template() != null) {
            final Template template = turned.get(structure)[turns];
            return new int[] {template.sizeX(), template.sizeY(), template.sizeZ()};
        }
        final Buildings.Size size = Buildings.size(structure.building(), seed);
        final boolean across = turns % 2 == 1;
        return new int[] {
            across ? Buildings.sizeZ(size) : Buildings.sizeX(size),
            Buildings.sizeY(structure.building(), size),
            across ? Buildings.sizeX(size) : Buildings.sizeZ(size)
        };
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
    private static boolean overlaps(List<Instance> pieces, long x, long z, int[] size, int gap) {
        for (Instance piece : pieces) {
            if (x - gap <= piece.bounds().maxX()
                    && x + size[0] - 1 + gap >= piece.bounds().minX()
                    && z - gap <= piece.bounds().maxZ()
                    && z + size[2] - 1 + gap >= piece.bounds().minZ()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Fit a structure to the ground: find its anchor, then every footprint column's own ground,
     * within its limits and budgets.
     *
     * @param structure The structure, not a group.
     * @param size Its size once turned.
     * @param turns How many quarter turns.
     * @param x Its west edge.
     * @param z Its north edge.
     * @param seed Its own seed.
     * @param from The highest its anchor may be.
     * @param to The lowest its anchor may be.
     * @param biomes The biomes its anchor may be in, or null for any.
     * @return The instance, or why it doesn't fit.
     */
    private Fit fit(
            Structure structure,
            int[] size,
            int turns,
            long x,
            long z,
            long seed,
            long from,
            long to,
            Set<String> biomes) {
        return fit(structure, size, turns, x, z, seed, from, to, biomes, NO_GROUND);
    }

    /**
     * Fit a structure with its anchor at a given height, as on a town's square, instead of on the
     * ground in its middle column; every column's own ground must still be within its limits.
     *
     * @param structure The structure, not a group.
     * @param size Its size once turned.
     * @param turns How many quarter turns.
     * @param x Its west edge.
     * @param z Its north edge.
     * @param seed Its own seed.
     * @param level Its anchor's height.
     * @return The instance, or why it doesn't fit.
     */
    private Fit fitAt(
            Structure structure, int[] size, int turns, long x, long z, long seed, long level) {
        return fit(structure, size, turns, x, z, seed, level, level, null, level);
    }

    /**
     * Fit a structure to the ground, or at a given height.
     *
     * @param structure The structure, not a group.
     * @param size Its size once turned.
     * @param turns How many quarter turns.
     * @param x Its west edge.
     * @param z Its north edge.
     * @param seed Its own seed.
     * @param from The highest its anchor may be.
     * @param to The lowest its anchor may be.
     * @param biomes The biomes its anchor may be in, or null for any.
     * @param level Its anchor's height, or {@link #NO_GROUND} to find it on the ground.
     * @return The instance, or why it doesn't fit.
     */
    private Fit fit(
            Structure structure,
            int[] size,
            int turns,
            long x,
            long z,
            long seed,
            long from,
            long to,
            Set<String> biomes,
            long level) {
        final int sizeX = size[0];
        final int sizeY = size[1];
        final int sizeZ = size[2];

        // The anchor: the top of the ground in the middle column, or the height given
        final long midX = x + sizeX / 2;
        final long midZ = z + sizeZ / 2;
        final boolean given = level != NO_GROUND;
        final long anchor = given ? level : ground(midX, midZ, from, to);
        if (anchor == NO_GROUND) {
            return new Fit(null, "no ground");
        }
        if (anchor == UNDER_WATER) {
            return new Fit(null, "under water");
        }
        if (biomes != null) {
            final String biome = biome(midX, anchor, midZ);
            if (!biomes.contains(biome)) {
                return new Fit(null, "biome " + biome);
            }
        }
        for (int up = 0; !given && up < structure.minAir(); ++up) {
            if (!World.AIR.equals(block(midX, anchor + up, midZ))) {
                return new Fit(null, "no room above");
            }
        }

        // Every column's own ground, near the anchor's
        final long bottom = anchor - structure.ground();
        final long top = bottom + sizeY;
        final long[] grounds = new long[sizeX * sizeZ];
        long cut = 0;
        long fill = 0;
        long lowest = bottom;
        long highest = top - 1;
        for (int tz = 0; tz < sizeZ; ++tz) {
            for (int tx = 0; tx < sizeX; ++tx) {
                final long here =
                        ground(
                                x + tx,
                                z + tz,
                                anchor + structure.maxStep(),
                                anchor - structure.maxStep());
                if (here == NO_GROUND) {
                    return new Fit(null, "ground too steep");
                }
                if (here == UNDER_WATER) {
                    return new Fit(null, "water under it");
                }
                grounds[tz * sizeX + tx] = here;
                if (here < bottom && structure.foundation() != null) {
                    if (bottom - here > structure.foundationDepth()) {
                        return new Fit(null, "foundation too deep");
                    }
                    fill += bottom - here;
                    lowest = Math.min(lowest, here);
                }
                if (here > anchor) {
                    if (here - top > structure.carveHeight()) {
                        return new Fit(null, "buried too deep");
                    }
                    cut += here - anchor;
                    highest = Math.max(highest, here - 1);
                }
            }
        }
        long least = anchor;
        long most = anchor;
        for (long here : grounds) {
            least = Math.min(least, here);
            most = Math.max(most, here);
        }
        if (most - least < structure.minSpan()) {
            return new Fit(null, "ground too flat");
        }
        if (most - least > structure.maxSpan()) {
            return new Fit(null, "ground not flat enough");
        }
        if (cut > structure.cutBudget()) {
            return new Fit(null, "cut " + cut + " over budget");
        }
        if (fill > structure.fillBudget()) {
            return new Fit(null, "fill " + fill + " over budget");
        }
        final Footprint bounds = new Footprint(x, lowest, z, x + sizeX - 1, highest, z + sizeZ - 1);
        final int clear = structure.clearance();
        final Footprint footprint =
                new Footprint(
                        bounds.minX() - clear,
                        bounds.minY() - 1,
                        bounds.minZ() - clear,
                        bounds.maxX() + clear,
                        bounds.maxY() + clear,
                        bounds.maxZ() + clear);
        return new Fit(
                new Instance(
                        structure, sizeX, sizeY, sizeZ, turns, x, bottom, z, grounds, seed, bounds,
                        footprint),
                null);
    }

    /**
     * The biome at a position, as the terrain makes it.
     *
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @return The biome's ID.
     */
    private String biome(long x, long y, long z) {
        if (biomeAt != null) {
            return biomeAt.biome(x, y, z);
        }
        final int mask = World.CHUNK_SIZE - 1;
        return base.apply(ChunkPos.containing(x, y, z))
                .getBiome((int) x & mask, (int) y & mask, (int) z & mask);
    }

    /**
     * Find the top of the ground in a column: looking down, the first open position with solid
     * ground under it. Ground under water isn't ground. A tall search, such as a set's whole height
     * range, looks only near where the terrain functions put the ground, so a high ceiling costs no
     * more than a low one.
     *
     * @param x The column's x.
     * @param z The column's z.
     * @param from The highest position to look at.
     * @param to The lowest position to look at.
     * @return The open position; {@link #NO_GROUND} if there is none, {@link #UNDER_WATER} if water
     *     covers it.
     */
    private long ground(long x, long z, long from, long to) {
        if (probe == null || from - to <= 2L * PROBE_WIDER * PROBE_WINDOW) {
            return scan(x, z, from, to);
        }
        // A tall search: look only near where the terrain functions put the ground
        final TerrainProbe.Column column = probe.column((int) x, (int) z);
        if (column.ground() == TerrainProbe.NONE) {
            return column.wet() ? UNDER_WATER : NO_GROUND;
        }
        for (int window = PROBE_WINDOW;
                window <= PROBE_WIDER * PROBE_WINDOW;
                window *= PROBE_WIDER) {
            final long top = Math.min(from, (long) column.ground() + column.depth() + window);
            final long bottom = Math.max(to, (long) column.ground() - window);
            if (top < bottom) {
                return NO_GROUND;
            }
            final long found = scan(x, z, top, bottom);
            if (found != NO_GROUND || top == from) {
                return found;
            }
        }
        return NO_GROUND;
    }

    /**
     * Find the top of the ground in a column by looking at every block, as {@link #ground} does.
     *
     * @param x The column's x.
     * @param z The column's z.
     * @param from The highest position to look at.
     * @param to The lowest position to look at.
     * @return The open position; {@link #NO_GROUND} if there is none, {@link #UNDER_WATER} if water
     *     covers it.
     */
    private long scan(long x, long z, long from, long to) {
        boolean open = false;
        for (long y = from; y >= to; --y) {
            final Block here = block(x, y, z);
            if (World.AIR.equals(here)) {
                open = true;
                continue;
            }
            if (fluidBlocks.contains(here.getName())) {
                return UNDER_WATER;
            }
            // Solid ground: the position above is the answer, if it was open
            return open ? y + 1 : NO_GROUND;
        }
        return NO_GROUND;
    }

    /**
     * Lay out one piece's or lane's blocks, sorted by chunk.
     *
     * @param key The piece or lane.
     * @return Its blocks in each chunk it reaches.
     */
    private Map<ChunkPos, Part> layout(PartKey key) {
        return layout(placements.get(key.cell()), key.part());
    }

    /**
     * Lay out one piece's or lane's blocks of a placement, which a cell or a road's stop holds.
     *
     * @param placement The placement.
     * @param part The piece's index, or a lane's index plus one, negated.
     * @return Its blocks in each chunk it reaches.
     */
    Map<ChunkPos, Part> layout(@NonNull Placement placement, int part) {
        final Map<ChunkPos, List<Integer>> indices = new HashMap<>();
        final Map<ChunkPos, List<Block>> blocks = new HashMap<>();
        if (part >= 0) {
            layPiece(placement.pieces().get(part), indices, blocks);
        } else {
            layLane(placement, placement.lanes().get(-part - 1), indices, blocks);
        }
        final Map<ChunkPos, Part> out = new HashMap<>();
        for (Map.Entry<ChunkPos, List<Integer>> entry : indices.entrySet()) {
            final List<Integer> each = entry.getValue();
            final int[] at = new int[each.size()];
            for (int i = 0; i < at.length; ++i) {
                at[i] = each.get(i);
            }
            out.put(entry.getKey(), new Part(at, blocks.get(entry.getKey()).toArray(new Block[0])));
        }
        return out;
    }

    /**
     * Lay out one piece's blocks: its foundation, its template and the ground cleared above it.
     *
     * @param instance The piece.
     * @param indices Each chunk's indices.
     * @param blocks Each chunk's blocks.
     */
    private void layPiece(
            Instance instance,
            Map<ChunkPos, List<Integer>> indices,
            Map<ChunkPos, List<Block>> blocks) {
        final Template template = shape(instance);
        final Structure structure = instance.structure();
        final long top = instance.y() + template.sizeY();
        for (int tz = 0; tz < template.sizeZ(); ++tz) {
            for (int tx = 0; tx < template.sizeX(); ++tx) {
                final long wx = instance.x() + tx;
                final long wz = instance.z() + tz;
                final long here = instance.grounds()[tz * template.sizeX() + tx];
                if (structure.foundation() != null && !overOpen(structure, template, tx, tz)) {
                    for (long wy = here; wy < instance.y(); ++wy) {
                        add(indices, blocks, wx, wy, wz, structure.foundation());
                    }
                }
                for (int ty = 0; ty < template.sizeY(); ++ty) {
                    final Block block = template.at(tx, ty, tz);
                    if (block != null) {
                        add(indices, blocks, wx, instance.y() + ty, wz, block);
                    }
                }
                for (long wy = top; wy < here; ++wy) {
                    add(indices, blocks, wx, wy, wz, World.AIR);
                }
            }
        }
    }

    /**
     * Whether a column of a raised building is open under its floor, between its posts.
     *
     * @param structure The structure.
     * @param template Its template.
     * @param x The column's x in the template.
     * @param z The column's z.
     * @return True if so.
     */
    private static boolean overOpen(Structure structure, Template template, int x, int z) {
        if (structure.building() == null || structure.building().raise() == 0) {
            return false;
        }
        final Block floor = template.at(x, structure.building().raise(), z);
        return template.at(x, 0, z) == null && floor != null && !World.AIR.equals(floor);
    }

    /**
     * Lay out a path or lane: through its points, over the top of the ground and around its
     * structure's pieces, replacing the ground's top block.
     *
     * @param placement Its structure's placement.
     * @param lane The lane.
     * @param indices Each chunk's indices.
     * @param blocks Each chunk's blocks.
     */
    private void layLane(
            Placement placement,
            Lane lane,
            Map<ChunkPos, List<Integer>> indices,
            Map<ChunkPos, List<Block>> blocks) {
        final List<Instance> pieces = placement.pieces();
        if (lane.round()) {
            laySquare(placement, lane, indices, blocks);
            return;
        }
        if (lane.from() >= 0 ? layPath(placement, lane, indices, blocks) : lane.works() != null) {
            if (lane.from() < 0) {
                paver(placement, lane, indices, blocks).lay(lane);
            }
            return;
        }
        final Lane square = squareOf(placement);
        final int count = lane.xs().length + (lane.from() >= 0 ? 1 : 0);
        final long[] xs = new long[count];
        final long[] zs = new long[count];
        final long[] ys = new long[count];
        int n = 0;
        if (lane.from() >= 0) {
            final Instance piece = pieces.get(lane.from());
            final long[] door = door(piece);
            xs[0] = door[0];
            zs[0] = door[1];
            ys[0] = lane.ys()[0];
            n = 1;
        }
        System.arraycopy(lane.xs(), 0, xs, n, lane.xs().length);
        System.arraycopy(lane.zs(), 0, zs, n, lane.zs().length);
        System.arraycopy(lane.ys(), 0, ys, n, lane.ys().length);
        final Instance stop = lane.to() >= 0 ? pieces.get(lane.to()) : null;
        for (int i = 0; i + 1 < count || i == 0 && count == 1; ++i) {
            final int j = Math.min(i + 1, count - 1);
            final long dx = xs[j] - xs[i];
            final long dz = zs[j] - zs[i];
            final long steps = Math.max(Math.abs(dx), Math.abs(dz));
            final boolean alongX = Math.abs(dx) >= Math.abs(dz);
            // Each segment after the first starts where the last ended
            for (long step = i == 0 ? 0 : 1; step <= steps; ++step) {
                final double t = steps == 0 ? 0 : (double) step / steps;
                final long x = xs[i] + Math.round(dx * t);
                final long z = zs[i] + Math.round(dz * t);
                final long y = ys[i] + Math.round((ys[j] - ys[i]) * t);
                if (stop != null && inside(stop, x, z)) {
                    return;
                }
                for (int w = 0; w < lane.width(); ++w) {
                    final int side = w - (lane.width() - 1) / 2;
                    final long px = alongX ? x : x + side;
                    final long pz = alongX ? z + side : z;
                    if (insideAny(pieces, px, pz)
                            || square != null && squareColumn(placement, square, px, pz) != null) {
                        continue;
                    }
                    final long here = ground(px, pz, y + lane.slack(), y - lane.slack());
                    if (here != NO_GROUND && here != UNDER_WATER) {
                        add(indices, blocks, px, here - 1, pz, lane.block());
                    }
                }
            }
        }
    }

    /**
     * A paver for one of a placement's lanes, which keeps off its pieces and square.
     *
     * @param placement The placement.
     * @param lane The lane.
     * @param indices Each chunk's indices.
     * @param blocks Each chunk's blocks.
     * @return The paver.
     */
    private LanePaver paver(
            Placement placement,
            Lane lane,
            Map<ChunkPos, List<Integer>> indices,
            Map<ChunkPos, List<Block>> blocks) {
        final Lane square = squareOf(placement);
        final Footprint in = lane.bounds();
        final Footprint all = placement.bounds();
        return new LanePaver(
                this::ground,
                (x, z) ->
                        x < Math.max(in.minX(), all.minX())
                                || x > Math.min(in.maxX(), all.maxX())
                                || z < Math.max(in.minZ(), all.minZ())
                                || z > Math.min(in.maxZ(), all.maxZ())
                                || insideAny(placement.pieces(), x, z)
                                || square != null && squareColumn(placement, square, x, z) != null,
                (x, y, z, block) -> add(indices, blocks, x, y, z, block));
    }

    /**
     * A placement's square.
     *
     * @param placement The placement.
     * @return The square, or null if it has none.
     */
    private static Lane squareOf(Placement placement) {
        return placement.lanes().isEmpty() || !placement.lanes().getFirst().round()
                ? null
                : placement.lanes().getFirst();
    }

    /**
     * Lay out a path from a piece's door by the shortest easy way to where it goes, or to the first
     * lane or square it meets.
     *
     * @param placement Its structure's placement.
     * @param lane The path.
     * @param indices Each chunk's indices.
     * @param blocks Each chunk's blocks.
     * @return False if there is no way, with nothing laid.
     */
    private boolean layPath(
            Placement placement,
            Lane lane,
            Map<ChunkPos, List<Integer>> indices,
            Map<ChunkPos, List<Block>> blocks) {
        final Instance piece = placement.pieces().get(lane.from());
        final Instance stop = lane.to() >= 0 ? placement.pieces().get(lane.to()) : null;
        final Lane square = squareOf(placement);
        final long[] end = {lane.xs()[0], lane.zs()[0], lane.ys()[0]};
        // Straight out of the front, which is south as saved, to the first column outside
        final long[] out = door(piece);
        final int front = (2 + piece.turns()) % Template.TURNS;
        while (inside(piece, out[0], out[1])) {
            out[0] += LanePaver.wayX(front);
            out[1] += LanePaver.wayZ(front);
        }
        final List<Lane> streets = new ArrayList<>();
        for (Lane other : placement.lanes()) {
            if (other.from() < 0 && !other.round() && other.bounds().overlaps(lane.bounds())) {
                streets.add(other);
            }
        }
        return paver(placement, lane, indices, blocks)
                .layPath(
                        lane,
                        new LanePaver.Errand(
                                out[0],
                                out[1],
                                (long) piece.y() + piece.structure().ground(),
                                end,
                                lane.slack()),
                        (x, z) ->
                                x == end[0] && z == end[1]
                                        || stop != null && inside(stop, x, z)
                                        || square != null
                                                && squareColumn(placement, square, x, z) != null
                                        || LanePaver.onAny(streets, x, z));
    }

    /**
     * Lay out a town's square: flat at its height, cut or filled by up to {@link #SQUARE_SLACK},
     * with rings of steps around it up or down to the ground where the ground is higher or lower.
     * Columns under its pieces are left to them.
     *
     * @param placement Its structure's placement.
     * @param square The square.
     * @param indices Each chunk's indices.
     * @param blocks Each chunk's blocks.
     */
    private void laySquare(
            Placement placement,
            Lane square,
            Map<ChunkPos, List<Integer>> indices,
            Map<ChunkPos, List<Block>> blocks) {
        final int reach = square.width() / 2 + SQUARE_RINGS;
        for (long dz = -reach; dz <= reach; ++dz) {
            for (long dx = -reach; dx <= reach; ++dx) {
                final long px = square.xs()[0] + dx;
                final long pz = square.zs()[0] + dz;
                final SquareColumn column = squareColumn(placement, square, px, pz);
                if (column == null) {
                    continue;
                }
                // Fill up to the top, or clear down to it
                for (long at = column.ground(); at < column.top(); ++at) {
                    add(indices, blocks, px, at, pz, square.block());
                }
                for (long at = column.top() + 1; at < column.ground(); ++at) {
                    add(indices, blocks, px, at, pz, World.AIR);
                }
                add(indices, blocks, px, column.top(), pz, column.block());
            }
        }
    }

    /**
     * What a town's square makes of one column.
     *
     * @param ground The ground's top before: the first open position.
     * @param top Where the square's or a step's top block goes.
     * @param block That block.
     */
    private record SquareColumn(long ground, long top, Block block) {}

    /**
     * What a town's square makes of a column: paved at its height on the square, a step in a ring
     * around it where the ground is higher or lower, or nothing.
     *
     * @param placement Its structure's placement.
     * @param square The square.
     * @param x The column's x.
     * @param z The column's z.
     * @return The column, or null where the square leaves it as it is.
     */
    private SquareColumn squareColumn(Placement placement, Lane square, long x, long z) {
        final long dx = x - square.xs()[0];
        final long dz = z - square.zs()[0];
        final int ring = (int) Math.max(Math.abs(dx), Math.abs(dz)) - square.width() / 2;
        if (ring > SQUARE_RINGS || insideAny(placement.pieces(), x, z)) {
            return null;
        }
        final long level = square.ys()[0];
        final long here = ground(x, z, level + square.slack(), level - square.slack());
        if (here == NO_GROUND || here == UNDER_WATER) {
            return null;
        }
        if (ring <= 0) {
            return Math.abs(here - level) > SQUARE_SLACK
                    ? null
                    : new SquareColumn(here, level - 1, square.block());
        }
        // A step a block nearer the ground for each ring out, rising toward the square where
        // the ground is lower and away from it where it is higher
        final long plaza = level - 1;
        final long ground = here - 1;
        final boolean down = ground < plaza;
        final long top = down ? plaza - ring : plaza + ring;
        if (ground == plaza || (down ? ground >= top : ground <= top)) {
            return null;
        }
        final Block steps = placement.structure().village().squareSteps();
        if (steps == null) {
            return new SquareColumn(here, top, square.block());
        }
        // Which side of the square the column is on: north, east, south or west
        final int side = Math.abs(dx) >= Math.abs(dz) ? (dx > 0 ? 1 : 3) : (dz > 0 ? 2 : 0);
        final int rise = down ? (side + 2) % Template.TURNS : side;
        return new SquareColumn(here, top, rise == 0 ? steps : Template.turnBlock(steps, rise));
    }

    /**
     * Whether a column is on a town's square.
     *
     * @param square The square.
     * @param x The column's x.
     * @param z The column's z.
     * @return True if within its reach each way.
     */
    private static boolean onSquare(Lane square, long x, long z) {
        final long reach = square.width() / 2;
        return Math.abs(x - square.xs()[0]) <= reach && Math.abs(z - square.zs()[0]) <= reach;
    }

    /**
     * Whether a column is inside a piece.
     *
     * @param piece The piece.
     * @param x The column's x.
     * @param z The column's z.
     * @return True if inside.
     */
    private static boolean inside(Instance piece, long x, long z) {
        return x >= piece.bounds().minX()
                && x <= piece.bounds().maxX()
                && z >= piece.bounds().minZ()
                && z <= piece.bounds().maxZ();
    }

    /**
     * Whether a column is inside any piece.
     *
     * @param pieces The pieces.
     * @param x The column's x.
     * @param z The column's z.
     * @return True if inside one.
     */
    private static boolean insideAny(List<Instance> pieces, long x, long z) {
        for (Instance piece : pieces) {
            if (inside(piece, x, z)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Add a block to a layout being sorted by chunk.
     *
     * @param indices Each chunk's indices.
     * @param blocks Each chunk's blocks.
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @param block The block.
     */
    private static void add(
            Map<ChunkPos, List<Integer>> indices,
            Map<ChunkPos, List<Block>> blocks,
            long x,
            long y,
            long z,
            Block block) {
        final ChunkPos pos = ChunkPos.containing(x, y, z);
        final int mask = World.CHUNK_SIZE - 1;
        indices.computeIfAbsent(pos, p -> new ArrayList<>())
                .add(Chunk.index((int) x & mask, (int) y & mask, (int) z & mask));
        blocks.computeIfAbsent(pos, p -> new ArrayList<>()).add(block);
    }

    /**
     * Write an instance's part into a chunk.
     *
     * @param chunk The chunk.
     * @param part The part.
     */
    static void write(Chunk chunk, Part part) {
        final int size = World.CHUNK_SIZE;
        for (int i = 0; i < part.indices().length; ++i) {
            final int index = part.indices()[i];
            chunk.setBlock(
                    index % size, index / (size * size), index / size % size, part.blocks()[i]);
        }
    }

    /**
     * The block at a position, as the terrain and fluids make it: air, a fluid's block, or some
     * solid block, not necessarily the one the block rules choose.
     *
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @return The block.
     */
    private Block block(long x, long y, long z) {
        return shape.block(x, y, z);
    }

    /**
     * One of a cell's rolls, as a number from 0 up to 1.
     *
     * @param hash The cell's hash.
     * @param salt Which roll.
     * @return The roll.
     */
    private static double unit(long hash, long salt) {
        return (WorldgenHash.mix64(hash ^ (salt * 0x9E37_79B9_7F4A_7C15L)) >>> UNIT_SHIFT)
                * UNIT_SCALE;
    }
}
