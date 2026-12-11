package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.Medium;
import com.ikalagaming.factory.world.SizeClass;
import com.ikalagaming.factory.world.World;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Builds {@link NavChunk}s from chunks. A chunk's places depend on the cells around it, out to the
 * reach of the largest body, so the builder reads the neighboring chunks too; a missing one is
 * solid, as unloaded chunks are for movement. Safe to run on any thread, as long as the chunks
 * aren't changed while it reads them.
 */
public final class NavBuilder {

    /** How many cells below a place along x or z a body's box can reach. */
    public static final int REACH_LOW;

    /** How many cells above a place along x or z a body's box can reach. */
    public static final int REACH_HIGH;

    /** How many cells above a place a body's box can reach, standing on the highest floor. */
    public static final int REACH_UP;

    /** How many cells below a place matter: the one it stands on. */
    public static final int REACH_DOWN = 1;

    static {
        int low = 0;
        int high = 0;
        int up = 0;
        for (SizeClass size : SizeClass.values()) {
            low = Math.max(low, -Math.floorDiv(size.low(), BlockShape.CELL));
            high = Math.max(high, Math.floorDiv(size.high() - 1, BlockShape.CELL));
            up = Math.max(up, (BlockShape.CELL - 1 + size.height() - 1) / BlockShape.CELL);
        }
        REACH_LOW = low;
        REACH_HIGH = high;
        REACH_UP = up;
    }

    /** The grid's size along x and z: the chunk and the reach on both sides. */
    private static final int SPAN = World.CHUNK_SIZE + REACH_LOW + REACH_HIGH;

    /** The grid's height: the chunk, the cell below it and the reach above. */
    private static final int HEIGHT = World.CHUNK_SIZE + REACH_DOWN + REACH_UP;

    /** How many chunks a build reads: the chunk and its 26 neighbors. */
    private static final int NEIGHBORHOOD = 27;

    /** The cells around the chunk, x fastest, then z, then y, offset by the reach. */
    private final NavCell[] grid = new NavCell[SPAN * SPAN * HEIGHT];

    /** Whether every cell around the chunk is open air a flier may be in, as a chunk of sky is. */
    private boolean allAir = true;

    /** What a water cell's clearance adds, so water and air never share a leaf. */
    private static final int WATER_CLEARANCE = 8;

    /** A builder for one build. */
    private NavBuilder() {}

    /**
     * Build a chunk's summary.
     *
     * @param pos The chunk.
     * @param version The version to give it.
     * @param chunks Finds the chunk and its neighbors, or gives null for one that's missing. They
     *     must not change during the build.
     * @param blocks Each block's cell.
     * @return The summary.
     */
    public static NavChunk build(
            @NonNull ChunkPos pos,
            long version,
            @NonNull Function<ChunkPos, Chunk> chunks,
            @NonNull NavBlocks blocks) {
        final NavBuilder builder = new NavBuilder();
        builder.fill(pos, chunks, blocks);
        return builder.summarize(pos, version);
    }

    /**
     * Where a cell is in the grid.
     *
     * @param x The x coordinate within the chunk, from -{@link #REACH_LOW}.
     * @param y The y coordinate within the chunk, from -{@link #REACH_DOWN}.
     * @param z The z coordinate within the chunk, from -{@link #REACH_LOW}.
     * @return The index.
     */
    private static int at(int x, int y, int z) {
        return x + REACH_LOW + SPAN * (z + REACH_LOW + SPAN * (y + REACH_DOWN));
    }

    /**
     * Read the cells around a chunk.
     *
     * @param pos The chunk.
     * @param chunks Finds chunks.
     * @param blocks Each block's cell.
     */
    private void fill(ChunkPos pos, Function<ChunkPos, Chunk> chunks, NavBlocks blocks) {
        // The chunk and its neighbors, by offset from -1 to 1 on each axis, with their palettes
        // as cells, each worked out once
        final Chunk[] near = new Chunk[NEIGHBORHOOD];
        final NavCell[][] palettes = new NavCell[NEIGHBORHOOD][];
        for (int dy = -1; dy <= 1; ++dy) {
            for (int dz = -1; dz <= 1; ++dz) {
                for (int dx = -1; dx <= 1; ++dx) {
                    final Chunk chunk =
                            chunks.apply(new ChunkPos(pos.x() + dx, pos.y() + dy, pos.z() + dz));
                    final int slot = neighbor(dx, dy, dz);
                    near[slot] = chunk;
                    palettes[slot] = chunk == null ? null : paletteOf(chunk, blocks);
                }
            }
        }
        for (int y = -REACH_DOWN; y < World.CHUNK_SIZE + REACH_UP; ++y) {
            final int chunkY = Math.floorDiv(y, World.CHUNK_SIZE);
            final int inY = Math.floorMod(y, World.CHUNK_SIZE);
            for (int z = -REACH_LOW; z < World.CHUNK_SIZE + REACH_HIGH; ++z) {
                final int chunkZ = Math.floorDiv(z, World.CHUNK_SIZE);
                final int inZ = Math.floorMod(z, World.CHUNK_SIZE);
                for (int x = -REACH_LOW; x < World.CHUNK_SIZE + REACH_HIGH; ++x) {
                    final int slot = neighbor(Math.floorDiv(x, World.CHUNK_SIZE), chunkY, chunkZ);
                    final Chunk chunk = near[slot];
                    final NavCell cell =
                            chunk == null
                                    ? NavCell.FULL
                                    : palettes[slot][
                                            chunk.paletteIndex(
                                                    Math.floorMod(x, World.CHUNK_SIZE), inY, inZ)];
                    grid[at(x, y, z)] = cell;
                    allAir &= flownThrough(cell);
                }
            }
        }
    }

    /**
     * Whether a cell is open water a swimmer may be in: a fluid without boxes, nothing to climb,
     * and not a door or harmful.
     *
     * @param cell The cell.
     * @return True if it is.
     */
    private static boolean swumThrough(NavCell cell) {
        return cell.kind() == BlockShape.Kind.OPEN
                && cell.medium() == Medium.FLUID
                && cell.climbFaces() == 0
                && cell.marks() == 0;
    }

    /**
     * The largest class that fits with its feet at a cell's bottom and is under water there to two
     * thirds of its height, as movement swims it.
     *
     * @param x The x coordinate within the chunk.
     * @param y The y coordinate within the chunk.
     * @param z The z coordinate within the chunk.
     * @return The class, or null if none.
     */
    private SizeClass largestUnder(int x, int y, int z) {
        SizeClass fits = null;
        for (SizeClass size : SizeClass.values()) {
            if (!fits(size, x, y, z, 0) || !under(size, x, y, z)) {
                break;
            }
            fits = size;
        }
        return fits;
    }

    /**
     * Whether the cells from one up to two thirds of a class's height above its bottom are all
     * fluid.
     *
     * @param size The class.
     * @param x The x coordinate within the chunk.
     * @param y The y coordinate within the chunk.
     * @param z The z coordinate within the chunk.
     * @return True if they are.
     */
    private boolean under(SizeClass size, int x, int y, int z) {
        final int top = y + size.height() * 2 / 3 / BlockShape.CELL;
        for (int cy = y; cy <= top; ++cy) {
            if (grid[at(x, cy, z)].medium() != Medium.FLUID) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether a cell is open air a flier may be in: no boxes, nothing to climb, no fluid or web,
     * and not a door or harmful.
     *
     * @param cell The cell.
     * @return True if it is.
     */
    private static boolean flownThrough(NavCell cell) {
        return cell.kind() == BlockShape.Kind.OPEN
                && cell.medium() == Medium.AIR
                && cell.climbFaces() == 0
                && cell.marks() == 0;
    }

    /**
     * Where a neighbor is in the build's neighbor arrays.
     *
     * @param dx Its offset along x, from -1 to 1.
     * @param dy Its offset along y.
     * @param dz Its offset along z.
     * @return The slot.
     */
    private static int neighbor(int dx, int dy, int dz) {
        return dx + 1 + 3 * (dz + 1 + 3 * (dy + 1));
    }

    /**
     * A chunk's palette as cells.
     *
     * @param chunk The chunk.
     * @param blocks Each block's cell.
     * @return The cells, in palette order.
     */
    private static NavCell[] paletteOf(Chunk chunk, NavBlocks blocks) {
        final List<Block> palette = chunk.paletteBlocks();
        final NavCell[] cells = new NavCell[palette.size()];
        for (int i = 0; i < cells.length; ++i) {
            cells[i] = blocks.cell(palette.get(i));
        }
        return cells;
    }

    /**
     * Find the chunk's places and pack its cells.
     *
     * @param pos The chunk.
     * @param version The version to give it.
     * @return The summary.
     */
    private NavChunk summarize(ChunkPos pos, long version) {
        final List<NavCell> palette = new ArrayList<>();
        final Map<NavCell, Short> paletteIndex = new HashMap<>();
        final short[] cells = new short[World.CHUNK_VOLUME];
        final byte[] places = new byte[World.CHUNK_VOLUME];
        boolean anyPlace = false;
        for (int y = 0; y < World.CHUNK_SIZE; ++y) {
            for (int z = 0; z < World.CHUNK_SIZE; ++z) {
                for (int x = 0; x < World.CHUNK_SIZE; ++x) {
                    final NavCell cell = grid[at(x, y, z)];
                    final int index = Chunk.index(x, y, z);
                    cells[index] =
                            paletteIndex.computeIfAbsent(
                                    cell,
                                    key -> {
                                        palette.add(key);
                                        return (short) (palette.size() - 1);
                                    });
                    final int floor = floor(x, y, z);
                    if (floor < 0) {
                        if (cell.climbFaces() != 0) {
                            final SizeClass clings = largestFit(x, y, z, 0);
                            if (clings != null) {
                                places[index] = NavChunk.packCling(clings);
                                anyPlace = true;
                            }
                        }
                        continue;
                    }
                    final SizeClass fits = largestFit(x, y, z, floor);
                    if (fits != null) {
                        places[index] = NavChunk.pack(fits, floor);
                        anyPlace = true;
                    }
                }
            }
        }
        if (allAir) {
            // Sky: every cell fits every class, in leaves as large as boxes
            return new NavChunk(
                    pos,
                    version,
                    palette.toArray(new NavCell[0]),
                    palette.size() == 1 ? null : cells,
                    anyPlace ? places : null,
                    null,
                    NavChunk.packAir(SizeClass.GARGANTUAN, NavChunk.TOP_LEVEL));
        }
        final byte[] air = air(places);
        byte first = air[0];
        boolean same = true;
        for (byte packed : air) {
            same &= packed == first;
        }
        return new NavChunk(
                pos,
                version,
                palette.toArray(new NavCell[0]),
                palette.size() == 1 ? null : cells,
                anyPlace ? places : null,
                same ? null : air,
                first);
    }

    /**
     * Find the chunk's air: the largest class that fits in each open air cell that isn't a place,
     * with its feet at the cell's bottom, and the leaves those cells make in each box.
     *
     * @param places The cells' places.
     * @return Each cell's packed air.
     */
    private byte[] air(byte[] places) {
        final byte[] clearance = new byte[World.CHUNK_VOLUME];
        for (int y = 0; y < World.CHUNK_SIZE; ++y) {
            for (int z = 0; z < World.CHUNK_SIZE; ++z) {
                for (int x = 0; x < World.CHUNK_SIZE; ++x) {
                    final int index = Chunk.index(x, y, z);
                    if (places[index] != 0) {
                        continue;
                    }
                    final NavCell cell = grid[at(x, y, z)];
                    if (flownThrough(cell)) {
                        final SizeClass fits = largestFit(x, y, z, 0);
                        if (fits != null) {
                            clearance[index] = (byte) (fits.ordinal() + 1);
                        }
                    } else if (swumThrough(cell)) {
                        final SizeClass fits = largestUnder(x, y, z);
                        if (fits != null) {
                            // Water leaves never join air ones
                            clearance[index] = (byte) (fits.ordinal() + 1 + WATER_CLEARANCE);
                        }
                    }
                }
            }
        }
        final byte[] air = new byte[World.CHUNK_VOLUME];
        for (int y = 0; y < World.CHUNK_SIZE; y += ChunkGroups.BOX) {
            for (int z = 0; z < World.CHUNK_SIZE; z += ChunkGroups.BOX) {
                for (int x = 0; x < World.CHUNK_SIZE; x += ChunkGroups.BOX) {
                    leaves(clearance, air, x, y, z, NavChunk.TOP_LEVEL);
                }
            }
        }
        return air;
    }

    /**
     * Mark the leaves of a cube: the cube itself if all its cells have the same clearance, else its
     * eight halves, down to single cells.
     *
     * @param clearance Each cell's clearance, its class plus one, 0 for none.
     * @param air Gets each cell's packed air.
     * @param x The cube's lowest x within the chunk.
     * @param y Its lowest y.
     * @param z Its lowest z.
     * @param level Its level: its side is {@code 1 << level}.
     */
    private static void leaves(byte[] clearance, byte[] air, int x, int y, int z, int level) {
        final int side = 1 << level;
        final byte first = clearance[Chunk.index(x, y, z)];
        boolean same = true;
        for (int dy = 0; dy < side && same; ++dy) {
            for (int dz = 0; dz < side && same; ++dz) {
                for (int dx = 0; dx < side && same; ++dx) {
                    same = clearance[Chunk.index(x + dx, y + dy, z + dz)] == first;
                }
            }
        }
        if (same || level == 0) {
            if (first == 0) {
                return;
            }
            final boolean water = first > WATER_CLEARANCE;
            final byte packed =
                    NavChunk.packLeaf(
                            SizeClass.of(first - 1 - (water ? WATER_CLEARANCE : 0)), level, water);
            for (int dy = 0; dy < side; ++dy) {
                for (int dz = 0; dz < side; ++dz) {
                    for (int dx = 0; dx < side; ++dx) {
                        air[Chunk.index(x + dx, y + dy, z + dz)] = packed;
                    }
                }
            }
            return;
        }
        final int half = side / 2;
        for (int dy = 0; dy < side; dy += half) {
            for (int dz = 0; dz < side; dz += half) {
                for (int dx = 0; dx < side; dx += half) {
                    leaves(clearance, air, x + dx, y + dy, z + dz, level - 1);
                }
            }
        }
    }

    /**
     * The largest class whose box, standing on a floor in a cell, touches no block's boxes.
     *
     * @param x The x coordinate within the chunk.
     * @param y The y coordinate within the chunk.
     * @param z The z coordinate within the chunk.
     * @param floor The floor, in grid steps above the cell's bottom.
     * @return The class, or null if not even the smallest fits.
     */
    private SizeClass largestFit(int x, int y, int z, int floor) {
        SizeClass fits = null;
        for (SizeClass size : SizeClass.values()) {
            // Each class's box holds the smaller ones', so the first miss ends it
            if (!fits(size, x, y, z, floor)) {
                break;
            }
            fits = size;
        }
        return fits;
    }

    /**
     * Where a body would stand in a cell.
     *
     * @param x The x coordinate within the chunk.
     * @param y The y coordinate within the chunk.
     * @param z The z coordinate within the chunk.
     * @return The floor above the cell's bottom in grid steps, or -1 if nothing holds a body up
     *     there.
     */
    private int floor(int x, int y, int z) {
        final NavCell cell = grid[at(x, y, z)];
        return switch (cell.kind()) {
            case FULL -> -1;
            case SHAPED -> {
                if (cell.nav().bottom() == 0) {
                    // Standing on its own boxes, unless they fill it to the top
                    yield cell.nav().top() < BlockShape.CELL ? cell.nav().top() : -1;
                }
                yield onBelow(x, y, z);
            }
            case OPEN -> onBelow(x, y, z);
        };
    }

    /**
     * Whether a body stands on the top of the cell below.
     *
     * @param x The x coordinate within the chunk.
     * @param y The y coordinate within the chunk.
     * @param z The z coordinate within the chunk.
     * @return 0, the floor, if the cell below reaches the top of its cell, else -1.
     */
    private int onBelow(int x, int y, int z) {
        return grid[at(x, y - 1, z)].nav().top() == BlockShape.CELL ? 0 : -1;
    }

    /**
     * Whether a class's box, standing on a floor in a cell, touches no block's boxes. Touching a
     * face is fine; only overlapping counts.
     *
     * @param size The class.
     * @param x The x coordinate within the chunk.
     * @param y The y coordinate within the chunk.
     * @param z The z coordinate within the chunk.
     * @param floor The floor, in grid steps above the cell's bottom.
     * @return True if the box is clear.
     */
    private boolean fits(SizeClass size, int x, int y, int z, int floor) {
        final int minX = x * BlockShape.CELL + size.low();
        final int maxX = x * BlockShape.CELL + size.high();
        final int minY = y * BlockShape.CELL + floor;
        final int maxY = minY + size.height();
        final int minZ = z * BlockShape.CELL + size.low();
        final int maxZ = z * BlockShape.CELL + size.high();
        for (int cy = Math.floorDiv(minY, BlockShape.CELL);
                cy <= Math.floorDiv(maxY - 1, BlockShape.CELL);
                ++cy) {
            for (int cz = Math.floorDiv(minZ, BlockShape.CELL);
                    cz <= Math.floorDiv(maxZ - 1, BlockShape.CELL);
                    ++cz) {
                for (int cx = Math.floorDiv(minX, BlockShape.CELL);
                        cx <= Math.floorDiv(maxX - 1, BlockShape.CELL);
                        ++cx) {
                    final NavCell cell = grid[at(cx, cy, cz)];
                    switch (cell.kind()) {
                        case OPEN -> {
                            // Nothing to touch
                        }
                        case FULL -> {
                            return false;
                        }
                        case SHAPED -> {
                            if (overlaps(
                                    cell.shape(),
                                    cx * BlockShape.CELL,
                                    cy * BlockShape.CELL,
                                    cz * BlockShape.CELL,
                                    minX,
                                    minY,
                                    minZ,
                                    maxX,
                                    maxY,
                                    maxZ)) {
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
     * Whether any of a shape's boxes overlaps a box.
     *
     * @param shape The shape.
     * @param baseX Where the shape's cell starts along x, in grid steps.
     * @param baseY Where it starts along y.
     * @param baseZ Where it starts along z.
     * @param minX The box's low x, in grid steps.
     * @param minY The box's low y.
     * @param minZ The box's low z.
     * @param maxX The box's high x.
     * @param maxY The box's high y.
     * @param maxZ The box's high z.
     * @return True if they overlap.
     */
    @SuppressWarnings("java:S107") // A box and a shape's place are nine numbers
    static boolean overlaps(
            BlockShape shape,
            int baseX,
            int baseY,
            int baseZ,
            int minX,
            int minY,
            int minZ,
            int maxX,
            int maxY,
            int maxZ) {
        for (int box = 0; box < shape.boxCount(); ++box) {
            if (baseX + shape.get(box, BlockShape.MIN_X) < maxX
                    && minX < baseX + shape.get(box, BlockShape.MAX_X)
                    && baseY + shape.get(box, BlockShape.MIN_Y) < maxY
                    && minY < baseY + shape.get(box, BlockShape.MAX_Y)
                    && baseZ + shape.get(box, BlockShape.MIN_Z) < maxZ
                    && minZ < baseZ + shape.get(box, BlockShape.MAX_Z)) {
                return true;
            }
        }
        return false;
    }
}
