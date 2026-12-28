package com.ikalagaming.graphics.scene;

import com.ikalagaming.graphics.SlotHandle;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javax.annotation.Nullable;

/**
 * Values in the slots of a {@link SlotMap}, each owned by a plugin, which alone may change it and
 * whose values all go when it unloads.
 *
 * <p>Not thread safe: the registries using it hold their own locks.
 *
 * @param <T> The type of value.
 */
public final class OwnedSlots<T> {
    /** The values by slot. */
    private final SlotMap<T> values = new SlotMap<>();

    /** The key of the plugin that owns each slot's value, or owned it last if the slot is free. */
    private final List<String> owners = new ArrayList<>();

    /**
     * Put a value in a slot.
     *
     * @param owner The owning context's key.
     * @param value The value.
     * @return Its slot, whose handle generation is {@link #generation(int)}.
     */
    public int add(@NonNull String owner, @NonNull T value) {
        final int slot = values.add(value);
        if (slot == owners.size()) {
            owners.add(owner);
        } else {
            owners.set(slot, owner);
        }
        return slot;
    }

    /**
     * A slot's generation now.
     *
     * @param slot The slot, below {@link #slots()}.
     * @return Its generation.
     */
    public int generation(int slot) {
        return values.generation(slot);
    }

    /**
     * A slot's value.
     *
     * @param slot The slot, below {@link #slots()}.
     * @return Its value, or null if it is free.
     */
    public @Nullable T get(int slot) {
        return values.get(slot);
    }

    /**
     * The value a handle names now.
     *
     * @param handle The handle.
     * @return The value, or null if the handle is null or stale.
     */
    public @Nullable T get(@Nullable SlotHandle handle) {
        return handle == null ? null : values.get(handle.slot(), handle.generation());
    }

    /**
     * The value a handle names now, if it is the asker's.
     *
     * @param owner The key of the context asking.
     * @param handle The handle.
     * @return The value, or null if the handle is null, stale or another owner's.
     */
    public @Nullable T owned(@NonNull String owner, @Nullable SlotHandle handle) {
        final T value = get(handle);
        return value != null && owner.equals(owners.get(handle.slot())) ? value : null;
    }

    /**
     * Which owner a handle's value belongs to.
     *
     * @param handle The handle.
     * @return The owner's key, or null if the handle is null or stale.
     */
    public @Nullable String ownerOf(@Nullable SlotHandle handle) {
        return get(handle) == null ? null : owners.get(handle.slot());
    }

    /**
     * Replace a value with another of the same owner's.
     *
     * @param owner The key of the context asking.
     * @param handle The value's handle, which names the new one from now on.
     * @param value The new value.
     * @return False if the handle is null, stale or another owner's.
     */
    public boolean replace(@NonNull String owner, @Nullable SlotHandle handle, @NonNull T value) {
        if (owned(owner, handle) == null) {
            return false;
        }
        values.set(handle.slot(), value);
        return true;
    }

    /**
     * Free a value's slot, making its handles stale.
     *
     * @param owner The key of the context asking.
     * @param handle The value's handle.
     * @return The value it held, or null if the handle is null, stale or another owner's.
     */
    public @Nullable T remove(@NonNull String owner, @Nullable SlotHandle handle) {
        return owned(owner, handle) == null ? null : values.free(handle.slot());
    }

    /**
     * Free every slot an owner has, as when its plugin unloads.
     *
     * @param owner The owner's key.
     * @return How many were freed.
     */
    public int removeAllOwnedBy(@NonNull String owner) {
        return removeAllOwnedBy(owner, value -> {});
    }

    /**
     * Free every slot an owner has, as when its plugin unloads.
     *
     * @param owner The owner's key.
     * @param removed Receives each value, after its slot is freed.
     * @return How many were freed.
     */
    public int removeAllOwnedBy(@NonNull String owner, @NonNull Consumer<? super T> removed) {
        int count = 0;
        for (int slot = 0; slot < values.slots(); ++slot) {
            if (values.get(slot) != null && owner.equals(owners.get(slot))) {
                removed.accept(values.free(slot));
                ++count;
            }
        }
        return count;
    }

    /**
     * How many slots there are, used or free: loop to this with {@link #get(int)} to visit every
     * value without allocating.
     *
     * @return The slot count.
     */
    public int slots() {
        return values.slots();
    }

    /**
     * How many slots hold values.
     *
     * @return The count.
     */
    public int size() {
        return values.size();
    }
}
