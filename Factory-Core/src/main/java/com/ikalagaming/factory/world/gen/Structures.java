package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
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
 * <p>Its terrain edits are blocks in its own layout, inside its footprint. The layers after it keep
 * out of that footprint, so they never stand on ground a structure changed. Candidates look at the
 * ground as the terrain and block rules make it, through chunks generated to {@link
 * Stage#BLOCK_RULES}, so every chunk sees the same structures whichever is generated first.
 */
final class Structures {

    /** How many cells' placements to keep. */
    private static final int CELL_CAPACITY = 16_384;

    /** How many layouts to keep. */
    private static final int LAYOUT_CAPACITY = 1024;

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
    private static final long NO_GROUND = Long.MIN_VALUE;

    /** A column whose ground is under water. */
    private static final long UNDER_WATER = Long.MIN_VALUE + 1;

    /** How many places a group tries for each piece. */
    private static final int PIECE_TRIES = 12;

    /** How far past a group's steps its paths look for the ground, in blocks. */
    private static final int PATH_SLACK = 4;

    /** The anchor a path starts from, at a piece's door. */
    static final String DOOR_ANCHOR = "door";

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
     * What a cell holds: a structure, or why it has none.
     *
     * @param structure What it holds, or null.
     * @param pieces The pieces fitted to the ground: the structure itself, or a group's middle
     *     first and then the rest; empty when the cell holds nothing.
     * @param bounds Every block it changes, or null.
     * @param footprint Where later layers keep away: its bounds and clearance, or null.
     * @param reason Why there is none, or null.
     */
    record Placement(
            Structure structure,
            List<Instance> pieces,
            Footprint bounds,
            Footprint footprint,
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
            return new Placement(null, List.of(), null, null, reason);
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
    private record Part(int[] indices, Block[] blocks) {}

    /** The structure sets, in order. */
    private final List<StructureSet> sets;

    /** Each structure's template in each turn. */
    private final Map<Structure, Template[]> turned = new IdentityHashMap<>();

    /** The farthest any set's structure reaches across from its cell's corner, by set. */
    private final int[] reach;

    /** Chunks generated to the block rules stage. */
    private final Function<ChunkPos, Chunk> base;

    /** The blocks fluids fill with, which aren't ground. */
    private final Set<String> fluidBlocks;

    /** Each cell's placement. */
    private final ComputeCache<CellKey, Placement> placements =
            new ComputeCache<>(CELL_CAPACITY, this::place);

    /** Each instance's blocks, by chunk. */
    private final ComputeCache<CellKey, Map<ChunkPos, Part>> layouts =
            new ComputeCache<>(LAYOUT_CAPACITY, this::layout);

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
        this.sets = List.copyOf(sets);
        this.base = base;
        this.fluidBlocks = Set.copyOf(fluidBlocks);
        reach = new int[sets.size()];
        for (int s = 0; s < sets.size(); ++s) {
            final StructureSet set = sets.get(s);
            int most = 0;
            for (Structure structure : set.structures()) {
                turnTemplates(structure);
                if (structure.group() != null) {
                    structure.group().members().forEach(this::turnTemplates);
                }
                most =
                        Math.max(
                                most,
                                Math.max(structure.largestX(), structure.largestZ())
                                        + structure.clearance());
            }
            reach[s] = set.spacing() + most;
        }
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
        for (int s = 0; s < sets.size(); ++s) {
            forEachCell(
                    s,
                    pos,
                    (key, placement) -> {
                        if (placement.bounds().reaches(pos)) {
                            final Part part = layouts.get(key).get(pos);
                            if (part != null) {
                                write(chunk, part);
                            }
                        }
                    });
        }
    }

    /**
     * The footprints that reach a chunk, which later layers keep out of.
     *
     * @param pos The chunk.
     * @return The footprints; usually empty.
     */
    List<Footprint> footprints(@NonNull ChunkPos pos) {
        final List<Footprint> out = new ArrayList<>(0);
        for (int s = 0; s < sets.size(); ++s) {
            forEachCell(
                    s,
                    pos,
                    (key, placement) -> {
                        if (placement.footprint().reaches(pos)) {
                            out.add(placement.footprint());
                        }
                    });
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
        final long lowX = Math.floorDiv(x - reach, World.CHUNK_SIZE);
        final long highX = Math.floorDiv(x + reach, World.CHUNK_SIZE);
        final long lowZ = Math.floorDiv(z - reach, World.CHUNK_SIZE);
        final long highZ = Math.floorDiv(z + reach, World.CHUNK_SIZE);
        final long cy = Math.floorDiv(y, World.CHUNK_SIZE);
        for (long cz = lowZ; cz <= highZ; ++cz) {
            for (long cx = lowX; cx <= highX; ++cx) {
                for (Footprint footprint : footprints(new ChunkPos((int) cx, (int) cy, (int) cz))) {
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
        final int low = set.minY() - lowest(set);
        final int high = set.maxY() + highest(set);
        if (pos.blockY() + World.CHUNK_SIZE - 1 < low || pos.blockY() > high) {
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
     * How far below its anchors a set's structures can reach.
     *
     * @param set The set.
     * @return The distance, in blocks.
     */
    private static int lowest(StructureSet set) {
        int most = 0;
        for (Structure structure : set.structures()) {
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
        if (structure.group() != null) {
            int most = PATH_SLACK + 1;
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
    private static int highest(StructureSet set) {
        int most = 0;
        for (Structure structure : set.structures()) {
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
        if (structure.group() != null) {
            int most = PATH_SLACK;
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
        final int turns = structure.turns() ? (int) (unit(hash, SALT_TURN) * Template.TURNS) : 0;
        final int[] size = size(structure, turns, seed);
        final int room = set.spacing() - set.separation();
        final long x =
                key.x() * set.spacing()
                        + (long) (unit(hash, SALT_X) * Math.max(1, room - size[0] + 1));
        final long z =
                key.z() * set.spacing()
                        + (long) (unit(hash, SALT_Z) * Math.max(1, room - size[2] + 1));
        final Fit fit =
                fit(structure, size, turns, x, z, seed, set.maxY(), set.minY(), set.biomes());
        if (fit.instance() == null) {
            return Placement.rejected(fit.reason());
        }
        final Instance instance = fit.instance();
        return new Placement(
                structure, List.of(instance), instance.bounds(), instance.footprint(), null);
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
        final StructureGroup group = structure.group();
        final int across = group.across();
        final int room = set.spacing() - set.separation();
        final long x =
                key.x() * set.spacing()
                        + (long) (unit(hash, SALT_X) * Math.max(1, room - across + 1));
        final long z =
                key.z() * set.spacing()
                        + (long) (unit(hash, SALT_Z) * Math.max(1, room - across + 1));
        final long midX = x + across / 2;
        final long midZ = z + across / 2;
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
        final int clear = structure.clearance();
        final Footprint footprint =
                new Footprint(
                        bounds.minX() - clear,
                        bounds.minY() - 1,
                        bounds.minZ() - clear,
                        bounds.maxX() + clear,
                        bounds.maxY() + clear,
                        bounds.maxZ() + clear);
        return new Placement(structure, List.copyOf(pieces), bounds, footprint, null);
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
        final int sizeX = size[0];
        final int sizeY = size[1];
        final int sizeZ = size[2];

        // The anchor: the top of the ground in the middle column
        final long midX = x + sizeX / 2;
        final long midZ = z + sizeZ / 2;
        final long anchor = ground(midX, midZ, from, to);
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
        for (int up = 0; up < structure.minAir(); ++up) {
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
        final int mask = World.CHUNK_SIZE - 1;
        return base.apply(ChunkPos.containing(x, y, z))
                .getBiome((int) x & mask, (int) y & mask, (int) z & mask);
    }

    /**
     * Find the top of the ground in a column: looking down, the first open position with solid
     * ground under it. Ground under water isn't ground.
     *
     * @param x The column's x.
     * @param z The column's z.
     * @param from The highest position to look at.
     * @param to The lowest position to look at.
     * @return The open position; {@link #NO_GROUND} if there is none, {@link #UNDER_WATER} if water
     *     covers it.
     */
    private long ground(long x, long z, long from, long to) {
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
     * Lay out a cell's blocks, sorted by chunk: each piece's foundation, template and the ground
     * cleared above it, and a group's paths.
     *
     * @param key The instance's cell.
     * @return Its blocks in each chunk it reaches.
     */
    private Map<ChunkPos, Part> layout(CellKey key) {
        final Placement placement = placements.get(key);
        final Map<ChunkPos, List<Integer>> indices = new HashMap<>();
        final Map<ChunkPos, List<Block>> blocks = new HashMap<>();
        final StructureGroup group = placement.structure().group();
        if (group != null && group.path() != null && group.center() != null) {
            paths(placement, indices, blocks);
        }
        for (Instance instance : placement.pieces()) {
            layPiece(instance, indices, blocks);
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
                if (structure.foundation() != null) {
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
     * Lay out a group's paths: from each piece's door, or its middle if it has none, straight to
     * the middle piece, over the top of the ground and around the pieces.
     *
     * @param placement The group's placement.
     * @param indices Each chunk's indices.
     * @param blocks Each chunk's blocks.
     */
    private void paths(
            Placement placement,
            Map<ChunkPos, List<Integer>> indices,
            Map<ChunkPos, List<Block>> blocks) {
        final Structure structure = placement.structure();
        final StructureGroup group = structure.group();
        final Instance middle = placement.pieces().getFirst();
        final long anchor = middle.y() + middle.structure().ground();
        final long from = anchor + structure.maxStep() + PATH_SLACK;
        final long to = anchor - structure.maxStep() - PATH_SLACK;
        final long endX = middle.x() + middle.sizeX() / 2;
        final long endZ = middle.z() + middle.sizeZ() / 2;
        for (int p = 1; p < placement.pieces().size(); ++p) {
            final Instance piece = placement.pieces().get(p);
            long startX = piece.x() + piece.sizeX() / 2;
            long startZ = piece.z() + piece.sizeZ() / 2;
            for (Template.Anchor door : shape(piece).anchors()) {
                if (DOOR_ANCHOR.equals(door.name())) {
                    startX = piece.x() + door.x();
                    startZ = piece.z() + door.z();
                    break;
                }
            }
            final long dx = endX - startX;
            final long dz = endZ - startZ;
            final long steps = Math.max(Math.abs(dx), Math.abs(dz));
            final boolean alongX = Math.abs(dx) >= Math.abs(dz);
            for (long step = 0; step <= steps; ++step) {
                final long x = startX + (steps == 0 ? 0 : Math.round((double) dx * step / steps));
                final long z = startZ + (steps == 0 ? 0 : Math.round((double) dz * step / steps));
                if (inside(middle, x, z)) {
                    break;
                }
                for (int w = 0; w < group.pathWidth(); ++w) {
                    final int side = w - (group.pathWidth() - 1) / 2;
                    final long px = alongX ? x : x + side;
                    final long pz = alongX ? z + side : z;
                    if (insideAny(placement.pieces(), px, pz)) {
                        continue;
                    }
                    final long here = ground(px, pz, from, to);
                    if (here != NO_GROUND && here != UNDER_WATER) {
                        add(indices, blocks, px, here - 1, pz, group.path());
                    }
                }
            }
        }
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
    private static void write(Chunk chunk, Part part) {
        final int size = World.CHUNK_SIZE;
        for (int i = 0; i < part.indices().length; ++i) {
            final int index = part.indices()[i];
            chunk.setBlock(
                    index % size, index / (size * size), index / size % size, part.blocks()[i]);
        }
    }

    /**
     * The block at a position, as the terrain and block rules make it.
     *
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @return The block.
     */
    private Block block(long x, long y, long z) {
        final int mask = World.CHUNK_SIZE - 1;
        return base.apply(ChunkPos.containing(x, y, z))
                .getBlock((int) x & mask, (int) y & mask, (int) z & mask);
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
