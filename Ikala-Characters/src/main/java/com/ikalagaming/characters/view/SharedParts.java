package com.ikalagaming.characters.view;

import lombok.NonNull;

import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * The parts loaded from one built character, shared by every {@link ShownCharacter} shown from it
 * and released when the last of them closes; a later one loads them again. A crowd in one outfit
 * loads its meshes, textures and materials once.
 *
 * @author Ches Burks
 */
public final class SharedParts {
    /** Guards {@link #loaded} and {@link #users}. */
    private final ReentrantLock lock = new ReentrantLock();

    /** The parts loaded, or null while no character uses them. */
    private LoadedParts loaded;

    /** How many characters use {@link #loaded}. */
    private int users;

    /** Nothing loaded yet. */
    public SharedParts() {}

    /**
     * Use the loaded parts, loading them if no character uses them now. Parts loaded for another
     * plugin's graphics aren't shared; those are loaded apart, for the caller alone.
     *
     * @param plugin The plugin whose graphics context the caller draws in.
     * @param load Loads the parts.
     * @return The parts, to give back with {@link #release}.
     */
    LoadedParts acquire(@NonNull String plugin, @NonNull Supplier<LoadedParts> load) {
        lock.lock();
        try {
            if (loaded == null) {
                loaded = load.get();
            } else if (!loaded.plugin.equals(plugin)) {
                return load.get();
            }
            ++users;
            return loaded;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Give back parts from {@link #acquire}, releasing them if the last user gave them back.
     *
     * @param parts The parts.
     */
    void release(@NonNull LoadedParts parts) {
        lock.lock();
        try {
            if (parts != loaded) {
                parts.release();
                return;
            }
            if (--users == 0) {
                loaded = null;
                parts.release();
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * How many shown characters use the loaded parts.
     *
     * @return The count.
     */
    public int users() {
        lock.lock();
        try {
            return users;
        } finally {
            lock.unlock();
        }
    }
}
