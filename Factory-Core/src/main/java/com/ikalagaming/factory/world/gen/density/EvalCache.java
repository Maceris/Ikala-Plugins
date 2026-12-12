package com.ikalagaming.factory.world.gen.density;

import lombok.NonNull;

import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * Values remembered while one chunk is generated, so work that doesn't depend on every coordinate
 * is done once: a subtree that ignores y is worked out once per column, and the coarse lattice of
 * an interpolated node once per lattice point. It only ever saves work; a value from the cache is
 * the value that would have been computed.
 *
 * <p>Each cached node has its own slot, given out when data is compiled. Values are kept in an
 * open-addressing table of primitive arrays, so looking one up allocates nothing: generation does
 * millions of lookups per chunk. Not thread safe: each chunk being generated has its own. A chunk
 * borrows one with {@link #borrow()} and gives it back with {@link #giveBack}, so the next chunk on
 * the thread reuses its grown tables instead of growing new ones.
 */
public final class EvalCache {

    /**
     * Something whose values can be cached: it works out a value at a position.
     *
     * <p>Implemented by the nodes themselves rather than passed as a lambda, since a capturing
     * lambda per evaluation was most of what generation allocated.
     */
    public interface Source {
        /**
         * Work out the value without the cache's help for this node.
         *
         * @param x The x coordinate.
         * @param y The y coordinate.
         * @param z The z coordinate.
         * @param cache The chunk's cache, for the nodes below.
         * @return The value.
         */
        double uncached(double x, double y, double z, EvalCache cache);
    }

    /** How many entries the table starts with, a power of 2. */
    private static final int INITIAL_CAPACITY = 64;

    /**
     * The largest table a cache given back keeps, in entries; larger ones are dropped so one huge
     * chunk doesn't hold memory for good.
     */
    private static final int MAX_KEPT_CAPACITY = 1 << 18;

    /**
     * Each thread's caches that aren't in use. A stack, since generating one chunk can ask for
     * another on the same thread.
     */
    private static final ThreadLocal<ArrayDeque<EvalCache>> POOL =
            ThreadLocal.withInitial(ArrayDeque::new);

    /** The multiplier that spreads hash bits, from SplitMix64. */
    private static final long MIX = 0x9E37_79B9_7F4A_7C15L;

    /** The first multiplier of the SplitMix64 finalizer. */
    private static final long FINAL_1 = 0xBF58_476D_1CE4_E5B9L;

    /** The second multiplier of the SplitMix64 finalizer. */
    private static final long FINAL_2 = 0x94D0_49BB_1331_11EBL;

    /** Each entry's slot plus 1, or 0 where the entry is empty. */
    private int[] slots = new int[INITIAL_CAPACITY];

    /** Each entry's first, second and third coordinate bits, three longs per entry. */
    private long[] coordinates = new long[INITIAL_CAPACITY * 3];

    /** Each entry's value. */
    private double[] values = new double[INITIAL_CAPACITY];

    /** How many entries are filled. */
    private int size;

    /** How many values were computed rather than found, for instrumentation. */
    private long misses;

    /**
     * A remembered value, or compute and remember it.
     *
     * @param slot The node's slot, at least 0.
     * @param a The first coordinate the value depends on.
     * @param b The second coordinate the value depends on.
     * @param c The third coordinate the value depends on.
     * @param source Works out the value.
     * @param x The x coordinate to work it out at.
     * @param y The y coordinate to work it out at.
     * @param z The z coordinate to work it out at.
     * @return The value.
     */
    public double get(
            int slot,
            double a,
            double b,
            double c,
            @NonNull Source source,
            double x,
            double y,
            double z) {
        final long ba = Double.doubleToLongBits(a);
        final long bb = Double.doubleToLongBits(b);
        final long bc = Double.doubleToLongBits(c);
        final int found = find(slot, ba, bb, bc);
        if (slots[found] != 0) {
            return values[found];
        }
        ++misses;
        final double computed = source.uncached(x, y, z, this);
        // Working it out may have added entries and grown the table, so look again
        put(slot, ba, bb, bc, computed);
        return computed;
    }

    /**
     * The entry holding a key, or the empty entry where it would go.
     *
     * @param slot The slot.
     * @param a The first coordinate's bits.
     * @param b The second coordinate's bits.
     * @param c The third coordinate's bits.
     * @return The entry's index.
     */
    private int find(int slot, long a, long b, long c) {
        final int mask = slots.length - 1;
        long hash = slot * MIX;
        hash = (hash ^ a) * MIX;
        hash = (hash ^ b) * MIX;
        hash = (hash ^ c) * MIX;
        // The finalizer matters: coordinates are mostly whole numbers, whose low bits are all 0,
        // and a product's low bits only depend on its factors' low bits, so without it the index
        // hardly varied and probes ran about 30 entries long
        hash = (hash ^ (hash >>> 30)) * FINAL_1;
        hash = (hash ^ (hash >>> 27)) * FINAL_2;
        hash ^= hash >>> 31;
        int i = (int) hash & mask;
        final int stored = slot + 1;
        while (true) {
            final int s = slots[i];
            if (s == 0) {
                return i;
            }
            final int at = i * 3;
            if (s == stored
                    && coordinates[at] == a
                    && coordinates[at + 1] == b
                    && coordinates[at + 2] == c) {
                return i;
            }
            i = (i + 1) & mask;
        }
    }

    /**
     * Remember a value.
     *
     * @param slot The slot.
     * @param a The first coordinate's bits.
     * @param b The second coordinate's bits.
     * @param c The third coordinate's bits.
     * @param value The value.
     */
    private void put(int slot, long a, long b, long c, double value) {
        if ((size + 1) * 2 > slots.length) {
            grow();
        }
        final int i = find(slot, a, b, c);
        if (slots[i] == 0) {
            ++size;
            slots[i] = slot + 1;
            coordinates[i * 3] = a;
            coordinates[i * 3 + 1] = b;
            coordinates[i * 3 + 2] = c;
        }
        values[i] = value;
    }

    /** Double the table, keeping every entry. */
    private void grow() {
        final int[] oldSlots = slots;
        final long[] oldCoordinates = coordinates;
        final double[] oldValues = values;
        slots = new int[oldSlots.length * 2];
        coordinates = new long[slots.length * 3];
        values = new double[slots.length];
        for (int i = 0; i < oldSlots.length; ++i) {
            if (oldSlots[i] == 0) {
                continue;
            }
            final int at = i * 3;
            final int j =
                    find(
                            oldSlots[i] - 1,
                            oldCoordinates[at],
                            oldCoordinates[at + 1],
                            oldCoordinates[at + 2]);
            slots[j] = oldSlots[i];
            coordinates[j * 3] = oldCoordinates[at];
            coordinates[j * 3 + 1] = oldCoordinates[at + 1];
            coordinates[j * 3 + 2] = oldCoordinates[at + 2];
            values[j] = oldValues[i];
        }
    }

    /**
     * An empty cache for this thread, reused if one was given back. Give it back with {@link
     * #giveBack} when the chunk is done.
     *
     * @return The cache.
     */
    public static EvalCache borrow() {
        final EvalCache cache = POOL.get().poll();
        return cache == null ? new EvalCache() : cache;
    }

    /**
     * Give back a cache from {@link #borrow()} once it's no longer used, emptied for the next.
     *
     * @param cache The cache.
     */
    public static void giveBack(@NonNull EvalCache cache) {
        if (cache.slots.length > MAX_KEPT_CAPACITY) {
            return;
        }
        if (cache.size > 0) {
            Arrays.fill(cache.slots, 0);
            cache.size = 0;
        }
        cache.misses = 0;
        POOL.get().push(cache);
    }

    /**
     * How many values were worked out rather than remembered.
     *
     * @return The count.
     */
    public long getMisses() {
        return misses;
    }
}
