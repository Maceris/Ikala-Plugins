package com.ikalagaming.graphics.scene;

import com.ikalagaming.graphics.MediumHandle;

import lombok.NonNull;

import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import javax.annotation.Nullable;

/**
 * The scene's medium volumes, each owned by a plugin. Plugins change them from any thread through
 * {@link com.ikalagaming.graphics.Media}, and the render thread takes a copy each frame, so every
 * method holds {@link #lock}.
 */
public class MediumRegistry {

    /** The most medium volumes the scene holds. */
    public static final int MAX_VOLUMES = 256;

    /** Guards everything here. */
    private final ReentrantLock lock = new ReentrantLock();

    /** The volumes by slot. */
    private final OwnedSlots<MediumVolume> volumes = new OwnedSlots<>();

    /**
     * Add a volume.
     *
     * @param owner The owning context's key.
     * @param volume The volume.
     * @return Its handle, or null if the scene holds {@link #MAX_VOLUMES} already.
     */
    public @Nullable MediumHandle add(@NonNull String owner, @NonNull MediumVolume volume) {
        lock.lock();
        try {
            if (volumes.size() >= MAX_VOLUMES) {
                return null;
            }
            final int slot = volumes.add(owner, volume);
            return new MediumHandle(slot, volumes.generation(slot));
        } finally {
            lock.unlock();
        }
    }

    /**
     * Replace a volume the owner placed.
     *
     * @param owner The owning context's key.
     * @param handle The volume's handle.
     * @param volume What it is now.
     * @return False if the handle is stale or another owner's.
     */
    public boolean update(
            @NonNull String owner, @Nullable MediumHandle handle, @NonNull MediumVolume volume) {
        lock.lock();
        try {
            return volumes.replace(owner, handle, volume);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Remove a volume the owner placed.
     *
     * @param owner The owning context's key.
     * @param handle The volume's handle.
     * @return False if the handle is stale or another owner's.
     */
    public boolean remove(@NonNull String owner, @Nullable MediumHandle handle) {
        lock.lock();
        try {
            return volumes.remove(owner, handle) != null;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Remove every volume an owner placed, as when its plugin unloads.
     *
     * @param owner The owning context's key.
     * @return How many were removed.
     */
    public int removeAllOwnedBy(@NonNull String owner) {
        lock.lock();
        try {
            return volumes.removeAllOwnedBy(owner);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Whether a handle still refers to a volume.
     *
     * @param handle The handle.
     * @return False if it is null or stale.
     */
    public boolean isValid(@Nullable MediumHandle handle) {
        lock.lock();
        try {
            return volumes.get(handle) != null;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Which owner a handle's volume belongs to.
     *
     * @param handle The handle.
     * @return The owner's key, or null if the handle is null or stale.
     */
    public @Nullable String ownerOf(@Nullable MediumHandle handle) {
        lock.lock();
        try {
            return volumes.ownerOf(handle);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Copy the volumes, for drawing a frame.
     *
     * @param into Receives them, cleared first.
     */
    public void snapshot(@NonNull List<MediumVolume> into) {
        into.clear();
        lock.lock();
        try {
            for (int slot = 0; slot < volumes.slots(); ++slot) {
                final MediumVolume volume = volumes.get(slot);
                if (volume != null) {
                    into.add(volume);
                }
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * How many volumes there are.
     *
     * @return The count.
     */
    public int getCount() {
        lock.lock();
        try {
            return volumes.size();
        } finally {
            lock.unlock();
        }
    }
}
