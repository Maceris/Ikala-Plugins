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
     * @param instance The structure, or null.
     * @param reason Why there is none, or null.
     */
    record Placement(Instance instance, String reason) {

        /** A cell that doesn't try. */
        static final Placement NONE = new Placement(null, "no roll");
    }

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
                if (structure.template() != null) {
                    final Template[] each = new Template[Template.TURNS];
                    for (int turn = 0; turn < Template.TURNS; ++turn) {
                        each[turn] = structure.template().turned(turn);
                    }
                    turned.putIfAbsent(structure, each);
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
                    (key, instance) -> {
                        if (instance.bounds().reaches(pos)) {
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
                    (key, instance) -> {
                        if (instance.footprint().reaches(pos)) {
                            out.add(instance.footprint());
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
     * What to do with an instance whose cell is near a chunk.
     *
     * @see Structures#forEachCell
     */
    @FunctionalInterface
    private interface CellAction {

        /**
         * Act on an instance.
         *
         * @param key Its cell.
         * @param instance The instance.
         */
        void accept(CellKey key, Instance instance);
    }

    /**
     * Visit the instances of every cell of a set whose structure could reach a chunk.
     *
     * @param s The set's index.
     * @param pos The chunk.
     * @param action What to do with each instance.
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
                final Instance instance = placements.get(key).instance();
                if (instance != null) {
                    action.accept(key, instance);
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
            most =
                    Math.max(
                            most,
                            structure.ground()
                                    + structure.maxStep()
                                    + structure.foundationDepth()
                                    + structure.clearance()
                                    + 1);
        }
        return most;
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
            most =
                    Math.max(
                            most,
                            structure.largestY()
                                    + structure.maxStep()
                                    + structure.carveHeight()
                                    + structure.clearance());
        }
        return most;
    }

    /**
     * Work out what a cell holds.
     *
     * @param key The cell.
     * @return Its placement.
     */
    private Placement place(CellKey key) {
        final StructureSet set = sets.get(key.set());
        final long hash = WorldgenHash.combine(set.salt(), WorldgenHash.combine(key.x(), key.z()));
        if (unit(hash, SALT_CHANCE) >= set.chance()) {
            return Placement.NONE;
        }
        final Structure structure = set.pick(unit(hash, SALT_PICK));
        final int turns = structure.turns() ? (int) (unit(hash, SALT_TURN) * Template.TURNS) : 0;
        final long seed = WorldgenHash.mix64(hash ^ SALT_SEED);
        final int sizeX;
        final int sizeY;
        final int sizeZ;
        if (structure.template() != null) {
            final Template template = turned.get(structure)[turns];
            sizeX = template.sizeX();
            sizeY = template.sizeY();
            sizeZ = template.sizeZ();
        } else {
            final Buildings.Size size = Buildings.size(structure.building(), seed);
            final boolean across = turns % 2 == 1;
            sizeX = across ? Buildings.sizeZ(size) : Buildings.sizeX(size);
            sizeY = Buildings.sizeY(structure.building(), size);
            sizeZ = across ? Buildings.sizeX(size) : Buildings.sizeZ(size);
        }
        final int room = set.spacing() - set.separation();
        final long x =
                key.x() * set.spacing()
                        + (long) (unit(hash, SALT_X) * Math.max(1, room - sizeX + 1));
        final long z =
                key.z() * set.spacing()
                        + (long) (unit(hash, SALT_Z) * Math.max(1, room - sizeZ + 1));

        // The anchor: the top of the ground in the middle column
        final long midX = x + sizeX / 2;
        final long midZ = z + sizeZ / 2;
        final long anchor = ground(midX, midZ, set.maxY(), set.minY());
        if (anchor == NO_GROUND) {
            return new Placement(null, "no ground");
        }
        if (anchor == UNDER_WATER) {
            return new Placement(null, "under water");
        }
        final int mask = World.CHUNK_SIZE - 1;
        final String biome =
                base.apply(ChunkPos.containing(midX, anchor, midZ))
                        .getBiome((int) midX & mask, (int) anchor & mask, (int) midZ & mask);
        if (!set.biomes().contains(biome)) {
            return new Placement(null, "biome " + biome);
        }
        for (int up = 0; up < structure.minAir(); ++up) {
            if (!World.AIR.equals(block(midX, anchor + up, midZ))) {
                return new Placement(null, "no room above");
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
                    return new Placement(null, "ground too steep");
                }
                if (here == UNDER_WATER) {
                    return new Placement(null, "water under it");
                }
                grounds[tz * sizeX + tx] = here;
                if (here < bottom && structure.foundation() != null) {
                    if (bottom - here > structure.foundationDepth()) {
                        return new Placement(null, "foundation too deep");
                    }
                    fill += bottom - here;
                    lowest = Math.min(lowest, here);
                }
                if (here > anchor) {
                    if (here - top > structure.carveHeight()) {
                        return new Placement(null, "buried too deep");
                    }
                    cut += here - anchor;
                    highest = Math.max(highest, here - 1);
                }
            }
        }
        if (cut > structure.cutBudget()) {
            return new Placement(null, "cut " + cut + " over budget");
        }
        if (fill > structure.fillBudget()) {
            return new Placement(null, "fill " + fill + " over budget");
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
        return new Placement(
                new Instance(
                        structure, sizeX, sizeY, sizeZ, turns, x, bottom, z, grounds, seed, bounds,
                        footprint),
                null);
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
     * Lay out an instance's blocks, sorted by chunk: its foundation, its template and the ground
     * cleared above it.
     *
     * @param key The instance's cell.
     * @return Its blocks in each chunk it reaches.
     */
    private Map<ChunkPos, Part> layout(CellKey key) {
        final Instance instance = placements.get(key).instance();
        final Template template = shape(instance);
        final Structure structure = instance.structure();
        final Map<ChunkPos, List<Integer>> indices = new HashMap<>();
        final Map<ChunkPos, List<Block>> blocks = new HashMap<>();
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
