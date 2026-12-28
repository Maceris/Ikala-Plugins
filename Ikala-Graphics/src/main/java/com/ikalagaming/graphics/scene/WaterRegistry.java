package com.ikalagaming.graphics.scene;

import com.ikalagaming.graphics.WaterHandle;

import lombok.NonNull;
import org.joml.Vector3dc;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import javax.annotation.Nullable;

/**
 * The scene's water tiles, which plugins place through {@link com.ikalagaming.graphics.Water}, each
 * owned by a plugin's owner key. Every change bumps a version, so the renderer rebuilds the
 * surfaces only when something changed. Thread safe.
 */
public class WaterRegistry {

    /** The most tiles the scene holds. */
    public static final int MAX_TILES = 4096;

    /** The most disturbances waiting at once; past it the oldest are dropped. */
    public static final int MAX_WAITING_DISTURBANCES = 1024;

    /**
     * Something that set water rippling, waiting for the wave grid to take it in.
     *
     * @param position Where, in the world.
     * @param radius How far around it, in meters.
     * @param strength How high its ripples start, in meters.
     */
    public record Disturbance(@NonNull Vector3dc position, float radius, float strength) {}

    /** The disturbances waiting, oldest first. */
    private final Deque<Disturbance> disturbances = new ArrayDeque<>();

    /** The most wave paints waiting at once; past it new ones are dropped. */
    public static final int MAX_WAITING_PAINTS = 1024;

    /**
     * A patch of water whose wind waves are set by hand for a frame, as the water surface wavelets
     * paper's amplitude painting does: waves leave it the way it points.
     *
     * @param position Where, in the world.
     * @param radius How far around it, in meters; it fades out toward the edge.
     * @param direction The way its waves go, in radians from +x toward +z.
     * @param strength How tall they are, as a share of the wind's waves in the wind's own
     *     direction.
     */
    public record WavePaint(
            @NonNull Vector3dc position, float radius, float direction, float strength) {}

    /** This frame's wave paints. */
    private final List<WavePaint> paints = new ArrayList<>();

    /** Guards everything below. */
    private final ReentrantLock lock = new ReentrantLock();

    /** The tiles by slot. */
    private final OwnedSlots<WaterTile> tiles = new OwnedSlots<>();

    /** The particles the water throws up, and who set them, null for the water's own. */
    private WaterEffects effects = WaterEffects.DEFAULT;

    private @Nullable String effectsOwner;

    /** Bumped on every change. */
    private long version;

    /**
     * Place a tile.
     *
     * @param owner Who owns it.
     * @param tile The tile.
     * @return Its handle, or null if the scene already holds {@link #MAX_TILES}.
     */
    public @Nullable WaterHandle add(@NonNull String owner, @NonNull WaterTile tile) {
        lock.lock();
        try {
            if (tiles.size() >= MAX_TILES) {
                return null;
            }
            final int slot = tiles.add(owner, tile);
            ++version;
            return new WaterHandle(slot, tiles.generation(slot));
        } finally {
            lock.unlock();
        }
    }

    /**
     * Change a tile its owner placed.
     *
     * @param owner Who asks.
     * @param handle The tile's handle.
     * @param tile What it is now.
     * @return Whether it was changed: false for a stale handle or another owner's tile.
     */
    public boolean update(
            @NonNull String owner, @Nullable WaterHandle handle, @NonNull WaterTile tile) {
        lock.lock();
        try {
            if (!tiles.replace(owner, handle, tile)) {
                return false;
            }
            ++version;
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Remove a tile its owner placed.
     *
     * @param owner Who asks.
     * @param handle The tile's handle.
     * @return Whether it was removed.
     */
    public boolean remove(@NonNull String owner, @Nullable WaterHandle handle) {
        lock.lock();
        try {
            if (tiles.remove(owner, handle) == null) {
                return false;
            }
            ++version;
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Remove every tile an owner placed, as when its plugin unloads.
     *
     * @param owner The owner.
     * @return How many were removed.
     */
    public int removeAllOwnedBy(@NonNull String owner) {
        lock.lock();
        try {
            if (owner.equals(effectsOwner)) {
                effects = WaterEffects.DEFAULT;
                effectsOwner = null;
            }
            final int removed = tiles.removeAllOwnedBy(owner);
            version += removed;
            return removed;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Whether a handle still refers to a tile.
     *
     * @param handle The handle.
     * @return False for null or stale handles.
     */
    public boolean isValid(@Nullable WaterHandle handle) {
        lock.lock();
        try {
            return tiles.get(handle) != null;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Who owns a tile.
     *
     * @param handle The tile's handle.
     * @return The owner, or null for a stale handle.
     */
    public @Nullable String ownerOf(@Nullable WaterHandle handle) {
        lock.lock();
        try {
            return tiles.ownerOf(handle);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Copy out every tile, if anything changed since a version.
     *
     * @param since The version last copied, or -1 for none.
     * @param into Filled with the tiles, if they changed; left as it is otherwise.
     * @return The version now; equal to since when nothing changed.
     */
    public long snapshotIfChanged(long since, @NonNull List<WaterTile> into) {
        lock.lock();
        try {
            if (version == since) {
                return version;
            }
            into.clear();
            for (int slot = 0; slot < tiles.slots(); ++slot) {
                final WaterTile tile = tiles.get(slot);
                if (tile != null) {
                    into.add(tile);
                }
            }
            return version;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Set the water rippling somewhere; it shows from the next frame, on water near the camera.
     *
     * @param disturbance What disturbed it.
     */
    public void disturb(@NonNull Disturbance disturbance) {
        lock.lock();
        try {
            if (disturbances.size() >= MAX_WAITING_DISTURBANCES) {
                disturbances.removeFirst();
            }
            disturbances.addLast(disturbance);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Set the wind waves over a patch for the next frame.
     *
     * @param paint The patch.
     */
    public void paint(@NonNull WavePaint paint) {
        lock.lock();
        try {
            if (paints.size() < MAX_WAITING_PAINTS) {
                paints.add(paint);
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * Take the waiting wave paints, up to a count, dropping the rest: they last one frame.
     *
     * @param most The most to take.
     * @param into Filled with them.
     */
    public void takePaints(int most, @NonNull List<WavePaint> into) {
        into.clear();
        lock.lock();
        try {
            // One at a time, as addAll makes an array
            final int count = Math.min(most, paints.size());
            for (int i = 0; i < count; ++i) {
                into.add(paints.get(i));
            }
            paints.clear();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Take the waiting disturbances, up to a count, oldest first.
     *
     * @param most The most to take.
     * @param into Filled with them.
     */
    public void takeDisturbances(int most, @NonNull List<Disturbance> into) {
        into.clear();
        lock.lock();
        try {
            while (into.size() < most && !disturbances.isEmpty()) {
                into.add(disturbances.removeFirst());
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * Set the particles the water throws up, for the whole scene, until the owner sets others or
     * goes, when the water's own come back.
     *
     * @param owner Who sets them.
     * @param effectsNow The effects, or null for the water's own.
     */
    public void setEffects(@NonNull String owner, @Nullable WaterEffects effectsNow) {
        lock.lock();
        try {
            effects = effectsNow == null ? WaterEffects.DEFAULT : effectsNow;
            effectsOwner = effectsNow == null ? null : owner;
        } finally {
            lock.unlock();
        }
    }

    /**
     * The particles the water throws up.
     *
     * @return The effects.
     */
    public WaterEffects getEffects() {
        lock.lock();
        try {
            return effects;
        } finally {
            lock.unlock();
        }
    }

    /**
     * How many tiles there are.
     *
     * @return The count.
     */
    public int getCount() {
        lock.lock();
        try {
            return tiles.size();
        } finally {
            lock.unlock();
        }
    }
}
