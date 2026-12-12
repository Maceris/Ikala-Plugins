package com.ikalagaming.converter.modelgraph.grid;

import lombok.Getter;
import lombok.NonNull;

import java.util.Arrays;

/**
 * A dense grid of voxels over a box: a short per voxel, holding a slot number, 0 for empty. Voxels
 * are a step on a side, or a half or quarter step for finer parts ({@link Grid#voxelSize(int)}).
 * Grids are changed only while they are built; once a part holds one, it is treated as fixed.
 */
public final class VoxelGrid implements Primitive {
    /** The start of a problem about a grid's box; the box's corners follow it. */
    public static final String VOXELS_FROM = "voxels from ";

    /**
     * The box the grid covers, in units. -- GETTER -- The box covered.
     *
     * @return The box.
     */
    @Getter private final Box box;

    /**
     * Voxels per step: 1, 2 or 4. -- GETTER -- Voxels per step.
     *
     * @return The resolution.
     */
    @Getter private final int resolution;

    /** A voxel's edge in units. */
    private final int size;

    /** Voxels along x. */
    private final int countX;

    /** Voxels along y. */
    private final int countY;

    /** Voxels along z. */
    private final int countZ;

    /** The slot of each voxel, x fastest, then z, then y. */
    private final short[] voxels;

    /**
     * Make an empty grid.
     *
     * @param box The box it covers, in units, on the voxel grid of its resolution.
     * @param resolution Voxels per step: 1, 2 or 4.
     * @throws GridException If the resolution isn't 1, 2 or 4, or the box isn't on its grid.
     */
    public VoxelGrid(@NonNull Box box, int resolution) {
        this.box = box;
        this.resolution = resolution;
        size = Grid.voxelSize(resolution);
        for (int axis = 0; axis < 3; ++axis) {
            if (Math.floorMod(box.from().get(axis), size) != 0
                    || Math.floorMod(box.to().get(axis), size) != 0) {
                throw new GridException(
                        VOXELS_FROM
                                + Grid.format(box.from())
                                + " to "
                                + Grid.format(box.to())
                                + " are not on the grid of resolution "
                                + resolution);
            }
        }
        countX = box.size(0) / size;
        countY = box.size(1) / size;
        countZ = box.size(2) / size;
        voxels = new short[Math.multiplyExact(Math.multiplyExact(countX, countY), countZ)];
    }

    /**
     * How many voxels the grid has along an axis.
     *
     * @param axis 0 for x, 1 for y, 2 for z.
     * @return The count.
     */
    public int count(int axis) {
        return switch (axis) {
            case 0 -> countX;
            case 1 -> countY;
            case 2 -> countZ;
            default -> throw new IllegalArgumentException("No axis " + axis);
        };
    }

    /**
     * Where a voxel is kept.
     *
     * @param x Voxel column along x.
     * @param y Voxel row along y.
     * @param z Voxel column along z.
     * @return The index into {@link #voxels}.
     */
    private int index(int x, int y, int z) {
        if (x < 0 || y < 0 || z < 0 || x >= countX || y >= countY || z >= countZ) {
            throw new IndexOutOfBoundsException(
                    "Voxel " + x + ", " + y + ", " + z + " is outside the grid");
        }
        return (y * countZ + z) * countX + x;
    }

    /**
     * A voxel's slot.
     *
     * @param x Voxel column along x.
     * @param y Voxel row along y.
     * @param z Voxel column along z.
     * @return The slot number, 0 for empty.
     */
    public int get(int x, int y, int z) {
        return voxels[index(x, y, z)];
    }

    /**
     * Set a voxel's slot.
     *
     * @param x Voxel column along x.
     * @param y Voxel row along y.
     * @param z Voxel column along z.
     * @param slot The slot number, 0 for empty.
     */
    public void set(int x, int y, int z, int slot) {
        voxels[index(x, y, z)] = checkSlot(slot);
    }

    /**
     * Check a slot number fits.
     *
     * @param slot The slot number.
     * @return It, as a short.
     */
    private static short checkSlot(int slot) {
        if (slot < 0 || slot > Short.MAX_VALUE) {
            throw new IllegalArgumentException("Slot " + slot + " doesn't fit in a voxel");
        }
        return (short) slot;
    }

    /**
     * Fill the voxels inside a box.
     *
     * @param filled The box, in units, on this grid's voxels and inside its box.
     * @param slot The slot number, 0 to empty them.
     * @throws GridException If the box is off this grid's voxels or outside it.
     */
    public void fill(@NonNull Box filled, int slot) {
        final short value = checkSlot(slot);
        if (!box.bounds().contains(filled.bounds())) {
            throw new GridException(
                    VOXELS_FROM
                            + Grid.format(filled.from())
                            + " to "
                            + Grid.format(filled.to())
                            + " are outside the grid's box");
        }
        final int[] low = new int[3];
        final int[] high = new int[3];
        for (int axis = 0; axis < 3; ++axis) {
            final int from = filled.from().get(axis) - box.from().get(axis);
            final int to = filled.to().get(axis) - box.from().get(axis);
            if (from % size != 0 || to % size != 0) {
                throw new GridException(
                        VOXELS_FROM
                                + Grid.format(filled.from())
                                + " to "
                                + Grid.format(filled.to())
                                + " are not on the grid of resolution "
                                + resolution);
            }
            low[axis] = from / size;
            high[axis] = to / size;
        }
        for (int y = low[1]; y < high[1]; ++y) {
            for (int z = low[2]; z < high[2]; ++z) {
                final int row = index(low[0], y, z);
                Arrays.fill(voxels, row, row + high[0] - low[0], value);
            }
        }
    }

    /**
     * The slot of the voxel holding a point, 0 outside the grid.
     *
     * @param doubled The point, in half units.
     * @return The slot number, 0 for empty or outside.
     */
    public int sample(@NonNull Vec doubled) {
        final Vec local = doubled.minus(box.from().times(2));
        final int doubledSize = size * 2;
        final int x = Math.floorDiv(local.x(), doubledSize);
        final int y = Math.floorDiv(local.y(), doubledSize);
        final int z = Math.floorDiv(local.z(), doubledSize);
        if (x < 0 || y < 0 || z < 0 || x >= countX || y >= countY || z >= countZ) {
            return 0;
        }
        return voxels[index(x, y, z)];
    }

    /**
     * The middle of a voxel, in half units.
     *
     * @param x Voxel column along x.
     * @param y Voxel row along y.
     * @param z Voxel column along z.
     * @return The point.
     */
    public Vec middle(int x, int y, int z) {
        return box.from()
                .plus(new Vec(x, y, z).times(size))
                .times(2)
                .plus(new Vec(size, size, size));
    }

    /**
     * How many voxels are filled.
     *
     * @return The count of voxels with a slot.
     */
    public int filledCount() {
        int filled = 0;
        for (short voxel : voxels) {
            if (voxel != 0) {
                ++filled;
            }
        }
        return filled;
    }

    @Override
    public Bounds bounds() {
        return box.bounds();
    }

    @Override
    public VoxelGrid transformed(@NonNull Transform transform) {
        final VoxelGrid placed = new VoxelGrid(box.transformed(transform), resolution);
        final Vec placedLow = placed.box.from().times(2);
        for (int y = 0; y < countY; ++y) {
            for (int z = 0; z < countZ; ++z) {
                for (int x = 0; x < countX; ++x) {
                    final short slot = voxels[index(x, y, z)];
                    if (slot == 0) {
                        continue;
                    }
                    // The voxel's middle, in half units so it stays whole at any resolution
                    final Vec middle =
                            box.from()
                                    .plus(new Vec(x, y, z).times(size))
                                    .times(2)
                                    .plus(new Vec(size, size, size));
                    final Vec moved = transform.doubledPoint(middle).minus(placedLow);
                    final int doubledSize = size * 2;
                    placed.voxels[
                                    placed.index(
                                            moved.x() / doubledSize,
                                            moved.y() / doubledSize,
                                            moved.z() / doubledSize)] =
                            slot;
                }
            }
        }
        return placed;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof VoxelGrid grid
                && grid.box.equals(box)
                && grid.resolution == resolution
                && Arrays.equals(grid.voxels, voxels);
    }

    @Override
    public int hashCode() {
        return (box.hashCode() * 31 + resolution) * 31 + Arrays.hashCode(voxels);
    }

    @Override
    public String toString() {
        return "VoxelGrid["
                + Grid.format(box.from())
                + " to "
                + Grid.format(box.to())
                + ", resolution "
                + resolution
                + ", "
                + filledCount()
                + " filled]";
    }
}
