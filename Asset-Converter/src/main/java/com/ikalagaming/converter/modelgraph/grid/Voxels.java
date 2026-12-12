package com.ikalagaming.converter.modelgraph.grid;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Voxel operations: turning boxes and voxel grids into voxels on one grid, and combining two grids
 * by union, subtraction or intersection. Planes have no inside, so they can't be voxels.
 */
public final class Voxels {
    /** How two voxel grids combine. */
    public enum Operation {
        /** Voxels in either; where both are filled, the second's slot. */
        UNION,
        /** The first's voxels that aren't in the second. */
        SUBTRACT,
        /** The first's voxels that are also in the second. */
        INTERSECT;

        /**
         * An operation from its recipe name.
         *
         * @param name {@code union}, {@code subtract} or {@code intersect}.
         * @return The operation.
         * @throws GridException If it is none of them.
         */
        public static Operation of(@NonNull String name) {
            for (Operation operation : values()) {
                if (operation.name().toLowerCase(Locale.ROOT).equals(name.strip())) {
                    return operation;
                }
            }
            throw new GridException(
                    "a voxel operation is union, subtract or intersect, not " + name);
        }
    }

    /** Which pieces of a grid to keep, pieces being voxels joined by their faces. */
    public enum Keep {
        /** Every piece. */
        ALL,
        /** The piece with the most voxels; the first found of equal ones. */
        LARGEST,
        /** The pieces touching the bottom of the grid's box, as if resting on the ground. */
        GROUNDED;

        /**
         * A choice from its recipe name.
         *
         * @param name {@code all}, {@code largest} or {@code grounded}.
         * @return The choice.
         * @throws GridException If it is none of them.
         */
        public static Keep of(@NonNull String name) {
            for (Keep keep : values()) {
                if (keep.name().toLowerCase(Locale.ROOT).equals(name.strip())) {
                    return keep;
                }
            }
            throw new GridException("keep is all, largest or grounded, not " + name);
        }
    }

    /** The six face neighbors' offsets, x, y and z. */
    private static final int[][] NEIGHBORS = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}
    };

    /** Not made. */
    private Voxels() {}

    /**
     * The coarsest resolution whose voxels a box's corners lie on.
     *
     * @param box The box.
     * @return 1, 2 or 4.
     */
    public static int resolutionOf(@NonNull Box box) {
        for (int resolution = 1; resolution < Grid.MAX_RESOLUTION; resolution *= 2) {
            final int size = Grid.voxelSize(resolution);
            boolean on = true;
            for (int axis = 0; axis < 3; ++axis) {
                on &= box.from().get(axis) % size == 0 && box.to().get(axis) % size == 0;
            }
            if (on) {
                return resolution;
            }
        }
        return Grid.MAX_RESOLUTION;
    }

    /**
     * The resolution a shape needs as voxels.
     *
     * @param shape A box or voxel grid.
     * @return 1, 2 or 4.
     * @throws GridException If it is a plane.
     */
    public static int resolutionOf(@NonNull Primitive shape) {
        return switch (shape) {
            case Box box -> resolutionOf(box);
            case VoxelGrid grid -> grid.getResolution();
            case Plane plane -> throw new GridException("a plane has no inside to make voxels of");
            case Round round ->
                    throw new GridException(
                            "a round shape with sides can't be combined as voxels; leave out its"
                                    + " sides");
        };
    }

    /**
     * The box a shape fills.
     *
     * @param shape A box or voxel grid.
     * @return Its box.
     * @throws GridException If it is a plane.
     */
    public static Box boxOf(@NonNull Primitive shape) {
        return switch (shape) {
            case Box box -> box;
            case VoxelGrid grid -> grid.getBox();
            case Plane plane -> throw new GridException("a plane has no inside to make voxels of");
            case Round round ->
                    throw new GridException(
                            "a round shape with sides can't be combined as voxels; leave out its"
                                    + " sides");
        };
    }

    /**
     * Put a shape into a new grid: each voxel whose middle is inside the shape gets its slot.
     *
     * @param shape A box or voxel grid.
     * @param slot The slot number a box fills with; a grid keeps its own.
     * @param box The new grid's box.
     * @param resolution The new grid's resolution, at least as fine as the shape's.
     * @return The grid.
     * @throws GridException If the shape is a plane.
     */
    public static VoxelGrid of(
            @NonNull Primitive shape, int slot, @NonNull Box box, int resolution) {
        final VoxelGrid grid = new VoxelGrid(box, resolution);
        final Box filled = boxOf(shape);
        final Vec low = filled.from().times(2);
        final Vec high = filled.to().times(2);
        for (int y = 0; y < grid.count(1); ++y) {
            for (int z = 0; z < grid.count(2); ++z) {
                for (int x = 0; x < grid.count(0); ++x) {
                    final Vec middle = grid.middle(x, y, z);
                    if (shape instanceof VoxelGrid source) {
                        grid.set(x, y, z, source.sample(middle));
                    } else if (middle.x() > low.x()
                            && middle.y() > low.y()
                            && middle.z() > low.z()
                            && middle.x() < high.x()
                            && middle.y() < high.y()
                            && middle.z() < high.z()) {
                        grid.set(x, y, z, slot);
                    }
                }
            }
        }
        return grid;
    }

    /**
     * Combine two grids over the same box at the same resolution.
     *
     * @param operation How.
     * @param first The first grid, which is changed.
     * @param second The second grid.
     * @return The first grid.
     */
    public static VoxelGrid combine(
            @NonNull Operation operation, @NonNull VoxelGrid first, @NonNull VoxelGrid second) {
        if (!first.getBox().equals(second.getBox())
                || first.getResolution() != second.getResolution()) {
            throw new IllegalArgumentException("Voxel grids combine only over the same voxels");
        }
        for (int y = 0; y < first.count(1); ++y) {
            for (int z = 0; z < first.count(2); ++z) {
                for (int x = 0; x < first.count(0); ++x) {
                    final int a = first.get(x, y, z);
                    final int b = second.get(x, y, z);
                    final int result =
                            switch (operation) {
                                case UNION -> b != 0 ? b : a;
                                case SUBTRACT -> b != 0 ? 0 : a;
                                case INTERSECT -> b != 0 ? a : 0;
                            };
                    if (result != a) {
                        first.set(x, y, z, result);
                    }
                }
            }
        }
        return first;
    }

    /**
     * Keep some of a grid's pieces, emptying the rest. Voxels that touch only by an edge or a
     * corner are separate pieces.
     *
     * @param grid The grid, which is changed.
     * @param keep Which pieces to keep.
     * @return The grid.
     */
    public static VoxelGrid keep(@NonNull VoxelGrid grid, @NonNull Keep keep) {
        if (keep == Keep.ALL) {
            return grid;
        }
        final int countX = grid.count(0);
        final int countY = grid.count(1);
        final int countZ = grid.count(2);
        final int total = countX * countY * countZ;
        // Each voxel's piece, from 1; 0 for empty voxels and ones not reached yet
        final int[] piece = new int[total];
        final List<Integer> sizes = new ArrayList<>();
        final List<Boolean> grounded = new ArrayList<>();
        final int[] queue = new int[total];
        for (int start = 0; start < total; ++start) {
            if (piece[start] != 0
                    || grid.get(
                                    x(start, countX),
                                    y(start, countX, countZ),
                                    z(start, countX, countZ))
                            == 0) {
                continue;
            }
            final int id = sizes.size() + 1;
            int head = 0;
            int tail = 0;
            queue[tail++] = start;
            piece[start] = id;
            boolean ground = false;
            while (head < tail) {
                final int at = queue[head++];
                final int x = x(at, countX);
                final int y = y(at, countX, countZ);
                final int z = z(at, countX, countZ);
                ground |= y == 0;
                for (int[] step : NEIGHBORS) {
                    final int nx = x + step[0];
                    final int ny = y + step[1];
                    final int nz = z + step[2];
                    if (nx < 0
                            || ny < 0
                            || nz < 0
                            || nx >= countX
                            || ny >= countY
                            || nz >= countZ) {
                        continue;
                    }
                    final int next = index(nx, ny, nz, countX, countZ);
                    if (piece[next] == 0 && grid.get(nx, ny, nz) != 0) {
                        piece[next] = id;
                        queue[tail++] = next;
                    }
                }
            }
            sizes.add(tail);
            grounded.add(ground);
        }
        int largest = 0;
        for (int i = 1; i < sizes.size(); ++i) {
            if (sizes.get(i) > sizes.get(largest)) {
                largest = i;
            }
        }
        for (int at = 0; at < total; ++at) {
            if (piece[at] == 0) {
                continue;
            }
            final int i = piece[at] - 1;
            final boolean kept = keep == Keep.LARGEST ? i == largest : grounded.get(i);
            if (!kept) {
                grid.set(x(at, countX), y(at, countX, countZ), z(at, countX, countZ), 0);
            }
        }
        return grid;
    }

    /**
     * Tidy a grid: empty voxels with no filled face neighbor, which would float alone or hang by an
     * edge or a corner, then fill empty voxels whose six neighbors are all filled with the slot
     * most of them hold. Neighbors outside the grid's box count as empty.
     *
     * @param grid The grid, which is changed.
     * @return The grid.
     */
    public static VoxelGrid tidy(@NonNull VoxelGrid grid) {
        final int countX = grid.count(0);
        final int countY = grid.count(1);
        final int countZ = grid.count(2);
        final List<int[]> loose = new ArrayList<>();
        final List<int[]> holes = new ArrayList<>();
        final int[] slots = new int[NEIGHBORS.length];
        for (int y = 0; y < countY; ++y) {
            for (int z = 0; z < countZ; ++z) {
                for (int x = 0; x < countX; ++x) {
                    int filled = 0;
                    for (int i = 0; i < NEIGHBORS.length; ++i) {
                        final int nx = x + NEIGHBORS[i][0];
                        final int ny = y + NEIGHBORS[i][1];
                        final int nz = z + NEIGHBORS[i][2];
                        final boolean inside =
                                nx >= 0
                                        && ny >= 0
                                        && nz >= 0
                                        && nx < countX
                                        && ny < countY
                                        && nz < countZ;
                        slots[i] = inside ? grid.get(nx, ny, nz) : 0;
                        if (slots[i] != 0) {
                            ++filled;
                        }
                    }
                    if (grid.get(x, y, z) != 0 && filled == 0) {
                        loose.add(new int[] {x, y, z});
                    } else if (grid.get(x, y, z) == 0 && filled == NEIGHBORS.length) {
                        holes.add(new int[] {x, y, z, mostCommon(slots)});
                    }
                }
            }
        }
        for (int[] voxel : loose) {
            grid.set(voxel[0], voxel[1], voxel[2], 0);
        }
        for (int[] voxel : holes) {
            grid.set(voxel[0], voxel[1], voxel[2], voxel[3]);
        }
        return grid;
    }

    /**
     * The value most often in a list, the lowest of equally common ones.
     *
     * @param values The values.
     * @return The value.
     */
    private static int mostCommon(int[] values) {
        int best = values[0];
        int bestCount = 0;
        for (int value : values) {
            int count = 0;
            for (int other : values) {
                if (other == value) {
                    ++count;
                }
            }
            if (count > bestCount || count == bestCount && value < best) {
                best = value;
                bestCount = count;
            }
        }
        return best;
    }

    /**
     * A voxel's place in a flat array, y slowest, then z, then x.
     *
     * @param x Its x index.
     * @param y Its y index.
     * @param z Its z index.
     * @param countX The grid's voxels along x.
     * @param countZ The grid's voxels along z.
     * @return The place.
     */
    private static int index(int x, int y, int z, int countX, int countZ) {
        return x + countX * (z + countZ * y);
    }

    /**
     * The x index of a flat place.
     *
     * @param index The place.
     * @param countX The grid's voxels along x.
     * @return The x index.
     */
    private static int x(int index, int countX) {
        return index % countX;
    }

    /**
     * The y index of a flat place.
     *
     * @param index The place.
     * @param countX The grid's voxels along x.
     * @param countZ The grid's voxels along z.
     * @return The y index.
     */
    private static int y(int index, int countX, int countZ) {
        return index / (countX * countZ);
    }

    /**
     * The z index of a flat place.
     *
     * @param index The place.
     * @param countX The grid's voxels along x.
     * @param countZ The grid's voxels along z.
     * @return The z index.
     */
    private static int z(int index, int countX, int countZ) {
        return index / countX % countZ;
    }
}
