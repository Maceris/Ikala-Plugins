package com.ikalagaming.factory.client;

import com.ikalagaming.factory.registry.ContentFolders;
import com.ikalagaming.factory.registry.DefinitionLoader;
import com.ikalagaming.factory.registry.Registries;

import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The client's own copy of the game's definitions (blocks, items, tags), the same data the server
 * reads, until the server sends its definitions when a player joins. Loaded once, the first time
 * something asks.
 */
@Slf4j
public final class Definitions {

    /** Guards loading. */
    private static final ReentrantLock LOCK = new ReentrantLock();

    /** The definitions, once loaded. */
    private static volatile Registries loaded;

    /** Not made. */
    private Definitions() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /**
     * The definitions, loading them the first time.
     *
     * @return The registries; empty ones if the definitions can't be read.
     */
    public static Registries registries() {
        Registries registries = loaded;
        if (registries != null) {
            return registries;
        }
        LOCK.lock();
        try {
            if (loaded == null) {
                loaded = load();
            }
            return loaded;
        } finally {
            LOCK.unlock();
        }
    }

    /**
     * Every item's full name, sorted.
     *
     * @return The names.
     */
    public static List<String> itemNames() {
        return registries().getItemRegistry().getNames().stream().sorted().toList();
    }

    /**
     * Read the definitions.
     *
     * @return The registries.
     */
    private static Registries load() {
        try {
            final Registries registries = new Registries();
            DefinitionLoader.loadAll(ContentFolders.installed(), registries);
            return registries;
        } catch (RuntimeException e) {
            log.warn("Could not read the game's definitions", e);
            return new Registries();
        }
    }
}
