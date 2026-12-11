package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.SizeClass;
import com.ikalagaming.factory.world.World;

import lombok.NonNull;

import java.util.Arrays;

/**
 * Navigation's summary of one chunk, shared by every size class and profile: each cell's {@link
 * NavCell}, and the standing and clinging places with the largest class that fits each. Immutable,
 * so searches read it without locks; a change in the world makes a new one with a higher version.
 *
 * <p>A cell is a standing place when a body can stand in it: on top of the cell below when that
 * reaches the top of its cell, or on the cell's own boxes when they start at its bottom and stop
 * short of its top, like a slab. The floor is how high the feet are above the cell's bottom, in
 * 1/16 m grid steps. A cell with a climbable face and no floor, where a body fits with its feet at
 * the cell's bottom, is a clinging place instead: only climbers get there, and hold on. Coordinates
 * are within the chunk, laid out as {@link Chunk#index}.
 *
 * <p>Open air that is neither, where a body fits with its feet at the cell's bottom, is kept for
 * fliers as the leaves of an octree inside each 4 x 4 x 4 box: cubes 4, 2 or 1 blocks on a side,
 * lined up on their size, whose cells all have the same largest class that fits. Water is kept for
 * swimmers the same way, where a body fits and is under water to two thirds of its height; a leaf
 * is all air or all water. A leaf is one place, named by its lowest corner. See the Navigation
 * design doc, "Places".
 */
public final class NavChunk {

    /** A place's floor, in its low bits. */
    private static final int FLOOR_MASK = 0xF;

    /** How far up a place's class is stored. */
    private static final int CLASS_SHIFT = 4;

    /** The bit of a place a body only clings at, with its class in the bits below and no floor. */
    private static final int CLING = 0x80;

    /** How far up an air cell's leaf level is stored: 0, 1 or 2 for sides of 1, 2 or 4. */
    private static final int LEVEL_SHIFT = 3;

    /** An air cell's class, plus one, in its low bits. */
    private static final int AIR_CLASS_MASK = 0x7;

    /** The bit of a cell's leaf that says it is water, not air. */
    private static final int WATER = 0x20;

    /** The largest leaf level: a side of 4, a whole level 1 box. */
    public static final int TOP_LEVEL = 2;

    /** The chunk. */
    private final ChunkPos pos;

    /** When it was built: larger is newer. */
    private final long version;

    /** The distinct cells, indexed by {@link #cells}. */
    private final NavCell[] palette;

    /** The most palette entries {@link #smallCells} can index. */
    private static final int SMALL_PALETTE = 256;

    /**
     * Each cell's index in {@link #palette}, unsigned, when there are at most {@value
     * #SMALL_PALETTE} entries and more than one; else null.
     */
    private final byte[] smallCells;

    /** Each cell's index in {@link #palette}, when there are too many for bytes; else null. */
    private final short[] cells;

    /**
     * Each cell's place: 0 for none, else the largest class that fits plus one, shifted by {@value
     * #CLASS_SHIFT}, with the floor in the low bits, or {@value #CLING} set for a clinging place.
     * Null when there are no places.
     */
    private final byte[] places;

    /**
     * Each cell's air: 0 for none, else the largest class that fits plus one, with its leaf's level
     * shifted by {@value #LEVEL_SHIFT}. Null when every cell has the same, {@link #airAll}.
     */
    private final byte[] air;

    /** Every cell's air, when they are all the same. */
    private final byte airAll;

    /** How many air leaves there are. */
    private final int airCount;

    /** How many standing places there are. */
    private final int placeCount;

    /** How many clinging places there are. */
    private final int clingCount;

    /** Whether any cell is a door or harmful, so most chunks skip looking. */
    private final boolean marked;

    /**
     * A summary.
     *
     * @param pos The chunk.
     * @param version When it was built.
     * @param palette The distinct cells, not shared.
     * @param cells Each cell's palette index, or null if all are the first; not shared.
     * @param places Each cell's packed place, or null if none; not shared.
     */
    NavChunk(
            @NonNull ChunkPos pos,
            long version,
            @NonNull NavCell[] palette,
            short[] cells,
            byte[] places) {
        this(pos, version, palette, cells, places, null, (byte) 0);
    }

    /**
     * A summary with air.
     *
     * @param pos The chunk.
     * @param version When it was built.
     * @param palette The distinct cells, not shared.
     * @param cells Each cell's palette index, or null if all are the first; not shared.
     * @param places Each cell's packed place, or null if none; not shared.
     * @param air Each cell's packed air ({@link #packAir}), or null if all are the same; not
     *     shared.
     * @param airAll Every cell's packed air, when air is null.
     */
    NavChunk(
            @NonNull ChunkPos pos,
            long version,
            @NonNull NavCell[] palette,
            short[] cells,
            byte[] places,
            byte[] air,
            byte airAll) {
        this.pos = pos;
        this.air = air;
        this.airAll = air == null ? airAll : 0;
        int leaves = 0;
        for (int i = 0; i < World.CHUNK_VOLUME; ++i) {
            final int packed = airAt(i);
            if (packed != 0 && isCorner(i, packed)) {
                ++leaves;
            }
        }
        airCount = leaves;
        this.version = version;
        this.palette = palette;
        if (cells != null && palette.length <= SMALL_PALETTE) {
            smallCells = new byte[cells.length];
            for (int i = 0; i < cells.length; ++i) {
                smallCells[i] = (byte) cells[i];
            }
            this.cells = null;
        } else {
            smallCells = null;
            this.cells = cells;
        }
        this.places = places;
        int count = 0;
        int clings = 0;
        if (places != null) {
            for (byte place : places) {
                if ((place & CLING) != 0) {
                    ++clings;
                } else if (place != 0) {
                    ++count;
                }
            }
        }
        placeCount = count;
        clingCount = clings;
        boolean any = false;
        for (NavCell cell : palette) {
            any |= cell.marks() != 0;
        }
        marked = any;
    }

    /**
     * Whether any cell is a door or harmful.
     *
     * @return True if one is.
     */
    public boolean marked() {
        return marked;
    }

    /**
     * Pack a place.
     *
     * @param size The largest class that fits.
     * @param floor The floor, 0 to 15.
     * @return The packed place, never 0.
     */
    static byte pack(@NonNull SizeClass size, int floor) {
        return (byte) ((size.ordinal() + 1) << CLASS_SHIFT | floor);
    }

    /**
     * Pack a clinging place: a cell a body only holds onto a climbable face in, its feet at the
     * cell's bottom.
     *
     * @param size The largest class that fits.
     * @return The packed place, never 0.
     */
    static byte packCling(@NonNull SizeClass size) {
        return (byte) (CLING | (size.ordinal() + 1) << CLASS_SHIFT);
    }

    /**
     * The chunk this summarizes.
     *
     * @return The chunk's position.
     */
    public ChunkPos pos() {
        return pos;
    }

    /**
     * When this was built. A newer build of the same chunk has a larger version.
     *
     * @return The version.
     */
    public long version() {
        return version;
    }

    /**
     * A cell.
     *
     * @param x The x coordinate within the chunk.
     * @param y The y coordinate within the chunk.
     * @param z The z coordinate within the chunk.
     * @return What navigation knows of the block there.
     */
    public NavCell cell(int x, int y, int z) {
        return cellAt(Chunk.index(x, y, z));
    }

    /**
     * A cell by its index.
     *
     * @param index The cell's index, as {@link Chunk#index} gives it.
     * @return What navigation knows of the block there.
     */
    private NavCell cellAt(int index) {
        if (smallCells != null) {
            return palette[smallCells[index] & 0xFF];
        }
        return cells == null ? palette[0] : palette[cells[index]];
    }

    /**
     * Whether a cell is a standing place.
     *
     * @param x The x coordinate within the chunk.
     * @param y The y coordinate within the chunk.
     * @param z The z coordinate within the chunk.
     * @return True if some body can stand there.
     */
    public boolean isPlace(int x, int y, int z) {
        if (places == null) {
            return false;
        }
        final int place = places[Chunk.index(x, y, z)];
        return place != 0 && (place & CLING) == 0;
    }

    /**
     * Whether a cell is a clinging place: no floor, but a climbable face to hold, as up a ladder.
     * Its feet are at the cell's bottom.
     *
     * @param x The x coordinate within the chunk.
     * @param y The y coordinate within the chunk.
     * @param z The z coordinate within the chunk.
     * @return True if some climbing body holds on there.
     */
    public boolean isCling(int x, int y, int z) {
        return places != null && (places[Chunk.index(x, y, z)] & CLING) != 0;
    }

    /**
     * The largest class that clings at a clinging place. Every smaller class fits there too.
     *
     * @param x The x coordinate within the chunk.
     * @param y The y coordinate within the chunk.
     * @param z The z coordinate within the chunk.
     * @return The class, or null when it isn't a clinging place.
     */
    public SizeClass clingClearance(int x, int y, int z) {
        if (!isCling(x, y, z)) {
            return null;
        }
        return SizeClass.of(((places[Chunk.index(x, y, z)] & ~CLING & 0xFF) >> CLASS_SHIFT) - 1);
    }

    /**
     * How high a place's floor is.
     *
     * @param x The x coordinate within the chunk.
     * @param y The y coordinate within the chunk.
     * @param z The z coordinate within the chunk.
     * @return The floor above the cell's bottom, in grid steps, or -1 when it isn't a place.
     */
    public int floor(int x, int y, int z) {
        if (!isPlace(x, y, z)) {
            return -1;
        }
        return places[Chunk.index(x, y, z)] & FLOOR_MASK;
    }

    /**
     * The largest class that stands at a place. Every smaller class fits there too.
     *
     * @param x The x coordinate within the chunk.
     * @param y The y coordinate within the chunk.
     * @param z The z coordinate within the chunk.
     * @return The class, or null when it isn't a place.
     */
    public SizeClass clearance(int x, int y, int z) {
        if (!isPlace(x, y, z)) {
            return null;
        }
        return SizeClass.of(((places[Chunk.index(x, y, z)] & 0xFF) >> CLASS_SHIFT) - 1);
    }

    /**
     * Pack a cell's air.
     *
     * @param clearance The largest class that fits there.
     * @param level Its leaf's level: 0, 1 or 2, for sides of 1, 2 or 4 blocks.
     * @return The packed air.
     */
    static byte packAir(@NonNull SizeClass clearance, int level) {
        return packLeaf(clearance, level, false);
    }

    /**
     * Pack a cell's leaf.
     *
     * @param clearance The largest class that fits there.
     * @param level Its leaf's level: 0, 1 or 2, for sides of 1, 2 or 4 blocks.
     * @param water Whether the leaf is water, not air.
     * @return The packed leaf.
     */
    static byte packLeaf(@NonNull SizeClass clearance, int level, boolean water) {
        return (byte) ((water ? WATER : 0) | level << LEVEL_SHIFT | clearance.ordinal() + 1);
    }

    /**
     * Whether a cell's leaf is water, not air.
     *
     * @param x The x coordinate within the chunk.
     * @param y The y coordinate within the chunk.
     * @param z The z coordinate within the chunk.
     * @return True if it is water; false for air or no leaf.
     */
    public boolean isWater(int x, int y, int z) {
        return (airAt(Chunk.index(x, y, z)) & WATER) != 0;
    }

    /**
     * A cell's packed air.
     *
     * @param index The cell's index.
     * @return The packed air, 0 for none.
     */
    private int airAt(int index) {
        return (air == null ? airAll : air[index]) & 0xFF;
    }

    /**
     * Whether a cell is the lowest corner of its leaf.
     *
     * @param index The cell's index.
     * @param packed Its packed air.
     * @return True if it is.
     */
    private static boolean isCorner(int index, int packed) {
        final int mask = (1 << ((packed & ~WATER) >> LEVEL_SHIFT)) - 1;
        return (ChunkGroups.indexX(index) & mask) == 0
                && (ChunkGroups.indexY(index) & mask) == 0
                && (ChunkGroups.indexZ(index) & mask) == 0;
    }

    /**
     * The largest class that fits in a cell's leaf, of air or water.
     *
     * @param x The x coordinate within the chunk.
     * @param y The y coordinate within the chunk.
     * @param z The z coordinate within the chunk.
     * @return The class, or null if the cell is in no leaf.
     */
    public SizeClass airClearance(int x, int y, int z) {
        final int packed = airAt(Chunk.index(x, y, z));
        return packed == 0 ? null : SizeClass.of((packed & AIR_CLASS_MASK) - 1);
    }

    /**
     * The side of the leaf a cell is in, of air or water.
     *
     * @param x The x coordinate within the chunk.
     * @param y The y coordinate within the chunk.
     * @param z The z coordinate within the chunk.
     * @return The side in blocks, 1, 2 or 4, or 0 if the cell is in no leaf.
     */
    public int airSide(int x, int y, int z) {
        final int packed = airAt(Chunk.index(x, y, z));
        return packed == 0 ? 0 : 1 << ((packed & ~WATER) >> LEVEL_SHIFT);
    }

    /**
     * How many leaves the chunk has, of air and water.
     *
     * @return The count.
     */
    public int airCount() {
        return airCount;
    }

    /**
     * How many standing places the chunk has.
     *
     * @return The count.
     */
    public int placeCount() {
        return placeCount;
    }

    /**
     * How many clinging places the chunk has.
     *
     * @return The count.
     */
    public int clingCount() {
        return clingCount;
    }

    /**
     * Whether this holds the same cells and places as another summary, whatever their versions.
     *
     * @param other The other summary.
     * @return True if a search couldn't tell them apart.
     */
    public boolean sameAs(@NonNull NavChunk other) {
        if (!pos.equals(other.pos)) {
            return false;
        }
        if (!Arrays.equals(places, other.places)) {
            return false;
        }
        for (int i = 0; i < World.CHUNK_VOLUME; ++i) {
            if (airAt(i) != other.airAt(i)) {
                return false;
            }
        }
        for (int i = 0; i < World.CHUNK_VOLUME; ++i) {
            if (!cellAt(i).equals(other.cellAt(i))) {
                return false;
            }
        }
        return true;
    }

    @Override
    public String toString() {
        return "NavChunk"
                + pos
                + " v"
                + version
                + ", "
                + placeCount
                + " places, "
                + clingCount
                + " clinging, "
                + airCount
                + " air";
    }

    /**
     * Roughly how much memory the summary takes, for measuring: its arrays and headers, not the
     * cells in its palette, which are shared.
     *
     * @return The estimate, in bytes.
     */
    public long bytes() {
        long bytes = MemoryEstimate.OBJECT + MemoryEstimate.array(palette.length, Long.BYTES);
        if (smallCells != null) {
            bytes += MemoryEstimate.array(smallCells.length, Byte.BYTES);
        }
        if (cells != null) {
            bytes += MemoryEstimate.array(cells.length, Short.BYTES);
        }
        if (places != null) {
            bytes += MemoryEstimate.array(places.length, Byte.BYTES);
        }
        if (air != null) {
            bytes += MemoryEstimate.array(air.length, Byte.BYTES);
        }
        return bytes;
    }
}
