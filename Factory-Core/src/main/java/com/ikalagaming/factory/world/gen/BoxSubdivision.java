package com.ikalagaming.factory.world.gen;

import lombok.NonNull;

/**
 * Space split into boxes by recursive splitting, as a pure function of a seed and a position: the
 * rooms of endless halls and building interiors, and later the blocks and plots of a city plan.
 *
 * <p>Space is tiled by root boxes of {@code rootSize}. Each box either stays whole, becoming a
 * room, or splits across one axis, and each part does the same. Whether a box splits, along which
 * axis and where, comes from a hash of the seed and the box's own corners, so any thread can find
 * the room at any position by walking down from its root, without generating anything else, and the
 * same box always splits the same way.
 *
 * <p>A box may split along an axis only where both halves would be at least {@code minSize} on it
 * and the axis has a weight above 0. A box that may split always does if it is larger than {@code
 * maxSize} on an axis that may split, and otherwise does with {@code splitChance}. Among the axes
 * that may split, one is picked with chance in proportion to its weight. With {@link Corridors}, a
 * split across x or z sometimes leaves a corridor between its halves: a room as narrow as the
 * corridor's width that runs the whole length of the box and never splits further.
 *
 * <p>With {@link Doors}, every wall a split makes across x or z gets doorways, and so does every
 * face between two root boxes. Each part of a split is connected inside itself, so this connects
 * every room. A doorway is cut through the outermost block layer of the rooms on both sides of the
 * wall, a few blocks above the bottom of the box the split divided, and again a level higher for
 * each storey of that box. Splits across y get none: storeys link only through rooms tall enough to
 * span them.
 */
public final class BoxSubdivision {

    /**
     * Doorways through the walls splits make.
     *
     * @param width How wide a doorway is, in blocks, along the wall; 0 for none.
     * @param height How tall, in blocks, from the block above the box's bottom layer.
     * @param spacing A wall gets one doorway for each this many blocks of its length, and at least
     *     one.
     * @param level The height of a storey, in blocks: doorways repeat every this many blocks up a
     *     box; 0 for only at its bottom.
     * @param wideChance The chance a doorway is an opening of up to its share of the wall instead.
     */
    public record Doors(int width, int height, int spacing, int level, double wideChance) {
        /** No doorways. */
        public static final Doors NONE = new Doors(0, 0, 0, 0, 0);

        /**
         * Whether there are doorways at all.
         *
         * @return True if doorways are cut.
         */
        public boolean any() {
            return width > 0 && height > 0;
        }
    }

    /**
     * Corridors left between the halves of splits.
     *
     * @param chance The chance a split across x or z that has room for one leaves a corridor.
     * @param width The corridor's width across the split, in blocks, its walls included.
     */
    public record Corridors(double chance, int width) {
        /** No corridors. */
        public static final Corridors NONE = new Corridors(0, 0);
    }

    /**
     * One box that doesn't split: a room. The minimum corner is inclusive and the maximum
     * exclusive, in blocks.
     *
     * @param minX The least x.
     * @param minY The least y.
     * @param minZ The least z.
     * @param maxX One past the greatest x.
     * @param maxY One past the greatest y.
     * @param maxZ One past the greatest z.
     * @param hash A hash of the room, for anything picked per room.
     */
    public record Room(
            long minX, long minY, long minZ, long maxX, long maxY, long maxZ, long hash) {

        /**
         * Whether the block at a position is in the room.
         *
         * @param x The x coordinate.
         * @param y The y coordinate.
         * @param z The z coordinate.
         * @return True if inside.
         */
        public boolean contains(double x, double y, double z) {
            final double bx = Math.floor(x);
            final double by = Math.floor(y);
            final double bz = Math.floor(z);
            return bx >= minX && bx < maxX && by >= minY && by < maxY && bz >= minZ && bz < maxZ;
        }

        /**
         * How many blocks the room holds.
         *
         * @return Its volume.
         */
        public double volume() {
            return (double) (maxX - minX) * (maxY - minY) * (maxZ - minZ);
        }

        /**
         * A number from 0 up to 1 that is the same everywhere in the room.
         *
         * @return The room's value.
         */
        public double unit() {
            return BoxSubdivision.unit(hash);
        }
    }

    /**
     * The working state of one walk down from a root box, so that walks, done for every block
     * generated, allocate nothing. One thread's own: callers that sample often keep one and pass
     * it in, and the methods without one use a per-thread one.
     */
    public static final class Walk {
        /** The block being looked up. */
        final long[] block = new long[AXES];

        /** The current box's minimum corner. */
        final long[] lo = new long[AXES];

        /** The current box's maximum corner, exclusive. */
        final long[] hi = new long[AXES];

        /** Each axis's weight for the current split. */
        final double[] weights = new double[AXES];

        /** The axis the last split was across. */
        int axis;

        /** Where the last split's low part ends. */
        long cut;

        /**
         * The width of the last split's corridor, starting at {@link #cut}; 0 for none, when the
         * high part starts at {@code cut}.
         */
        long corridor;

        /**
         * Set the block to the one a position is in.
         *
         * @param x The x coordinate.
         * @param y The y coordinate.
         * @param z The z coordinate.
         */
        void blockOf(double x, double y, double z) {
            block[0] = (long) Math.floor(x);
            block[1] = (long) Math.floor(y);
            block[2] = (long) Math.floor(z);
        }
    }

    /** Each thread's walk state. */
    private static final ThreadLocal<Walk> WALKS = ThreadLocal.withInitial(Walk::new);

    /** How many axes boxes have. */
    private static final int AXES = 3;

    /** The vertical axis, which never gets doorways or corridors. */
    private static final int Y = 1;

    /** The scale that turns the top 53 bits of a hash into a number from 0 up to 1. */
    private static final double UNIT_SCALE = 0x1.0p-53;

    /** How many low bits of a hash are dropped to make a number from 0 up to 1. */
    private static final int UNIT_SHIFT = Long.SIZE - 53;

    /** The salt of the hash that picks the axis to split along. */
    private static final long AXIS_SALT = 1;

    /** The salt of the hash that picks where to split. */
    private static final long POSITION_SALT = 2;

    /** The salt of the hash that decides on a corridor. */
    private static final long CORRIDOR_SALT = 3;

    /** The salt of a corridor room's own hash. */
    private static final long CORRIDOR_ROOM_SALT = 4;

    /** The salt of the hashes that place a split's doorways; the wall's index is added. */
    private static final long DOOR_SALT = 16;

    /** The salt of the hashes that place doorways between root boxes; the axis is added. */
    private static final long ROOT_DOOR_SALT = 32;

    /** The salt of the hash that picks a doorway's width. */
    private static final long WIDTH_SALT = 5;

    /** The salt of the hash that decides on a wide opening. */
    private static final long WIDE_SALT = 6;

    /** The seed every hash starts from. */
    private final long seed;

    /** The root boxes' size, along x, y and z. */
    private final long[] rootSize;

    /** The smallest a room may be, along x, y and z. */
    private final long[] minSize;

    /** The largest a room may be, along x, y and z, where it can split. */
    private final long[] maxSize;

    /** The chance each box that may split does. */
    private final double splitChance;

    /** How likely each axis is to be split along, relative to the others. */
    private final double[] axisWeights;

    /** The doorways. */
    private final Doors doors;

    /** The corridors. */
    private final Corridors corridors;

    /**
     * Set up a subdivision without doorways or corridors.
     *
     * @param seed The seed.
     * @param rootSize The root boxes' size along x, y and z, each at least 1.
     * @param minSize The smallest a room may be along x, y and z, each at least 1.
     * @param splitChance The chance a box that may split does, from 0 to 1.
     * @param axisWeights How likely each axis is to be split along, each at least 0.
     */
    public BoxSubdivision(
            long seed,
            long @NonNull [] rootSize,
            long @NonNull [] minSize,
            double splitChance,
            double @NonNull [] axisWeights) {
        this(
                seed,
                rootSize,
                minSize,
                rootSize,
                splitChance,
                axisWeights,
                Doors.NONE,
                Corridors.NONE);
    }

    /**
     * Set up a subdivision.
     *
     * @param seed The seed.
     * @param rootSize The root boxes' size along x, y and z, each at least 1.
     * @param minSize The smallest a room may be along x, y and z, each at least 1.
     * @param maxSize Boxes larger than this along an axis they may split across always split.
     * @param splitChance The chance a box that may split does, from 0 to 1.
     * @param axisWeights How likely each axis is to be split along, each at least 0.
     * @param doors The doorways.
     * @param corridors The corridors.
     */
    public BoxSubdivision(
            long seed,
            long @NonNull [] rootSize,
            long @NonNull [] minSize,
            long @NonNull [] maxSize,
            double splitChance,
            double @NonNull [] axisWeights,
            @NonNull Doors doors,
            @NonNull Corridors corridors) {
        if (rootSize.length != AXES
                || minSize.length != AXES
                || maxSize.length != AXES
                || axisWeights.length != AXES) {
            throw new IllegalArgumentException("Sizes and weights need one value per axis");
        }
        for (int a = 0; a < AXES; ++a) {
            if (rootSize[a] < 1 || minSize[a] < 1 || maxSize[a] < 1 || axisWeights[a] < 0) {
                throw new IllegalArgumentException(
                        "Sizes must be at least 1 and weights at least 0");
            }
        }
        if (doors.width() < 0
                || doors.height() < 0
                || doors.spacing() < 0
                || doors.level() < 0
                || corridors.width() < 0) {
            throw new IllegalArgumentException("Door and corridor sizes can't be negative");
        }
        this.seed = seed;
        this.rootSize = rootSize.clone();
        this.minSize = minSize.clone();
        this.maxSize = maxSize.clone();
        this.splitChance = Math.clamp(splitChance, 0, 1);
        this.axisWeights = axisWeights.clone();
        this.doors = doors;
        this.corridors = corridors;
    }

    /**
     * Set a box to the root box around a block.
     *
     * @param block The block.
     * @param lo Filled with the minimum corner.
     * @param hi Filled with the maximum corner, exclusive.
     */
    private void root(long @NonNull [] block, long @NonNull [] lo, long @NonNull [] hi) {
        for (int a = 0; a < AXES; ++a) {
            lo[a] = Math.floorDiv(block[a], rootSize[a]) * rootSize[a];
            hi[a] = lo[a] + rootSize[a];
        }
    }

    /**
     * The room the block at a position is in.
     *
     * @param x The x coordinate.
     * @param y The y coordinate.
     * @param z The z coordinate.
     * @return The room.
     */
    public Room roomAt(double x, double y, double z) {
        final Walk walk = WALKS.get();
        final long hash = walkToRoom(walk, x, y, z);
        final long[] lo = walk.lo;
        final long[] hi = walk.hi;
        return new Room(lo[0], lo[1], lo[2], hi[0], hi[1], hi[2], hash);
    }

    /**
     * Find the room the block at a position is in without allocating: its corners are written to
     * an array as minimum x, y, z then maximum x, y, z (exclusive), as in {@link Room}.
     *
     * @param x The x coordinate.
     * @param y The y coordinate.
     * @param z The z coordinate.
     * @param bounds Where to write the corners.
     * @param offset Where in it to start.
     * @return The room's hash, as {@link Room#hash()}.
     */
    public long findRoom(double x, double y, double z, long @NonNull [] bounds, int offset) {
        return findRoom(x, y, z, bounds, offset, WALKS.get());
    }

    /**
     * {@link #findRoom(double, double, double, long[], int)} with the caller's walk state, which
     * saves a thread-local lookup.
     *
     * @param x The x coordinate.
     * @param y The y coordinate.
     * @param z The z coordinate.
     * @param bounds Where to write the corners.
     * @param offset Where in it to start.
     * @param walk Walk state used only by this thread.
     * @return The room's hash, as {@link Room#hash()}.
     */
    public long findRoom(
            double x,
            double y,
            double z,
            long @NonNull [] bounds,
            int offset,
            @NonNull Walk walk) {
        final long hash = walkToRoom(walk, x, y, z);
        System.arraycopy(walk.lo, 0, bounds, offset, AXES);
        System.arraycopy(walk.hi, 0, bounds, offset + AXES, AXES);
        return hash;
    }

    /**
     * Walk down from the root box to the room the block at a position is in, leaving its corners
     * in the walk's current box.
     *
     * @param walk The walk.
     * @param x The x coordinate.
     * @param y The y coordinate.
     * @param z The z coordinate.
     * @return The room's hash.
     */
    private long walkToRoom(@NonNull Walk walk, double x, double y, double z) {
        walk.blockOf(x, y, z);
        final long[] block = walk.block;
        final long[] lo = walk.lo;
        final long[] hi = walk.hi;
        root(block, lo, hi);
        while (true) {
            final long hash = hash(lo, hi);
            if (!split(walk, hash)) {
                return hash;
            }
            final int a = walk.axis;
            final long cut = walk.cut;
            if (block[a] < cut) {
                hi[a] = cut;
            } else if (block[a] < cut + walk.corridor) {
                lo[a] = cut;
                hi[a] = cut + walk.corridor;
                return WorldgenHash.combine(hash, CORRIDOR_ROOM_SALT);
            } else {
                lo[a] = cut + walk.corridor;
            }
        }
    }

    /**
     * Whether the block at a position is in a doorway: on either side of a wall a split made or of
     * a face between root boxes, where a doorway goes through it.
     *
     * @param x The x coordinate.
     * @param y The y coordinate.
     * @param z The z coordinate.
     * @return True in a doorway.
     */
    public boolean inDoorway(double x, double y, double z) {
        return inDoorway(x, y, z, WALKS.get());
    }

    /**
     * {@link #inDoorway(double, double, double)} with the caller's walk state, which saves a
     * thread-local lookup.
     *
     * @param x The x coordinate.
     * @param y The y coordinate.
     * @param z The z coordinate.
     * @param walk Walk state used only by this thread.
     * @return True in a doorway.
     */
    public boolean inDoorway(double x, double y, double z, @NonNull Walk walk) {
        if (!doors.any()) {
            return false;
        }
        walk.blockOf(x, y, z);
        final long[] block = walk.block;
        final long[] lo = walk.lo;
        final long[] hi = walk.hi;
        root(block, lo, hi);
        if (inRootDoorway(block, lo, hi)) {
            return true;
        }
        while (true) {
            final long hash = hash(lo, hi);
            if (!split(walk, hash)) {
                return false;
            }
            final int a = walk.axis;
            final long cut = walk.cut;
            final long corridor = walk.corridor;
            if (a != Y) {
                final int walls = corridor > 0 ? 2 : 1;
                for (int i = 0; i < walls; ++i) {
                    final long wall = i == 0 ? cut : cut + corridor;
                    if ((block[a] == wall - 1 || block[a] == wall)
                            && inWallDoorway(
                                    a, lo, hi, WorldgenHash.combine(hash, DOOR_SALT + i), block)) {
                        return true;
                    }
                }
            }
            if (block[a] < cut) {
                hi[a] = cut;
            } else if (block[a] < cut + corridor) {
                // A corridor never splits again
                return false;
            } else {
                lo[a] = cut + corridor;
            }
        }
    }

    /**
     * Whether a block is in a doorway through a face of its root box. Both root boxes beside the
     * face place its doorways from the same hash and the same span, so they agree.
     *
     * @param block The block.
     * @param lo The root box's minimum corner.
     * @param hi The root box's maximum corner, exclusive.
     * @return True in a doorway.
     */
    private boolean inRootDoorway(
            long @NonNull [] block, long @NonNull [] lo, long @NonNull [] hi) {
        for (int a = 0; a < AXES; ++a) {
            if (a == Y) {
                continue;
            }
            final long face;
            if (block[a] == lo[a]) {
                face = lo[a];
            } else if (block[a] == hi[a] - 1) {
                face = hi[a];
            } else {
                continue;
            }
            final int across = tangent(a);
            long hash = WorldgenHash.combine(seed, ROOT_DOOR_SALT + a);
            hash = WorldgenHash.combine(hash, face);
            hash = WorldgenHash.combine(hash, lo[across]);
            hash = WorldgenHash.combine(hash, lo[Y]);
            if (inWallDoorway(a, lo, hi, hash, block)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a block next to a wall across an axis is in one of its doorways.
     *
     * @param axis The axis the wall is across, x or z.
     * @param lo The minimum corner of the box the wall divides.
     * @param hi Its maximum corner, exclusive.
     * @param wallHash The hash that places the wall's doorways.
     * @param block The block, already known to be on one side of the wall.
     * @return True in a doorway.
     */
    private boolean inWallDoorway(
            int axis,
            long @NonNull [] lo,
            long @NonNull [] hi,
            long wallHash,
            long @NonNull [] block) {
        long up = block[Y] - lo[Y];
        if (doors.level() > 0) {
            up = Math.floorMod(up, doors.level());
        }
        if (up < 1 || up > doors.height() || block[Y] >= hi[Y] - 1) {
            return false;
        }
        // Doorways keep off the box's own outer walls along the wall
        final int across = tangent(axis);
        final long start = lo[across] + 1;
        final long length = hi[across] - 1 - start;
        if (length < 1) {
            return false;
        }
        final long count = Math.max(1, doors.spacing() > 0 ? length / doors.spacing() : 1);
        for (long k = 0; k < count; ++k) {
            final long from = start + k * length / count;
            final long share = start + (k + 1) * length / count - from;
            final long hash = WorldgenHash.combine(wallHash, k);
            long width = doors.width();
            if (unit(WorldgenHash.combine(hash, WIDE_SALT)) < doors.wideChance()) {
                width +=
                        (long)
                                Math.floor(
                                        unit(WorldgenHash.combine(hash, WIDTH_SALT))
                                                * Math.max(0, share - width + 1));
            }
            width = Math.min(width, share);
            if (width < 1) {
                continue;
            }
            final long first = from + (long) Math.floor(unit(hash) * (share - width + 1));
            if (block[across] >= first && block[across] < first + width) {
                return true;
            }
        }
        return false;
    }

    /**
     * The horizontal axis along a wall across another horizontal axis.
     *
     * @param axis The axis the wall is across, x or z.
     * @return The other one.
     */
    private static int tangent(int axis) {
        return axis == 0 ? 2 : 0;
    }

    /**
     * How the walk's current box splits, set in the walk's axis, cut and corridor.
     *
     * @param walk The walk, whose current box is the one to split.
     * @param hash The box's hash.
     * @return False if the box is a room.
     */
    private boolean split(@NonNull Walk walk, long hash) {
        final long[] lo = walk.lo;
        final long[] hi = walk.hi;
        final double[] weights = walk.weights;
        double total = 0;
        boolean tooBig = false;
        for (int a = 0; a < AXES; ++a) {
            final boolean splittable = hi[a] - lo[a] >= 2 * minSize[a];
            weights[a] = splittable ? axisWeights[a] : 0;
            total += weights[a];
            tooBig |= weights[a] > 0 && hi[a] - lo[a] > maxSize[a];
        }
        if (total <= 0 || !tooBig && unit(hash) >= splitChance) {
            return false;
        }
        final int axis = pickAxis(weights, total, unit(WorldgenHash.combine(hash, AXIS_SALT)));
        final long size = hi[axis] - lo[axis];
        final long corridor =
                axis != Y
                                && corridors.width() > 0
                                && size >= 2 * minSize[axis] + corridors.width()
                                && unit(WorldgenHash.combine(hash, CORRIDOR_SALT))
                                        < corridors.chance()
                        ? corridors.width()
                        : 0;
        final long choices = size - 2 * minSize[axis] - corridor + 1;
        final long cut =
                lo[axis]
                        + minSize[axis]
                        + (long)
                                Math.min(
                                        choices - 1,
                                        Math.floor(
                                                unit(WorldgenHash.combine(hash, POSITION_SALT))
                                                        * choices));
        walk.axis = axis;
        walk.cut = cut;
        walk.corridor = corridor;
        return true;
    }

    /**
     * Pick an axis in proportion to its weight.
     *
     * @param weights Each axis's weight, 0 for those that can't be picked.
     * @param total The sum of the weights, above 0.
     * @param roll A number from 0 up to 1.
     * @return The axis.
     */
    private static int pickAxis(double @NonNull [] weights, double total, double roll) {
        double remaining = roll * total;
        int last = 0;
        for (int a = 0; a < AXES; ++a) {
            if (weights[a] <= 0) {
                continue;
            }
            last = a;
            if (remaining < weights[a]) {
                return a;
            }
            remaining -= weights[a];
        }
        return last;
    }

    /**
     * The hash of a box, from the seed and its corners.
     *
     * @param lo The minimum corner.
     * @param hi The maximum corner.
     * @return The hash.
     */
    private long hash(long @NonNull [] lo, long @NonNull [] hi) {
        long hash = seed;
        for (int a = 0; a < AXES; ++a) {
            hash = WorldgenHash.combine(hash, lo[a]);
            hash = WorldgenHash.combine(hash, hi[a]);
        }
        return hash;
    }

    /**
     * A number from 0 up to 1 from a hash.
     *
     * @param hash The hash.
     * @return The number.
     */
    public static double unit(long hash) {
        return (hash >>> UNIT_SHIFT) * UNIT_SCALE;
    }
}
