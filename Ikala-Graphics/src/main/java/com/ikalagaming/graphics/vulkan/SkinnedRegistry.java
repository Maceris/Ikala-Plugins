package com.ikalagaming.graphics.vulkan;

import com.ikalagaming.graphics.SkinnedDecal;
import com.ikalagaming.graphics.SkinnedInstanceHandle;
import com.ikalagaming.graphics.SkinnedPart;
import com.ikalagaming.graphics.Skins;
import com.ikalagaming.graphics.scene.SlotMap;

import lombok.NonNull;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * The skinned instances in the scene: who owns each, where it is, what it draws, and its latest
 * pose. Plugins change them from any thread; the render thread reads them all each frame through
 * {@link #read(Consumer)}, under the same lock.
 *
 * @author Ches Burks
 */
public final class SkinnedRegistry {
    /** The most bones one instance can have. */
    public static final int MAX_BONES = 1024;

    /** Floats per bone in a palette: one column-major 4x4 matrix. */
    public static final int MATRIX_FLOATS = 16;

    /**
     * A packed tint color left unset, so each part shows its fallback: white with no alpha, which a
     * set color never has.
     */
    public static final int UNSET = 0x00FF_FFFF;

    /** One instance's state. */
    public static final class Entry {
        /** The plugin that placed it. */
        String owner;

        /** How many bones its palette holds. */
        int boneCount;

        /** Its world position. */
        final Vector3d position = new Vector3d();

        /** Its rotation. */
        final Quaternionf rotation = new Quaternionf();

        /** Its uniform scale. */
        float scale = 1;

        /** What it draws. */
        List<SkinnedPart> parts = List.of();

        /** Its latest skinning matrices, or null before the first pose. */
        float[] palette;

        /** The minimum corner of its posed bounds, in model space. */
        final Vector3f boundsMin = new Vector3f();

        /** The maximum corner of its posed bounds, in model space. */
        final Vector3f boundsMax = new Vector3f();

        /** Which mask regions are hidden, one bit per region. */
        long hiddenRegions;

        /** Whether it casts shadows. */
        boolean castsShadows = true;

        /** Its tint colors, packed sRGB with red in the low byte, unset until set. */
        final int[] tints = unset();

        /** Its decal, or null for none. */
        SkinnedDecal decal;

        /**
         * How far its bounds' center was from the camera when last packed, in meters; NaN until it
         * is packed.
         */
        float viewDistance = Float.NaN;

        /** Whether the camera could see it when last packed. */
        boolean seen;

        /** Half its posed bounds' diagonal, in meters, when last packed. */
        float viewRadius;

        /**
         * The palette as last packed, for last frame's pose in motion vectors; null until packed.
         * Render thread, while the registry is read.
         */
        float[] packedPalette;

        /** Its world position as last packed. */
        final Vector3d packedPosition = new Vector3d();

        /** Its rotation as last packed. */
        final Quaternionf packedRotation = new Quaternionf();

        /** Its scale as last packed. */
        float packedScale = 1;

        /** Which of its packer's rounds last packed it, see {@code SkinnedPacker}. */
        long packedRound = -1;

        /**
         * Its world position.
         *
         * @return The position, which must not be changed.
         */
        public Vector3dc position() {
            return position;
        }

        /**
         * Its rotation.
         *
         * @return The rotation, which must not be changed.
         */
        public Quaternionfc rotation() {
            return rotation;
        }

        /**
         * Its uniform scale.
         *
         * @return The scale.
         */
        public float scale() {
            return scale;
        }

        /**
         * What it draws.
         *
         * @return The parts.
         */
        public List<SkinnedPart> parts() {
            return parts;
        }

        /**
         * How many bones its palette holds.
         *
         * @return The bone count.
         */
        public int boneCount() {
            return boneCount;
        }

        /**
         * Its latest skinning matrices.
         *
         * @return The palette, {@value #MATRIX_FLOATS} floats per bone, which must not be changed.
         */
        public float[] palette() {
            return palette;
        }

        /**
         * The minimum corner of its posed bounds, in model space.
         *
         * @return The corner, which must not be changed.
         */
        public Vector3fc boundsMin() {
            return boundsMin;
        }

        /**
         * The maximum corner of its posed bounds, in model space.
         *
         * @return The corner, which must not be changed.
         */
        public Vector3fc boundsMax() {
            return boundsMax;
        }

        /**
         * Which mask regions are hidden.
         *
         * @return One bit per region.
         */
        public long hiddenRegions() {
            return hiddenRegions;
        }

        /**
         * Whether it casts shadows.
         *
         * @return True if it does.
         */
        public boolean castsShadows() {
            return castsShadows;
        }
    }

    /** Guards everything here. */
    private final ReentrantLock lock = new ReentrantLock();

    /** Instances by slot. */
    private final SlotMap<Entry> slots = new SlotMap<>();

    /** The drawable instances handed to {@link #read(Consumer)}, kept to avoid allocating. */
    private final List<Entry> drawable = new ArrayList<>();

    /**
     * Place an instance with nothing to draw and no pose yet.
     *
     * @param owner The plugin placing it.
     * @param boneCount How many bones its palette holds.
     * @param position Its world position.
     * @param rotation Its rotation.
     * @param scale Its uniform scale.
     * @return The handle.
     * @throws IllegalArgumentException If the bone count is out of range.
     */
    public SkinnedInstanceHandle place(
            @NonNull String owner,
            int boneCount,
            @NonNull Vector3dc position,
            @NonNull Quaternionfc rotation,
            float scale) {
        if (boneCount < 1 || boneCount > MAX_BONES) {
            throw new IllegalArgumentException(
                    "An instance has 1 to " + MAX_BONES + " bones, not " + boneCount);
        }
        lock.lock();
        try {
            Entry entry = new Entry();
            entry.owner = owner;
            entry.boneCount = boneCount;
            entry.position.set(position);
            entry.rotation.set(rotation);
            entry.scale = scale;
            final int slot = slots.add(entry);
            return new SkinnedInstanceHandle(slot, slots.generation(slot));
        } finally {
            lock.unlock();
        }
    }

    /**
     * Find a live instance that an owner may change.
     *
     * @param owner The plugin changing it.
     * @param handle The handle.
     * @return The entry, or null if the handle is null, stale or someone else's.
     */
    private Entry find(String owner, SkinnedInstanceHandle handle) {
        if (handle == null) {
            return null;
        }
        Entry entry = slots.get(handle.slot(), handle.generation());
        if (entry == null) {
            return null;
        }
        return owner == null || owner.equals(entry.owner) ? entry : null;
    }

    /**
     * The owner of an instance.
     *
     * @param handle The handle.
     * @return The owner, or null if the handle is null or stale.
     */
    public String ownerOf(SkinnedInstanceHandle handle) {
        lock.lock();
        try {
            Entry entry = find(null, handle);
            return entry == null ? null : entry.owner;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Whether a handle refers to a live instance.
     *
     * @param handle The handle.
     * @return False if it is null or stale.
     */
    public boolean isValid(SkinnedInstanceHandle handle) {
        return ownerOf(handle) != null;
    }

    /**
     * How far an instance was from the camera the last time it was packed.
     *
     * @param owner The plugin asking.
     * @param handle The handle.
     * @return The distance from the camera to its bounds' center in meters, NaN if it hasn't been
     *     packed or the handle is null, stale or someone else's.
     */
    public float viewDistance(@NonNull String owner, SkinnedInstanceHandle handle) {
        lock.lock();
        try {
            Entry entry = find(owner, handle);
            return entry == null ? Float.NaN : entry.viewDistance;
        } finally {
            lock.unlock();
        }
    }

    /**
     * How much of the view an instance took up the last time it was packed.
     *
     * @param owner The plugin asking.
     * @param handle The handle.
     * @param projectionScale The projection's y scale, one over the tangent of half the vertical
     *     field of view.
     * @return The share of the view's height its bounds' sphere spans, NaN if it hasn't been packed
     *     or the handle is null, stale or someone else's.
     */
    public float screenSize(
            @NonNull String owner, SkinnedInstanceHandle handle, float projectionScale) {
        lock.lock();
        try {
            Entry entry = find(owner, handle);
            if (entry == null || Float.isNaN(entry.viewDistance)) {
                return Float.NaN;
            }
            // A camera inside its bounds sees it fill the view
            return entry.viewDistance <= entry.viewRadius
                    ? 1
                    : entry.viewRadius * projectionScale / entry.viewDistance;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Whether the camera could see an instance the last time it was packed.
     *
     * @param owner The plugin asking.
     * @param handle The handle.
     * @return False if it was outside the view, hasn't been packed, or the handle is null, stale or
     *     someone else's.
     */
    public boolean isSeen(@NonNull String owner, SkinnedInstanceHandle handle) {
        lock.lock();
        try {
            Entry entry = find(owner, handle);
            return entry != null && entry.seen;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Change what an instance draws.
     *
     * @param owner The plugin changing it.
     * @param handle The handle.
     * @param parts The parts, each needing no more bones than the instance has.
     * @return False if the handle is null, stale or someone else's.
     * @throws IllegalArgumentException If a part needs more bones than the instance has.
     */
    public boolean setParts(
            @NonNull String owner, SkinnedInstanceHandle handle, @NonNull List<SkinnedPart> parts) {
        lock.lock();
        try {
            Entry entry = find(owner, handle);
            if (entry == null) {
                return false;
            }
            for (SkinnedPart part : parts) {
                if (part.mesh().jointCount() > entry.boneCount) {
                    throw new IllegalArgumentException(
                            "A part needs "
                                    + part.mesh().jointCount()
                                    + " bones, but the instance"
                                    + " has "
                                    + entry.boneCount);
                }
            }
            entry.parts = List.copyOf(parts);
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Change an instance's pose: its skinning matrices and the bounds they put it in.
     *
     * @param owner The plugin changing it.
     * @param handle The handle.
     * @param palette The skinning matrices, column major, {@value #MATRIX_FLOATS} floats per bone.
     * @param offset Where in the palette the instance's first bone starts.
     * @param boundsMin The minimum corner of the posed bounds, in model space.
     * @param boundsMax The maximum corner of the posed bounds, in model space.
     * @return False if the handle is null, stale or someone else's.
     * @throws IllegalArgumentException If the palette is too short or the bounds aren't finite.
     */
    public boolean setPose(
            @NonNull String owner,
            SkinnedInstanceHandle handle,
            float @NonNull [] palette,
            int offset,
            @NonNull Vector3fc boundsMin,
            @NonNull Vector3fc boundsMax) {
        if (!boundsMin.isFinite() || !boundsMax.isFinite()) {
            throw new IllegalArgumentException("The bounds must be finite");
        }
        lock.lock();
        try {
            Entry entry = find(owner, handle);
            if (entry == null) {
                return false;
            }
            final int floats = entry.boneCount * MATRIX_FLOATS;
            if (offset < 0 || palette.length - offset < floats) {
                throw new IllegalArgumentException(
                        "The palette needs " + floats + " floats from " + offset);
            }
            if (entry.palette == null) {
                entry.palette = new float[floats];
            }
            System.arraycopy(palette, offset, entry.palette, 0, floats);
            entry.boundsMin.set(boundsMin).min(boundsMax);
            entry.boundsMax.set(boundsMax).max(boundsMin);
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Change some of an instance's transform.
     *
     * @param owner The plugin changing it.
     * @param handle The handle.
     * @param position The new world position, or null to keep it.
     * @param rotation The new rotation, or null to keep it.
     * @param scale The new uniform scale, or NaN to keep it.
     * @return False if the handle is null, stale or someone else's.
     */
    public boolean transform(
            @NonNull String owner,
            SkinnedInstanceHandle handle,
            Vector3dc position,
            Quaternionfc rotation,
            float scale) {
        lock.lock();
        try {
            Entry entry = find(owner, handle);
            if (entry == null) {
                return false;
            }
            if (position != null) {
                entry.position.set(position);
            }
            if (rotation != null) {
                entry.rotation.set(rotation);
            }
            if (!Float.isNaN(scale)) {
                entry.scale = scale;
            }
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Change which mask regions of an instance are hidden.
     *
     * @param owner The plugin changing it.
     * @param handle The handle.
     * @param regions One bit per region, set to hide it.
     * @return False if the handle is null, stale or someone else's.
     */
    public boolean setHiddenRegions(
            @NonNull String owner, SkinnedInstanceHandle handle, long regions) {
        lock.lock();
        try {
            Entry entry = find(owner, handle);
            if (entry == null) {
                return false;
            }
            entry.hiddenRegions = regions;
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Change an instance's tint colors.
     *
     * @param owner The plugin changing it.
     * @param handle The handle.
     * @param tints Up to {@value Skins#TINT_SLOTS} colors, packed sRGB with red in the low byte;
     *     {@link #UNSET} for a slot left unset, as are slots past the end.
     * @return False if the handle is null, stale or someone else's.
     */
    public boolean setTints(
            @NonNull String owner, SkinnedInstanceHandle handle, int @NonNull [] tints) {
        lock.lock();
        try {
            Entry entry = find(owner, handle);
            if (entry == null) {
                return false;
            }
            for (int t = 0; t < Skins.TINT_SLOTS; ++t) {
                entry.tints[t] = t < tints.length ? tints[t] : UNSET;
            }
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Tint colors all left unset.
     *
     * @return {@link #UNSET} in every slot.
     */
    private static int[] unset() {
        int[] tints = new int[Skins.TINT_SLOTS];
        Arrays.fill(tints, UNSET);
        return tints;
    }

    /**
     * Change an instance's decal.
     *
     * @param owner The plugin changing it.
     * @param handle The handle.
     * @param decal The decal, or null for none.
     * @return False if the handle is null, stale or someone else's.
     */
    public boolean setDecal(
            @NonNull String owner, SkinnedInstanceHandle handle, SkinnedDecal decal) {
        lock.lock();
        try {
            Entry entry = find(owner, handle);
            if (entry == null) {
                return false;
            }
            entry.decal = decal;
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Change whether an instance casts shadows.
     *
     * @param owner The plugin changing it.
     * @param handle The handle.
     * @param casts Whether it casts shadows.
     * @return False if the handle is null, stale or someone else's.
     */
    public boolean setCastsShadows(
            @NonNull String owner, SkinnedInstanceHandle handle, boolean casts) {
        lock.lock();
        try {
            Entry entry = find(owner, handle);
            if (entry == null) {
                return false;
            }
            entry.castsShadows = casts;
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Remove an instance.
     *
     * @param owner The plugin removing it.
     * @param handle The handle.
     * @return False if the handle is null, stale or someone else's.
     */
    public boolean remove(@NonNull String owner, SkinnedInstanceHandle handle) {
        lock.lock();
        try {
            Entry entry = find(owner, handle);
            if (entry == null) {
                return false;
            }
            slots.free(handle.slot());
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Remove every instance a plugin placed.
     *
     * @param owner The plugin.
     * @return How many were removed.
     */
    public int removeAllOwnedBy(@NonNull String owner) {
        lock.lock();
        try {
            int removed = 0;
            for (int slot = 0; slot < slots.slots(); ++slot) {
                Entry entry = slots.get(slot);
                if (entry != null && owner.equals(entry.owner)) {
                    slots.free(slot);
                    ++removed;
                }
            }
            return removed;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Whether there are no instances at all, so a frame can skip packing.
     *
     * @return True if none are placed.
     */
    public boolean isEmpty() {
        lock.lock();
        try {
            return slots.size() == 0;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Read every instance that can be drawn: posed, with something to draw. The lock is held while
     * the reader runs, so nothing changes under it; keep it short.
     *
     * @param reader Given the drawable instances, in slot order. The list is only valid during the
     *     call.
     */
    public void read(@NonNull Consumer<List<Entry>> reader) {
        lock.lock();
        try {
            drawable.clear();
            for (int slot = 0; slot < slots.slots(); ++slot) {
                final Entry entry = slots.get(slot);
                if (entry != null && entry.palette != null && !entry.parts.isEmpty()) {
                    drawable.add(entry);
                }
            }
            reader.accept(drawable);
        } finally {
            drawable.clear();
            lock.unlock();
        }
    }
}
