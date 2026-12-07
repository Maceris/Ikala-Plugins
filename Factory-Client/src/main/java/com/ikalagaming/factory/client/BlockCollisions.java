package com.ikalagaming.factory.client;

import com.ikalagaming.factory.world.BlockShapes;
import com.ikalagaming.factory.world.Hardness;
import com.ikalagaming.factory.world.Placing;
import com.ikalagaming.factory.world.StateTable;

import lombok.extern.slf4j.Slf4j;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Each block's shape, for predicting movement, and the rules for placing blocks, for predicting
 * that. Read from the client's own copy of the block definitions, the same data the server reads,
 * until the server sends its definitions when a player joins.
 */
@Slf4j
public final class BlockCollisions {

    /** Guards loading. */
    private static final ReentrantLock LOCK = new ReentrantLock();

    /** The table, once loaded. */
    private static volatile BlockShapes loaded;

    /** The placing rules, once loaded. */
    private static volatile Placing placingLoaded;

    /** The break times, once loaded. */
    private static volatile Hardness hardnessLoaded;

    /** Not made. */
    private BlockCollisions() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /**
     * Each block's shape, loading the definitions the first time.
     *
     * @return The table; if the definitions can't be read, one where only air isn't full.
     */
    static BlockShapes shapes() {
        BlockShapes table = loaded;
        if (table != null) {
            return table;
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
     * Every block state, loading the definitions the first time: what the shapes are indexed by,
     * and what drawing reads each block's form and orientation from.
     *
     * @return The states; if the definitions can't be read, only air's.
     */
    public static StateTable states() {
        return shapes().table();
    }

    /**
     * The rules for placing blocks, loading the definitions the first time.
     *
     * @return The rules; if the definitions can't be read, ones where nothing can be placed.
     */
    static Placing placing() {
        Placing rules = placingLoaded;
        if (rules != null) {
            return rules;
        }
        LOCK.lock();
        try {
            if (placingLoaded == null) {
                placingLoaded = loadPlacing();
            }
            return placingLoaded;
        } finally {
            LOCK.unlock();
        }
    }

    /**
     * How long blocks take to break, loading the definitions the first time.
     *
     * @return The times; if the definitions can't be read, ones where nothing can be broken.
     */
    static Hardness hardness() {
        Hardness times = hardnessLoaded;
        if (times != null) {
            return times;
        }
        LOCK.lock();
        try {
            if (hardnessLoaded == null) {
                hardnessLoaded = loadHardness();
            }
            return hardnessLoaded;
        } finally {
            LOCK.unlock();
        }
    }

    /**
     * Read the break times from the definitions.
     *
     * @return The times.
     */
    private static Hardness loadHardness() {
        try {
            return Hardness.of(Definitions.registries());
        } catch (RuntimeException e) {
            log.warn("Could not read the block definitions; nothing can be broken", e);
            return new Hardness(Map.of(), Set.of());
        }
    }

    /**
     * Read the placing rules from the definitions.
     *
     * @return The rules.
     */
    private static Placing loadPlacing() {
        try {
            return Placing.of(Definitions.registries());
        } catch (RuntimeException e) {
            log.warn("Could not read the block definitions; nothing can be placed", e);
            return new Placing(Set.of(), Set.of());
        }
    }

    /**
     * Read the block definitions.
     *
     * @return The table.
     */
    private static BlockShapes load() {
        try {
            return BlockShapes.of(Definitions.registries().getBlockRegistry());
        } catch (RuntimeException e) {
            log.warn("Could not read the block definitions; every block will be solid", e);
            return BlockShapes.of(Map.of());
        }
    }
}
