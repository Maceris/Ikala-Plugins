package com.ikalagaming.graphics.vulkan;

import com.ikalagaming.graphics.bake.SurfaceColumns;

import lombok.NonNull;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The soft surface layers of the sections baked, by world column, for the deformation field's
 * column table, see {@link DeformationField}: which surfaces stand in each column, how high, how
 * deep, how fast they fill back in and whether stamps may press them. Sections feed it as they are
 * submitted, baked again and removed. Safe from any thread.
 */
public final class SurfaceRegistry {

    /** A column's flag in the table: a surface is there. */
    public static final int PRESENT = 1;

    /** A column's flag in the table: stamps may press it. */
    public static final int PRESSABLE = 2;

    /** The flag in a layer's flags that lets stamps press a column. */
    private static final int LAYER_PRESSABLE = 1;

    /** Receives a column's surfaces, see {@link #fill}. */
    @FunctionalInterface
    public interface ColumnSink {
        /**
         * One surface in a column.
         *
         * @param x The world column along x.
         * @param z The world column along z.
         * @param slot Which of the column's surfaces, highest first, up to {@link
         *     DeformMath#SLOTS}.
         * @param top Its top, in meters.
         * @param bottom Its bottom, in meters.
         * @param refill How fast it fills back in, in meters a second.
         * @param flags {@link #PRESENT}, and {@link #PRESSABLE} if stamps may press it.
         * @param material Its material index.
         */
        @SuppressWarnings("java:S107") // One surface's fields, handed over without an object
        void surface(
                int x,
                int z,
                int slot,
                float top,
                float bottom,
                float refill,
                int flags,
                int material);
    }

    /**
     * A column's surfaces as they are gathered, highest first: each one's top, bottom, refill rate,
     * flags and material.
     *
     * @param tops The tops, in meters.
     * @param bottoms The bottoms.
     * @param rates The refill rates.
     * @param flags The flags.
     * @param materials The material indices.
     */
    private record Slots(
            float @NonNull [] tops,
            float @NonNull [] bottoms,
            float @NonNull [] rates,
            int @NonNull [] flags,
            int @NonNull [] materials) {}

    /**
     * A column whose surface changed height when its section's layer was replaced, so the drawn top
     * can ease from the old height to the new, see {@link DeformationField}. A surface new to the
     * column rises from its bottom.
     *
     * @param x The world column along x.
     * @param z The world column along z.
     * @param bottom Its bottom, in meters, the same before and after.
     * @param oldTop Its top before, in meters.
     * @param newTop Its top now.
     * @param material Its material index.
     */
    public record Change(int x, int z, float bottom, float oldTop, float newTop, int material) {}

    /**
     * A section's layer.
     *
     * @param owner Its owner's key.
     * @param x Its origin's world column along x.
     * @param y Its origin's height, in meters.
     * @param z Its origin's world column along z.
     * @param columns The layer.
     */
    private record Entry(
            @NonNull String owner, int x, double y, int z, @NonNull SurfaceColumns columns) {}

    /** Guards everything here. */
    private final ReentrantLock lock = new ReentrantLock();

    /** Each section's layer, by section id. */
    private final Map<Long, Entry> byId = new HashMap<>();

    /** The layers standing over each run of 16 columns along x and z, by {@link #chunkKey}. */
    private final Map<Long, List<Entry>> byChunk = new HashMap<>();

    /** How fast each material fills back in, by material index, in meters a second. */
    private final Map<Integer, Float> refillRates = new HashMap<>();

    /** How long each material's tops take to ease to a new height, by material index, seconds. */
    private final Map<Integer, Float> blendTimes = new HashMap<>();

    /** Columns whose height changed since {@link #drainChanges} last took them. */
    private final List<Change> changes = new ArrayList<>();

    /** Counts every change, so the table is built again only when something changed. */
    private long version;

    /**
     * Set or replace a section's layer, or forget it with null. The version only counts up if that
     * changes something: sections are baked again for changes to blocks under the same layer.
     *
     * @param id The section.
     * @param owner Its owner's key.
     * @param origin Its origin, in the world.
     * @param columns Its layer, or null for none.
     */
    public void put(
            long id, @NonNull String owner, @NonNull Vector3dc origin, SurfaceColumns columns) {
        lock.lock();
        try {
            final Entry entry =
                    columns == null
                            ? null
                            : new Entry(
                                    owner,
                                    (int) Math.floor(origin.x()),
                                    origin.y(),
                                    (int) Math.floor(origin.z()),
                                    columns);
            if (isSame(byId.get(id), entry)) {
                return;
            }
            final Entry old = removeLocked(id);
            if (entry != null) {
                byId.put(id, entry);
                for (long key : chunks(entry)) {
                    byChunk.computeIfAbsent(key, k -> new ArrayList<>()).add(entry);
                }
                if (old != null) {
                    addChanges(old, entry);
                }
            }
            ++version;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Whether two layers are the same in everything.
     *
     * @param a One, or null for none.
     * @param b The other, or null for none.
     * @return True if they are.
     */
    private static boolean isSame(Entry a, Entry b) {
        if (a == null || b == null) {
            return a == b;
        }
        final SurfaceColumns one = a.columns();
        final SurfaceColumns other = b.columns();
        return a.owner().equals(b.owner())
                && a.x() == b.x()
                && a.y() == b.y()
                && a.z() == b.z()
                && one.stepsPerMeter() == other.stepsPerMeter()
                && Arrays.equals(one.tops(), other.tops())
                && Arrays.equals(one.depths(), other.depths())
                && Arrays.equals(one.materials(), other.materials())
                && Arrays.equals(one.refillRates(), other.refillRates())
                && Arrays.equals(one.flags(), other.flags());
    }

    /**
     * Forget a section's layer.
     *
     * @param id The section.
     */
    public void remove(long id) {
        lock.lock();
        try {
            if (removeLocked(id) != null) {
                ++version;
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * Forget every layer a plugin owns.
     *
     * @param owner The plugin's key.
     */
    public void removeOwner(@NonNull String owner) {
        lock.lock();
        try {
            final List<Long> ids = new ArrayList<>();
            byId.forEach(
                    (id, entry) -> {
                        if (entry.owner().equals(owner)) {
                            ids.add(id);
                        }
                    });
            for (long id : ids) {
                removeLocked(id);
            }
            if (!ids.isEmpty()) {
                ++version;
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * Set how fast a material fills back in once pressed.
     *
     * @param material The material's index.
     * @param metersPerSecond The rate.
     */
    public void setRefillRate(int material, float metersPerSecond) {
        lock.lock();
        try {
            refillRates.put(material, Math.max(0, metersPerSecond));
            ++version;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Set how long a material's tops take to ease to a new height, as when snow builds up a step.
     * Zero, as for materials never given one, changes them at once.
     *
     * @param material The material's index.
     * @param seconds How long.
     */
    public void setBlendTime(int material, float seconds) {
        lock.lock();
        try {
            blendTimes.put(material, Math.max(0, seconds));
        } finally {
            lock.unlock();
        }
    }

    /**
     * How long a material's tops take to ease to a new height.
     *
     * @param material The material's index.
     * @return The time, in seconds, 0 for at once.
     */
    public float blendTime(int material) {
        lock.lock();
        try {
            return blendTimes.getOrDefault(material, 0f);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Take the columns whose height changed since last asked.
     *
     * @param into Where they go, added to the end.
     */
    public void drainChanges(@NonNull List<Change> into) {
        lock.lock();
        try {
            if (!changes.isEmpty()) {
                into.addAll(changes);
                changes.clear();
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * Which version the layers are at, which every change counts up.
     *
     * @return The version.
     */
    public long version() {
        lock.lock();
        try {
            return version;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Hand over the surfaces of a rectangle of world columns, highest first in each, up to {@link
     * DeformMath#SLOTS} a column.
     *
     * @param x0 The first column along x.
     * @param z0 The first column along z.
     * @param width How many columns along x.
     * @param depth How many columns along z.
     * @param sink What takes them.
     */
    public void fill(int x0, int z0, int width, int depth, @NonNull ColumnSink sink) {
        final float[] tops = new float[DeformMath.SLOTS];
        final float[] bottoms = new float[DeformMath.SLOTS];
        final float[] rates = new float[DeformMath.SLOTS];
        final int[] flags = new int[DeformMath.SLOTS];
        final int[] materials = new int[DeformMath.SLOTS];
        final Slots slots = new Slots(tops, bottoms, rates, flags, materials);
        lock.lock();
        try {
            for (int z = z0; z < z0 + depth; ++z) {
                for (int x = x0; x < x0 + width; ++x) {
                    final List<Entry> entries = byChunk.get(chunkKey(x >> 4, z >> 4));
                    if (entries == null) {
                        continue;
                    }
                    int count = 0;
                    for (Entry entry : entries) {
                        final int localX = x - entry.x();
                        final int localZ = z - entry.z();
                        if (localX < 0
                                || localZ < 0
                                || localX >= SurfaceColumns.SECTION
                                || localZ >= SurfaceColumns.SECTION) {
                            continue;
                        }
                        final SurfaceColumns columns = entry.columns();
                        final int column = SurfaceColumns.index(localX, localZ);
                        final short top = columns.tops()[column];
                        if (top == SurfaceColumns.NONE) {
                            continue;
                        }
                        final float topMeters = meters(entry, top);
                        final float bottomMeters = meters(entry, top - columns.depths()[column]);
                        float rate =
                                columns.refillRates() == null
                                        ? Float.NaN
                                        : columns.refillRates()[column];
                        if (Float.isNaN(rate)) {
                            rate = refillRates.getOrDefault(columns.materials()[column], 0f);
                        }
                        final boolean pressable =
                                columns.flags() == null
                                        || (columns.flags()[column] & LAYER_PRESSABLE) != 0;
                        count =
                                insert(
                                        slots,
                                        count,
                                        topMeters,
                                        bottomMeters,
                                        rate,
                                        PRESENT | (pressable ? PRESSABLE : 0),
                                        columns.materials()[column]);
                    }
                    for (int slot = 0; slot < count; ++slot) {
                        sink.surface(
                                x,
                                z,
                                slot,
                                tops[slot],
                                bottoms[slot],
                                rates[slot],
                                flags[slot],
                                materials[slot]);
                    }
                }
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * Put a surface into a column's list, highest first, dropping the lowest past {@link
     * DeformMath#SLOTS}.
     *
     * @param slots The column's surfaces so far.
     * @param count How many so far.
     * @param top This one's top.
     * @param bottom Its bottom.
     * @param rate Its refill rate.
     * @param flag Its flags.
     * @param material Its material index.
     * @return How many now.
     */
    private static int insert(
            @NonNull Slots slots,
            int count,
            float top,
            float bottom,
            float rate,
            int flag,
            int material) {
        final float[] tops = slots.tops();
        final float[] bottoms = slots.bottoms();
        final float[] rates = slots.rates();
        final int[] flags = slots.flags();
        final int[] materials = slots.materials();
        int at = 0;
        while (at < count && tops[at] >= top) {
            ++at;
        }
        if (at >= DeformMath.SLOTS) {
            return count;
        }
        final int moved = Math.min(count, DeformMath.SLOTS - 1) - at;
        if (moved > 0) {
            System.arraycopy(tops, at, tops, at + 1, moved);
            System.arraycopy(bottoms, at, bottoms, at + 1, moved);
            System.arraycopy(rates, at, rates, at + 1, moved);
            System.arraycopy(flags, at, flags, at + 1, moved);
            System.arraycopy(materials, at, materials, at + 1, moved);
        }
        tops[at] = top;
        bottoms[at] = bottom;
        rates[at] = rate;
        flags[at] = flag;
        materials[at] = material;
        return Math.min(count + 1, DeformMath.SLOTS);
    }

    /**
     * A height in a section's layer in world meters, the same way for every use, so a column's
     * bottom matches from one layer to the next.
     *
     * @param entry The section's layer.
     * @param steps The height, in the layer's steps from the section's origin.
     * @return The height, in meters.
     */
    private static float meters(@NonNull Entry entry, int steps) {
        return (float) (entry.y() + steps / entry.columns().stepsPerMeter());
    }

    /**
     * Note the columns whose surface changed height from a section's old layer to its new one: the
     * same bottom with another top, or a surface where there was none, which rises from its bottom.
     * A surface standing on something new, or gone, changes at once. Under the lock.
     *
     * @param old The old layer.
     * @param now The new one.
     */
    private void addChanges(@NonNull Entry old, @NonNull Entry now) {
        if (old.x() != now.x() || old.y() != now.y() || old.z() != now.z()) {
            return;
        }
        final SurfaceColumns before = old.columns();
        final SurfaceColumns after = now.columns();
        for (int z = 0; z < SurfaceColumns.SECTION; ++z) {
            for (int x = 0; x < SurfaceColumns.SECTION; ++x) {
                final int column = SurfaceColumns.index(x, z);
                final short top = after.tops()[column];
                if (top == SurfaceColumns.NONE) {
                    continue;
                }
                final float newTop = meters(now, top);
                final float bottom = meters(now, top - after.depths()[column]);
                final short oldSteps = before.tops()[column];
                float oldTop = bottom;
                if (oldSteps != SurfaceColumns.NONE) {
                    oldTop = meters(old, oldSteps);
                    if (meters(old, oldSteps - before.depths()[column]) != bottom) {
                        continue;
                    }
                }
                if (oldTop != newTop) {
                    changes.add(
                            new Change(
                                    now.x() + x,
                                    now.z() + z,
                                    bottom,
                                    oldTop,
                                    newTop,
                                    after.materials()[column]));
                }
            }
        }
    }

    /**
     * Forget a section's layer, under the lock.
     *
     * @param id The section.
     * @return Its layer, or null if it had none.
     */
    private Entry removeLocked(long id) {
        final Entry old = byId.remove(id);
        if (old == null) {
            return null;
        }
        for (long key : chunks(old)) {
            final List<Entry> entries = byChunk.get(key);
            if (entries != null) {
                entries.remove(old);
                if (entries.isEmpty()) {
                    byChunk.remove(key);
                }
            }
        }
        return old;
    }

    /**
     * The runs of 16 columns a layer covers: one, or up to four if its origin isn't on a multiple
     * of 16.
     *
     * @param entry The layer.
     * @return Their keys.
     */
    private static long[] chunks(@NonNull Entry entry) {
        final int x0 = entry.x() >> 4;
        final int z0 = entry.z() >> 4;
        final int x1 = (entry.x() + SurfaceColumns.SECTION - 1) >> 4;
        final int z1 = (entry.z() + SurfaceColumns.SECTION - 1) >> 4;
        final long[] keys = new long[(x1 - x0 + 1) * (z1 - z0 + 1)];
        int i = 0;
        for (int z = z0; z <= z1; ++z) {
            for (int x = x0; x <= x1; ++x) {
                keys[i++] = chunkKey(x, z);
            }
        }
        return keys;
    }

    /**
     * A run of 16 columns' key.
     *
     * @param x The run along x.
     * @param z The run along z.
     * @return The key.
     */
    private static long chunkKey(int x, int z) {
        return ((long) x << Integer.SIZE) ^ (z & 0xFFFF_FFFFL);
    }
}
