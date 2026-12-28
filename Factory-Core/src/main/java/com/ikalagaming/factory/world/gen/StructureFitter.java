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
 * Fits structures to the ground: finds the ground, checks it against what a structure can stand on,
 * and picks its look by the style of the biome. See {@link Structures}.
 */
final class StructureFitter {

    /**
     * How far above and below the probe's answer the ground is looked for in chunks, in blocks: the
     * probe and chunks rarely disagree by more than the terrain lattice's height.
     */
    private static final int PROBE_WINDOW = 16;

    /** How many times wider the window is when the ground isn't in the first one. */
    private static final int PROBE_WIDER = 4;

    /** The anchor a path starts from, at a piece's door. */
    static final String DOOR_ANCHOR = "door";

    /** The structure sets, in order. */
    private final List<StructureSet> sets;

    /** Each structure's template in each turn. */
    private final Map<Structure, Template[]> turned = new IdentityHashMap<>();

    /** Chunks generated to the block rules stage. */
    private final Function<ChunkPos, Chunk> base;

    /**
     * Where the air, fluid and solid ground are, which is all a fit needs: no block rules or
     * biomes.
     */
    private final Structures.ShapeAt shape;

    /** The biome at a position, as generating its chunk chooses it. */
    private final Structures.BiomeAt biomeAt;

    /** The blocks fluids fill with, which aren't ground. */
    private final Set<String> fluidBlocks;

    /** Where the ground is roughly, so a cell can look for it over thousands of blocks; or null. */
    private final TerrainProbe probe;

    /** Each biome's structures in its style, by the structures as written; none in most biomes. */
    private final Map<String, Map<Structure, Structure>> styled = new HashMap<>();

    /** The style each structure that has one is in. */
    private final Map<Structure, String> styleNames = new IdentityHashMap<>();

    /**
     * Set up for some structure sets.
     *
     * @param sets The structure sets, in order.
     * @param base Finds a chunk generated to the block rules stage.
     * @param shape Finds what the terrain and fluids make a position.
     * @param biomeAt Finds the biome at a position; null to read it from the chunks {@code base}
     *     finds.
     * @param fluidBlocks The names of blocks fluids fill with.
     * @param probe Where the ground is roughly, or null.
     */
    StructureFitter(
            @NonNull List<StructureSet> sets,
            @NonNull Function<ChunkPos, Chunk> base,
            @NonNull Structures.ShapeAt shape,
            Structures.BiomeAt biomeAt,
            @NonNull Set<String> fluidBlocks,
            TerrainProbe probe) {
        this.sets = sets;
        this.base = base;
        this.shape = shape;
        this.biomeAt = biomeAt;
        this.fluidBlocks = Set.copyOf(fluidBlocks);
        this.probe = probe;
    }

    /**
     * Make every structure's copy in each style, and keep their templates turned.
     *
     * @param styles The styles.
     * @param roadKinds The kinds of road, whose stops have styles too.
     */
    void styleAll(List<SettlementStyle> styles, List<RoadKind> roadKinds) {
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
    Structure styled(Structure structure, long midX, long midZ, long from, long to) {
        if (styled.isEmpty()) {
            return structure;
        }
        final long ground = ground(midX, midZ, from, to);
        if (ground == Structures.NO_GROUND || ground == Structures.UNDER_WATER) {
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
     * Keep a template structure's template in each turn.
     *
     * @param structure The structure.
     */
    void turnTemplates(Structure structure) {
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
     * An instance's blocks: its template turned, or its building put together and turned.
     *
     * @param instance The instance.
     * @return Its template.
     */
    Template shape(@NonNull Structures.Instance instance) {
        final Structure structure = instance.structure();
        if (structure.template() != null) {
            return turned.get(structure)[instance.turns()];
        }
        return Buildings.make(structure.id(), structure.building(), instance.seed())
                .turned(instance.turns());
    }

    /**
     * A set's structures as written and in every style.
     *
     * @param set The set.
     * @return The structures.
     */
    List<Structure> inEveryStyle(StructureSet set) {
        final List<Structure> out = new ArrayList<>(set.structures());
        for (Map<Structure, Structure> copies : styled.values()) {
            set.structures().forEach(structure -> out.add(copies.get(structure)));
        }
        return out;
    }

    /**
     * Where a piece's door is, or its middle if it has none.
     *
     * @param piece The piece.
     * @return Its x and z.
     */
    long[] door(Structures.Instance piece) {
        for (Template.Anchor door : shape(piece).anchors()) {
            if (DOOR_ANCHOR.equals(door.name())) {
                return new long[] {piece.x() + door.x(), piece.z() + door.z()};
            }
        }
        return new long[] {piece.x() + piece.sizeX() / 2, piece.z() + piece.sizeZ() / 2};
    }

    /**
     * A structure's size once turned: a template's, or a building's rolled from its seed.
     *
     * @param structure The structure, not a group.
     * @param turns How many quarter turns.
     * @param seed Its own seed.
     * @return Its size west to east, its height and its size north to south.
     */
    int[] size(Structure structure, int turns, long seed) {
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
     * A structure fitted to the ground, or why it didn't fit.
     *
     * @param instance The structure, or null.
     * @param reason Why it didn't fit, or null.
     */
    record Fit(Structures.Instance instance, String reason) {}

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
    Fit fit(
            Structure structure,
            int[] size,
            int turns,
            long x,
            long z,
            long seed,
            long from,
            long to,
            Set<String> biomes) {
        return fit(structure, size, turns, x, z, seed, from, to, biomes, Structures.NO_GROUND);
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
    Fit fitAt(Structure structure, int[] size, int turns, long x, long z, long seed, long level) {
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
     * @param level Its anchor's height, or {@link Structures#NO_GROUND} to find it on the ground.
     * @return The instance, or why it doesn't fit.
     */
    Fit fit(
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
        final boolean given = level != Structures.NO_GROUND;
        final long anchor = given ? level : ground(midX, midZ, from, to);
        if (anchor == Structures.NO_GROUND) {
            return new Fit(null, "no ground");
        }
        if (anchor == Structures.UNDER_WATER) {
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
                if (here == Structures.NO_GROUND) {
                    return new Fit(null, "ground too steep");
                }
                if (here == Structures.UNDER_WATER) {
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
        final Footprint footprint = bounds.cleared(structure.clearance());
        return new Fit(
                new Structures.Instance(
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
    String biome(long x, long y, long z) {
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
     * @return The open position; {@link Structures#NO_GROUND} if there is none, {@link
     *     Structures#UNDER_WATER} if water covers it.
     */
    long ground(long x, long z, long from, long to) {
        if (probe == null || from - to <= 2L * PROBE_WIDER * PROBE_WINDOW) {
            return scan(x, z, from, to);
        }
        // A tall search: look only near where the terrain functions put the ground
        final TerrainProbe.Column column = probe.column((int) x, (int) z);
        if (column.ground() == TerrainProbe.NONE) {
            return column.wet() ? Structures.UNDER_WATER : Structures.NO_GROUND;
        }
        for (int window = PROBE_WINDOW;
                window <= PROBE_WIDER * PROBE_WINDOW;
                window *= PROBE_WIDER) {
            final long top = Math.min(from, (long) column.ground() + column.depth() + window);
            final long bottom = Math.max(to, (long) column.ground() - window);
            if (top < bottom) {
                return Structures.NO_GROUND;
            }
            final long found = scan(x, z, top, bottom);
            if (found != Structures.NO_GROUND || top == from) {
                return found;
            }
        }
        return Structures.NO_GROUND;
    }

    /**
     * Find the top of the ground in a column by looking at every block, as {@link #ground} does.
     *
     * @param x The column's x.
     * @param z The column's z.
     * @param from The highest position to look at.
     * @param to The lowest position to look at.
     * @return The open position; {@link Structures#NO_GROUND} if there is none, {@link
     *     Structures#UNDER_WATER} if water covers it.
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
                return Structures.UNDER_WATER;
            }
            // Solid ground: the position above is the answer, if it was open
            return open ? y + 1 : Structures.NO_GROUND;
        }
        return Structures.NO_GROUND;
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
    Block block(long x, long y, long z) {
        return shape.block(x, y, z);
    }
}
