package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.Medium;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.SizeClass;
import com.ikalagaming.factory.world.World;

import lombok.NonNull;

import java.util.OptionalLong;
import java.util.function.Function;

/**
 * Nav chunks seen as one world, in block coordinates. Cells in chunks without a nav chunk are solid
 * and have no places, so searches stay inside the area navigation covers. Heights are in 1/16 m
 * grid steps from y = 0. Not thread safe: each search makes its own.
 */
public final class NavView {

    /** Air leaves, where fliers are. */
    public static final int AIR_LEAVES = 1;

    /** Water leaves, where swimmers are. */
    public static final int WATER_LEAVES = 2;

    /** No place: what {@link #feet} gives for a cell that isn't one. */
    public static final int NO_PLACE = Integer.MIN_VALUE;

    /** A place's mark: the body is in a door or gate, open or closed. */
    public static final int MARK_DOOR = 1;

    /** A place's mark: the body is in or on a harmful block. */
    public static final int MARK_HARMFUL = 2;

    /** A place's mark: the door the body is in is closed now. */
    public static final int MARK_CLOSED = 4;

    /**
     * The marks that make a place a different kind for grouping: places of different kinds are
     * never in one group, since some profiles can't go between them. Whether a door is open isn't
     * one, so opening a door doesn't change the groups.
     */
    public static final int KIND = MARK_DOOR | MARK_HARMFUL;

    /** Packs a coordinate into 21 bits. */
    private static final int BITS = 21;

    /** The 21 low bits. */
    private static final long MASK = (1L << BITS) - 1;

    /** Finds a chunk's summary, or gives null. */
    private final Function<ChunkPos, NavChunk> chunks;

    /** The chunk last looked up, to skip the map for neighbors. */
    private NavChunk last;

    /** Where {@link #last} is, in chunks. */
    private int lastX;

    /** Where {@link #last} is, in chunks. */
    private int lastY;

    /** Where {@link #last} is, in chunks. */
    private int lastZ;

    /** Whether {@link #last} was looked up at all, since it may be null. */
    private boolean looked;

    /**
     * A view.
     *
     * @param chunks Finds a chunk's summary, or gives null when it has none.
     */
    public NavView(@NonNull Function<ChunkPos, NavChunk> chunks) {
        this.chunks = chunks;
    }

    /**
     * Pack a cell's coordinates into one number, each within about a million blocks of 0.
     *
     * @param x The cell's x.
     * @param y The cell's y.
     * @param z The cell's z.
     * @return The packed cell.
     */
    public static long pack(int x, int y, int z) {
        return (x & MASK) | (y & MASK) << BITS | (z & MASK) << (2 * BITS);
    }

    /**
     * A packed cell's x.
     *
     * @param packed The packed cell.
     * @return Its x.
     */
    public static int unpackX(long packed) {
        return (int) (packed << (64 - BITS) >> (64 - BITS));
    }

    /**
     * A packed cell's y.
     *
     * @param packed The packed cell.
     * @return Its y.
     */
    public static int unpackY(long packed) {
        return (int) (packed << (64 - 2 * BITS) >> (64 - BITS));
    }

    /**
     * A packed cell's z.
     *
     * @param packed The packed cell.
     * @return Its z.
     */
    public static int unpackZ(long packed) {
        return (int) (packed << (64 - 3 * BITS) >> (64 - BITS));
    }

    /**
     * The summary of the chunk a cell is in.
     *
     * @param x The cell's x.
     * @param y The cell's y.
     * @param z The cell's z.
     * @return The summary, or null if there is none.
     */
    private NavChunk chunkAt(int x, int y, int z) {
        final int cx = x >> World.CHUNK_SHIFT;
        final int cy = y >> World.CHUNK_SHIFT;
        final int cz = z >> World.CHUNK_SHIFT;
        if (!looked || cx != lastX || cy != lastY || cz != lastZ) {
            last = chunks.apply(new ChunkPos(cx, cy, cz));
            lastX = cx;
            lastY = cy;
            lastZ = cz;
            looked = true;
        }
        return last;
    }

    /**
     * What navigation knows of a cell.
     *
     * @param x The cell's x.
     * @param y The cell's y.
     * @param z The cell's z.
     * @return The cell, or {@link NavCell#FULL} outside the covered area.
     */
    public NavCell cell(int x, int y, int z) {
        final NavChunk chunk = chunkAt(x, y, z);
        if (chunk == null) {
            return NavCell.FULL;
        }
        final int mask = World.CHUNK_SIZE - 1;
        return chunk.cell(x & mask, y & mask, z & mask);
    }

    /**
     * Where a body's feet are at a place.
     *
     * @param x The cell's x.
     * @param y The cell's y.
     * @param z The cell's z.
     * @return The feet's height in grid steps, or {@link #NO_PLACE} if the cell isn't a place.
     */
    public int feet(int x, int y, int z) {
        final NavChunk chunk = chunkAt(x, y, z);
        if (chunk == null) {
            return NO_PLACE;
        }
        final int mask = World.CHUNK_SIZE - 1;
        final int floor = chunk.floor(x & mask, y & mask, z & mask);
        return floor < 0 ? NO_PLACE : y * BlockShape.CELL + floor;
    }

    /**
     * Whether a body of a class stands at a place.
     *
     * @param size The class.
     * @param x The cell's x.
     * @param y The cell's y.
     * @param z The cell's z.
     * @return True if the cell is a place where the class fits.
     */
    public boolean fits(@NonNull SizeClass size, int x, int y, int z) {
        final NavChunk chunk = chunkAt(x, y, z);
        if (chunk == null) {
            return false;
        }
        final int mask = World.CHUNK_SIZE - 1;
        final SizeClass clearance = chunk.clearance(x & mask, y & mask, z & mask);
        return clearance != null && clearance.ordinal() >= size.ordinal();
    }

    /**
     * Whether a body of a class clings at a clinging place: no floor, a climbable face to hold.
     *
     * @param size The class.
     * @param x The cell's x.
     * @param y The cell's y.
     * @param z The cell's z.
     * @return True if the cell is a clinging place where the class fits.
     */
    public boolean clings(@NonNull SizeClass size, int x, int y, int z) {
        final NavChunk chunk = chunkAt(x, y, z);
        if (chunk == null) {
            return false;
        }
        final int mask = World.CHUNK_SIZE - 1;
        final SizeClass clearance = chunk.clingClearance(x & mask, y & mask, z & mask);
        return clearance != null && clearance.ordinal() >= size.ordinal();
    }

    /**
     * Whether a body of a class is held up at a place, standing or, for a climber, clinging.
     *
     * @param size The class.
     * @param climbs Whether the body climbs, so clinging places count.
     * @param x The cell's x.
     * @param y The cell's y.
     * @param z The cell's z.
     * @return True if it is.
     */
    public boolean holds(@NonNull SizeClass size, boolean climbs, int x, int y, int z) {
        return fits(size, x, y, z) || climbs && clings(size, x, y, z);
    }

    /**
     * Whether a cell is a place for a class: a standing place, a clinging place for a climber, or
     * the lowest corner of an air leaf for a flier or a water leaf for a swimmer.
     *
     * @param size The class.
     * @param climbs Whether clinging places count.
     * @param leaves Which leaves count: {@link #AIR_LEAVES} and {@link #WATER_LEAVES} bits.
     * @param x The cell's x.
     * @param y The cell's y.
     * @param z The cell's z.
     * @return True if it is.
     */
    public boolean holds(@NonNull SizeClass size, boolean climbs, int leaves, int x, int y, int z) {
        return holds(size, climbs, x, y, z) || leaves != 0 && corner(size, leaves, x, y, z);
    }

    /**
     * Which leaves a profile moves in: air if it flies, water if it swims.
     *
     * @param profile The profile.
     * @return {@link #AIR_LEAVES} and {@link #WATER_LEAVES} bits.
     */
    public static int leaves(@NonNull MovementProfile profile) {
        return (profile.flies() ? AIR_LEAVES : 0) | (profile.swims() ? WATER_LEAVES : 0);
    }

    /**
     * Whether a cell is the lowest corner of a leaf of some kinds a class fits in.
     *
     * @param size The class.
     * @param leaves Which leaves count.
     * @param x The cell's x.
     * @param y The cell's y.
     * @param z The cell's z.
     * @return True if it is.
     */
    public boolean corner(@NonNull SizeClass size, int leaves, int x, int y, int z) {
        final int side = leafSide(size, leaves, x, y, z);
        final int mask = side - 1;
        return side != 0 && (x & mask) == 0 && (y & mask) == 0 && (z & mask) == 0;
    }

    /**
     * The side of the leaf a cell is in, if it is of some kinds and a class fits in it.
     *
     * @param size The class.
     * @param leaves Which leaves count: {@link #AIR_LEAVES} and {@link #WATER_LEAVES} bits.
     * @param x The cell's x.
     * @param y The cell's y.
     * @param z The cell's z.
     * @return The side in blocks, 1, 2 or 4, or 0 if the cell is in no such leaf.
     */
    public int leafSide(@NonNull SizeClass size, int leaves, int x, int y, int z) {
        final NavChunk chunk = chunkAt(x, y, z);
        if (chunk == null) {
            return 0;
        }
        final int mask = World.CHUNK_SIZE - 1;
        final SizeClass clearance = chunk.airClearance(x & mask, y & mask, z & mask);
        if (clearance == null || clearance.ordinal() < size.ordinal()) {
            return 0;
        }
        final int kind = chunk.isWater(x & mask, y & mask, z & mask) ? WATER_LEAVES : AIR_LEAVES;
        return (leaves & kind) == 0 ? 0 : chunk.airSide(x & mask, y & mask, z & mask);
    }

    /**
     * The leaf of some kinds a cell is in, if a class fits in it.
     *
     * @param size The class.
     * @param leaves Which leaves count.
     * @param x The cell's x.
     * @param y The cell's y.
     * @param z The cell's z.
     * @return The packed lowest corner of the leaf, or -1 if the cell is in no such leaf.
     */
    public long leaf(@NonNull SizeClass size, int leaves, int x, int y, int z) {
        final int side = leafSide(size, leaves, x, y, z);
        if (side == 0) {
            return -1;
        }
        final int mask = ~(side - 1);
        return pack(x & mask, y & mask, z & mask);
    }

    /**
     * Whether a cell is in a water leaf, not an air one.
     *
     * @param x The cell's x.
     * @param y The cell's y.
     * @param z The cell's z.
     * @return True if it is.
     */
    public boolean isWater(int x, int y, int z) {
        final NavChunk chunk = chunkAt(x, y, z);
        final int mask = World.CHUNK_SIZE - 1;
        return chunk != null && chunk.isWater(x & mask, y & mask, z & mask);
    }

    /**
     * Whether a body of a class standing with its feet at a height is under water to two thirds of
     * its height, where movement swims or sinks rather than walks: it can't jump there.
     *
     * @param size The class.
     * @param x The cell's x.
     * @param feet The feet's height, in grid steps.
     * @param z The cell's z.
     * @return True if it is.
     */
    public boolean under(@NonNull SizeClass size, int x, int feet, int z) {
        final int chest = Math.floorDiv(feet + size.height() * 2 / 3, BlockShape.CELL);
        return cell(x, chest, z).medium() == Medium.FLUID;
    }

    /**
     * Whether a cell's open part is a fluid.
     *
     * @param x The cell's x.
     * @param y The cell's y.
     * @param z The cell's z.
     * @return True if it is.
     */
    public boolean fluid(int x, int y, int z) {
        return cell(x, y, z).medium() == Medium.FLUID;
    }

    /**
     * Whether a cell is the lowest corner of an air leaf a class fits in: a place for fliers.
     *
     * @param size The class.
     * @param x The cell's x.
     * @param y The cell's y.
     * @param z The cell's z.
     * @return True if it is.
     */
    public boolean flies(@NonNull SizeClass size, int x, int y, int z) {
        return corner(size, AIR_LEAVES, x, y, z);
    }

    /**
     * The side of the air leaf a cell is in, if a class fits in it.
     *
     * @param size The class.
     * @param x The cell's x.
     * @param y The cell's y.
     * @param z The cell's z.
     * @return The side in blocks, 1, 2 or 4, or 0 if the cell isn't open air the class fits in.
     */
    public int airSide(@NonNull SizeClass size, int x, int y, int z) {
        return leafSide(size, AIR_LEAVES, x, y, z);
    }

    /**
     * The air leaf a cell is in, if a class fits in it.
     *
     * @param size The class.
     * @param x The cell's x.
     * @param y The cell's y.
     * @param z The cell's z.
     * @return The packed lowest corner of the leaf, or -1 if the cell isn't open air the class fits
     *     in.
     */
    public long airLeaf(@NonNull SizeClass size, int x, int y, int z) {
        return leaf(size, AIR_LEAVES, x, y, z);
    }

    /**
     * Where a body's feet are at a standing, clinging or leaf place: a clinging place's or a leaf's
     * at its bottom.
     *
     * @param x The cell's x.
     * @param y The cell's y.
     * @param z The cell's z.
     * @return The feet's height in grid steps, or {@link #NO_PLACE} if the cell is none of them.
     */
    public int heldFeet(int x, int y, int z) {
        final int feet = feet(x, y, z);
        if (feet != NO_PLACE) {
            return feet;
        }
        final NavChunk chunk = chunkAt(x, y, z);
        final int mask = World.CHUNK_SIZE - 1;
        return chunk != null
                        && (chunk.isCling(x & mask, y & mask, z & mask)
                                || chunk.airClearance(x & mask, y & mask, z & mask) != null)
                ? y * BlockShape.CELL
                : NO_PLACE;
    }

    /**
     * What a body of a class at a place is in, on or touching that navigation cares about: a door,
     * a harmful block, a closed door. Every cell its box overlaps counts, and for harm the cell its
     * feet rest on too, whether or not the box touches the blocks in them.
     *
     * @param size The class.
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @return {@link #MARK_DOOR}, {@link #MARK_HARMFUL} and {@link #MARK_CLOSED} bits; 0 if the
     *     cell isn't a place.
     */
    public int marks(@NonNull SizeClass size, int x, int y, int z) {
        final int feet = heldFeet(x, y, z);
        if (feet == NO_PLACE) {
            return 0;
        }
        final int minX = x * BlockShape.CELL + size.low();
        final int maxX = x * BlockShape.CELL + size.high();
        final int minZ = z * BlockShape.CELL + size.low();
        final int maxZ = z * BlockShape.CELL + size.high();
        final int lowX = Math.floorDiv(minX, BlockShape.CELL);
        final int highX = Math.floorDiv(maxX - 1, BlockShape.CELL);
        final int lowZ = Math.floorDiv(minZ, BlockShape.CELL);
        final int highZ = Math.floorDiv(maxZ - 1, BlockShape.CELL);
        final int floorY = Math.floorDiv(feet - 1, BlockShape.CELL);
        final int highY = Math.floorDiv(feet + size.height() - 1, BlockShape.CELL);
        if (!anyMarked(lowX, floorY, lowZ, highX, highY, highZ)) {
            return 0;
        }
        int marks = 0;
        for (int cy = floorY; cy <= highY; ++cy) {
            final boolean body = cy * BlockShape.CELL + BlockShape.CELL > feet;
            for (int cz = lowZ; cz <= highZ; ++cz) {
                for (int cx = lowX; cx <= highX; ++cx) {
                    final NavCell cell = cell(cx, cy, cz);
                    if (cell.harmful()) {
                        marks |= MARK_HARMFUL;
                    }
                    if (body && cell.door()) {
                        marks |= cell.closedDoor() ? MARK_DOOR | MARK_CLOSED : MARK_DOOR;
                    }
                }
            }
        }
        return marks;
    }

    /**
     * The closed door a body of a class at a place would be in: the lowest, nearest the place's
     * cell, of the closed doors' cells its box overlaps.
     *
     * @param size The class.
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @return The door's cell, packed, or empty if the body would be in no closed door.
     */
    public OptionalLong closedDoor(@NonNull SizeClass size, int x, int y, int z) {
        if ((marks(size, x, y, z) & MARK_CLOSED) == 0) {
            return OptionalLong.empty();
        }
        final int feet = heldFeet(x, y, z);
        final int lowX = Math.floorDiv(x * BlockShape.CELL + size.low(), BlockShape.CELL);
        final int highX = Math.floorDiv(x * BlockShape.CELL + size.high() - 1, BlockShape.CELL);
        final int lowZ = Math.floorDiv(z * BlockShape.CELL + size.low(), BlockShape.CELL);
        final int highZ = Math.floorDiv(z * BlockShape.CELL + size.high() - 1, BlockShape.CELL);
        final int lowY = Math.floorDiv(feet, BlockShape.CELL);
        final int highY = Math.floorDiv(feet + size.height() - 1, BlockShape.CELL);
        long best = 0;
        int bestScore = Integer.MAX_VALUE;
        for (int cy = lowY; cy <= highY; ++cy) {
            for (int cz = lowZ; cz <= highZ; ++cz) {
                for (int cx = lowX; cx <= highX; ++cx) {
                    if (!cell(cx, cy, cz).closedDoor()) {
                        continue;
                    }
                    final int score = (cy - lowY) * 1000 + Math.abs(cx - x) + Math.abs(cz - z);
                    if (score < bestScore) {
                        bestScore = score;
                        best = pack(cx, cy, cz);
                    }
                }
            }
        }
        return bestScore == Integer.MAX_VALUE ? OptionalLong.empty() : OptionalLong.of(best);
    }

    /**
     * Whether any chunk a box of cells reaches into has a door or harmful block.
     *
     * @param lowX The lowest x.
     * @param lowY The lowest y.
     * @param lowZ The lowest z.
     * @param highX The highest x.
     * @param highY The highest y.
     * @param highZ The highest z.
     * @return True if one might.
     */
    private boolean anyMarked(int lowX, int lowY, int lowZ, int highX, int highY, int highZ) {
        for (int cy = lowY >> World.CHUNK_SHIFT; cy <= highY >> World.CHUNK_SHIFT; ++cy) {
            for (int cz = lowZ >> World.CHUNK_SHIFT; cz <= highZ >> World.CHUNK_SHIFT; ++cz) {
                for (int cx = lowX >> World.CHUNK_SHIFT; cx <= highX >> World.CHUNK_SHIFT; ++cx) {
                    final NavChunk chunk =
                            chunkAt(
                                    cx << World.CHUNK_SHIFT,
                                    cy << World.CHUNK_SHIFT,
                                    cz << World.CHUNK_SHIFT);
                    if (chunk != null && chunk.marked()) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Whether a class's box, standing in a column, touches nothing between two heights.
     *
     * @param size The class, for the box's footprint.
     * @param x The column's x.
     * @param z The column's z.
     * @param low The bottom of the span, in grid steps.
     * @param high The top of the span, in grid steps.
     * @return True if no block's boxes overlap the span.
     */
    public boolean clear(@NonNull SizeClass size, int x, int z, int low, int high) {
        final int minX = x * BlockShape.CELL + size.low();
        final int maxX = x * BlockShape.CELL + size.high();
        final int minZ = z * BlockShape.CELL + size.low();
        final int maxZ = z * BlockShape.CELL + size.high();
        for (int cy = Math.floorDiv(low, BlockShape.CELL);
                cy <= Math.floorDiv(high - 1, BlockShape.CELL);
                ++cy) {
            for (int cz = Math.floorDiv(minZ, BlockShape.CELL);
                    cz <= Math.floorDiv(maxZ - 1, BlockShape.CELL);
                    ++cz) {
                for (int cx = Math.floorDiv(minX, BlockShape.CELL);
                        cx <= Math.floorDiv(maxX - 1, BlockShape.CELL);
                        ++cx) {
                    final NavCell cell = cell(cx, cy, cz);
                    if (cell.kind() == BlockShape.Kind.FULL) {
                        return false;
                    }
                    if (cell.kind() == BlockShape.Kind.SHAPED
                            && NavBuilder.overlaps(
                                    cell.shape(),
                                    cx * BlockShape.CELL,
                                    cy * BlockShape.CELL,
                                    cz * BlockShape.CELL,
                                    minX,
                                    low,
                                    minZ,
                                    maxX,
                                    high,
                                    maxZ)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /**
     * The place a body stands or clings at, from where its feet are: the place in the cell its feet
     * are in, or the one below when its feet are on that cell's top, or failing those a neighbor's,
     * for a body hanging over an edge. Only a climber holds on at a clinging place, but a body on a
     * ladder is only ever a climber.
     *
     * @param size The body's class.
     * @param x The feet's x, in {@link Fixed} units.
     * @param y The feet's y, in units.
     * @param z The feet's z, in units.
     * @return The packed place, or empty if none is near.
     */
    public OptionalLong placeAt(@NonNull SizeClass size, long x, long y, long z) {
        return placeAt(size, 0, x, y, z);
    }

    /**
     * The place a body is at: for a flier or swimmer, the leaf its feet are in, if they are in one;
     * else as {@link #placeAt(SizeClass, long, long, long)} finds it. A swimmer floating at the top
     * of the water has its feet just over the leaves, so the leaf under them counts too.
     *
     * @param size The body's class.
     * @param leaves Which leaves count: {@link #AIR_LEAVES} and {@link #WATER_LEAVES} bits.
     * @param x The feet's x, in {@link Fixed} units.
     * @param y The feet's y, in units.
     * @param z The feet's z, in units.
     * @return The packed place, or empty if there is none.
     */
    public OptionalLong placeAt(@NonNull SizeClass size, int leaves, long x, long y, long z) {
        if (leaves != 0) {
            // In the air or water, the place beside that a walker would be at may be out of its way
            final int cx = (int) Math.floorDiv(x, Fixed.ONE);
            final int cy = (int) Math.floorDiv(y, Fixed.ONE);
            final int cz = (int) Math.floorDiv(z, Fixed.ONE);
            final long leaf = leaf(size, leaves, cx, cy, cz);
            if (leaf >= 0) {
                return OptionalLong.of(leaf);
            }
            if ((leaves & WATER_LEAVES) != 0 && fluid(cx, cy, cz) && !fits(size, cx, cy, cz)) {
                final long below = leaf(size, WATER_LEAVES, cx, cy - 1, cz);
                if (below >= 0) {
                    return OptionalLong.of(below);
                }
            }
        }
        return heldAt(size, x, y, z);
    }

    /**
     * The standing or clinging place a body is at.
     *
     * @param size The body's class.
     * @param x The feet's x, in {@link Fixed} units.
     * @param y The feet's y, in units.
     * @param z The feet's z, in units.
     * @return The packed place, or empty if there is none.
     */
    private OptionalLong heldAt(SizeClass size, long x, long y, long z) {
        final int cellX = (int) Math.floorDiv(x, Fixed.ONE);
        final int cellZ = (int) Math.floorDiv(z, Fixed.ONE);
        final int grid = (int) Math.floorDiv(y * BlockShape.CELL, Fixed.ONE);
        final int cellY = Math.floorDiv(grid, BlockShape.CELL);
        long best = -1;
        int bestScore = Integer.MAX_VALUE;
        for (int dz = -1; dz <= 1; ++dz) {
            for (int dx = -1; dx <= 1; ++dx) {
                for (int dy = -1; dy <= 1; ++dy) {
                    final int px = cellX + dx;
                    final int py = cellY + dy;
                    final int pz = cellZ + dz;
                    if (!holds(size, true, px, py, pz)) {
                        continue;
                    }
                    final int off = Math.abs(heldFeet(px, py, pz) - grid);
                    if (off > BlockShape.CELL / 2) {
                        continue;
                    }
                    // Nearest column first, then nearest height
                    final int score = (Math.abs(dx) + Math.abs(dz)) * BlockShape.CELL * 4 + off;
                    if (score < bestScore) {
                        bestScore = score;
                        best = pack(px, py, pz);
                    }
                }
            }
        }
        return best < 0 ? OptionalLong.empty() : OptionalLong.of(best);
    }
}
