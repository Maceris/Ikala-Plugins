package com.ikalagaming.factory.sim;

import com.ikalagaming.util.LongIntMap;

import lombok.NonNull;

/**
 * Recent block changes, each stamped with the command frame it happened in, so movement can be
 * stepped against the blocks as they were at any recent frame. A change stamped F happened after
 * the movement of frame F, so movement in frame F sees it only if it is stamped before F. See the
 * Command Frames design doc, "Blocks in Frames".
 *
 * <p>Only each block's shape, outline, climbable faces, and whether it was a fluid and could be
 * held on to before are kept, since that is all movement and aiming read. Changes live in primitive
 * arrays used as a ring, oldest first, and a map from each block's packed position to the oldest
 * change with that key, chained to the later ones, so nothing is boxed and adding and forgetting
 * allocate nothing once the ring is big enough. One thread only.
 */
public final class BlockHistory {

    /** What a chain ends with. */
    private static final int NONE = -1;

    /** The trait of a block that was a fluid. */
    private static final int FLUID = 1;

    /** The trait of a block that could be held on to. */
    private static final int HOLDS = 2;

    /** The ring's first size, a power of two. */
    private static final int START_CAPACITY = 64;

    /** The bits of a packed x or z. */
    private static final int WIDE_BITS = 24;

    /** The bits of a packed y. */
    private static final int Y_BITS = 16;

    /** Masks for the packed parts. */
    private static final long WIDE_MASK = (1L << WIDE_BITS) - 1;

    private static final long Y_MASK = (1L << Y_BITS) - 1;

    /** The frame each change happened in, by slot. */
    private long[] frames = new long[START_CAPACITY];

    /** Each change's block, by slot. */
    private int[] xs = new int[START_CAPACITY];

    private int[] ys = new int[START_CAPACITY];
    private int[] zs = new int[START_CAPACITY];

    /** Each changed block's shape before, by slot. */
    private BlockShape[] shapesBefore = new BlockShape[START_CAPACITY];

    /** Each changed block's outline before, by slot. */
    private BlockShape[] outlinesBefore = new BlockShape[START_CAPACITY];

    /** Each changed block's climbable faces before, by slot. */
    private int[] climbsBefore = new int[START_CAPACITY];

    /** Whether each changed block was {@link #FLUID} and {@link #HOLDS} before, by slot. */
    private byte[] traitsBefore = new byte[START_CAPACITY];

    /** The slot of the next change with the same key, or {@link #NONE}, by slot. */
    private int[] next = new int[START_CAPACITY];

    /** The slot of the oldest change, by packed position. */
    private final LongIntMap oldest = new LongIntMap(START_CAPACITY);

    /** The slot of the oldest change kept. */
    private int head;

    /** How many changes are kept. */
    private int size;

    /**
     * A box around every kept change, so blocks outside it are answered without a lookup. It only
     * grows until everything is forgotten.
     */
    private int minX = Integer.MAX_VALUE;

    private int minY = Integer.MAX_VALUE;
    private int minZ = Integer.MAX_VALUE;
    private int maxX = Integer.MIN_VALUE;
    private int maxY = Integer.MIN_VALUE;
    private int maxZ = Integer.MIN_VALUE;

    /**
     * A block's position packed into a key: 24 bits each of x and z, 16 of y. Blocks further out
     * than those hold share keys with others, so every lookup still checks the whole position.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @return The key.
     */
    static long key(int x, int y, int z) {
        return (x & WIDE_MASK) << (WIDE_BITS + Y_BITS) | (z & WIDE_MASK) << Y_BITS | y & Y_MASK;
    }

    /**
     * Keep a change. Changes at one position must come in frame order, as the server sends them.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @param frame The command frame it happened in.
     * @param shapeBefore The block's shape before, which was also its outline.
     */
    public void record(int x, int y, int z, long frame, @NonNull BlockShape shapeBefore) {
        record(x, y, z, frame, shapeBefore, shapeBefore);
    }

    /**
     * Keep a change. Changes at one position must come in frame order, as the server sends them.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @param frame The command frame it happened in.
     * @param shapeBefore The block's shape before.
     * @param outlineBefore The block's outline before.
     */
    public void record(
            int x,
            int y,
            int z,
            long frame,
            @NonNull BlockShape shapeBefore,
            @NonNull BlockShape outlineBefore) {
        record(x, y, z, frame, shapeBefore, outlineBefore, 0, HOLDS);
    }

    /**
     * Keep a change, reading the block as it was from a view of the blocks before it.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @param frame The command frame it happened in.
     * @param before The blocks before the change.
     */
    public void record(int x, int y, int z, long frame, @NonNull BlockView before) {
        record(
                x,
                y,
                z,
                frame,
                before.shape(x, y, z),
                before.outline(x, y, z),
                before.climbFaces(x, y, z),
                (before.fluid(x, y, z) ? FLUID : 0) | (before.holds(x, y, z) ? HOLDS : 0));
    }

    /**
     * Keep a change. Changes at one position must come in frame order, as the server sends them.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @param frame The command frame it happened in.
     * @param shapeBefore The block's shape before.
     * @param outlineBefore The block's outline before.
     * @param climbBefore The block's climbable faces before.
     * @param traits Whether it was {@link #FLUID} and {@link #HOLDS} before.
     */
    private void record(
            int x,
            int y,
            int z,
            long frame,
            @NonNull BlockShape shapeBefore,
            @NonNull BlockShape outlineBefore,
            int climbBefore,
            int traits) {
        if (size == frames.length) {
            grow();
        }
        final int slot = (head + size) & (frames.length - 1);
        frames[slot] = frame;
        xs[slot] = x;
        ys[slot] = y;
        zs[slot] = z;
        shapesBefore[slot] = shapeBefore;
        outlinesBefore[slot] = outlineBefore;
        climbsBefore[slot] = climbBefore;
        traitsBefore[slot] = (byte) traits;
        next[slot] = NONE;
        ++size;
        final long key = key(x, y, z);
        int at = oldest.get(key);
        if (at == LongIntMap.MISSING) {
            oldest.put(key, slot);
        } else {
            while (next[at] != NONE) {
                at = next[at];
            }
            next[at] = slot;
        }
        minX = Math.min(minX, x);
        minY = Math.min(minY, y);
        minZ = Math.min(minZ, z);
        maxX = Math.max(maxX, x);
        maxY = Math.max(maxY, y);
        maxZ = Math.max(maxZ, z);
    }

    /** Double the ring, keeping the changes in order. */
    private void grow() {
        final long[] oldFrames = frames;
        final int[] oldXs = xs;
        final int[] oldYs = ys;
        final int[] oldZs = zs;
        final BlockShape[] oldShapes = shapesBefore;
        final BlockShape[] oldOutlines = outlinesBefore;
        final int[] oldClimbs = climbsBefore;
        final byte[] oldTraits = traitsBefore;
        final int oldHead = head;
        final int count = size;
        final int capacity = oldFrames.length << 1;
        frames = new long[capacity];
        xs = new int[capacity];
        ys = new int[capacity];
        zs = new int[capacity];
        shapesBefore = new BlockShape[capacity];
        outlinesBefore = new BlockShape[capacity];
        climbsBefore = new int[capacity];
        traitsBefore = new byte[capacity];
        next = new int[capacity];
        oldest.clear();
        head = 0;
        size = 0;
        for (int i = 0; i < count; ++i) {
            final int from = (oldHead + i) & (oldFrames.length - 1);
            record(
                    oldXs[from],
                    oldYs[from],
                    oldZs[from],
                    oldFrames[from],
                    oldShapes[from],
                    oldOutlines[from],
                    oldClimbs[from],
                    oldTraits[from]);
        }
    }

    /**
     * Forget changes from before a frame, which nothing replays any more.
     *
     * @param frame The oldest frame to keep changes from.
     */
    public void forgetBefore(long frame) {
        while (size > 0 && frames[head] < frame) {
            final long key = key(xs[head], ys[head], zs[head]);
            // The oldest change overall is the oldest with its key, so it heads its chain
            if (next[head] == NONE) {
                oldest.remove(key);
            } else {
                oldest.put(key, next[head]);
            }
            shapesBefore[head] = null;
            outlinesBefore[head] = null;
            head = (head + 1) & (frames.length - 1);
            --size;
        }
        if (size == 0) {
            clear();
        }
    }

    /**
     * How many changes are kept.
     *
     * @return The count.
     */
    public int size() {
        return size;
    }

    /** Forget everything, as when leaving a world. */
    public void clear() {
        oldest.clear();
        head = 0;
        size = 0;
        minX = Integer.MAX_VALUE;
        minY = Integer.MAX_VALUE;
        minZ = Integer.MAX_VALUE;
        maxX = Integer.MIN_VALUE;
        maxY = Integer.MIN_VALUE;
        maxZ = Integer.MIN_VALUE;
    }

    /**
     * A block's shape for movement in a frame, if a change since then says.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @param frame The command frame being stepped.
     * @return The shape, or null if no kept change is stamped at or after the frame, so the blocks
     *     as they are now answer.
     */
    BlockShape shapeAt(int x, int y, int z, long frame) {
        final int at = changeAt(x, y, z, frame);
        return at == LongIntMap.MISSING ? null : shapesBefore[at];
    }

    /**
     * A block's outline for aiming in a frame, if a change since then says.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @param frame The command frame being stepped.
     * @return The outline, or null if no kept change is stamped at or after the frame.
     */
    BlockShape outlineAt(int x, int y, int z, long frame) {
        final int at = changeAt(x, y, z, frame);
        return at == LongIntMap.MISSING ? null : outlinesBefore[at];
    }

    /**
     * A block's climbable faces in a frame, if a change since then says.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @param frame The command frame being stepped.
     * @return The faces, or -1 if no kept change is stamped at or after the frame.
     */
    int climbFacesAt(int x, int y, int z, long frame) {
        final int at = changeAt(x, y, z, frame);
        return at == LongIntMap.MISSING ? -1 : climbsBefore[at];
    }

    /**
     * Whether a block had a trait in a frame, if a change since then says.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @param frame The command frame being stepped.
     * @param trait {@link #FLUID} or {@link #HOLDS}.
     * @param now Whether it has it now.
     * @return Whether it had it: as now if no kept change is stamped at or after the frame.
     */
    private boolean traitAt(int x, int y, int z, long frame, int trait, boolean now) {
        final int at = changeAt(x, y, z, frame);
        return at == LongIntMap.MISSING ? now : (traitsBefore[at] & trait) != 0;
    }

    /**
     * The oldest kept change to a block stamped at or after a frame.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @param frame The command frame being stepped.
     * @return Its slot, or {@link LongIntMap#MISSING} if there is none.
     */
    private int changeAt(int x, int y, int z, long frame) {
        if (x < minX || x > maxX || y < minY || y > maxY || z < minZ || z > maxZ) {
            return LongIntMap.MISSING;
        }
        int at = oldest.get(key(x, y, z));
        while (at != LongIntMap.MISSING) {
            if (frames[at] >= frame && xs[at] == x && ys[at] == y && zs[at] == z) {
                return at;
            }
            at = next[at];
        }
        return LongIntMap.MISSING;
    }

    /**
     * A view of some blocks as movement saw them in a frame, which can be moved to another frame
     * without making a new view.
     */
    public static final class AtFrame implements BlockView {

        /** The blocks as they are now. */
        private final BlockView now;

        /** The changes since. */
        private final BlockHistory history;

        /** The frame being stepped. */
        private long frame;

        /**
         * A view.
         *
         * @param now The blocks as they are now.
         * @param history The changes since.
         */
        public AtFrame(@NonNull BlockView now, @NonNull BlockHistory history) {
            this.now = now;
            this.history = history;
        }

        /**
         * Look at another frame.
         *
         * @param newFrame The command frame being stepped.
         */
        public void setFrame(long newFrame) {
            frame = newFrame;
        }

        @Override
        public BlockShape shape(int x, int y, int z) {
            final BlockShape then = history.shapeAt(x, y, z, frame);
            return then == null ? now.shape(x, y, z) : then;
        }

        @Override
        public BlockShape outline(int x, int y, int z) {
            final BlockShape then = history.outlineAt(x, y, z, frame);
            return then == null ? now.outline(x, y, z) : then;
        }

        @Override
        public int climbFaces(int x, int y, int z) {
            final int then = history.climbFacesAt(x, y, z, frame);
            return then < 0 ? now.climbFaces(x, y, z) : then;
        }

        @Override
        public boolean fluid(int x, int y, int z) {
            return history.traitAt(x, y, z, frame, FLUID, now.fluid(x, y, z));
        }

        @Override
        public boolean holds(int x, int y, int z) {
            return history.traitAt(x, y, z, frame, HOLDS, now.holds(x, y, z));
        }
    }
}
