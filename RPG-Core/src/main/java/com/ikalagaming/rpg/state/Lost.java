package com.ikalagaming.rpg.state;

import lombok.NonNull;

import java.util.Collections;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * What is missing from a thing's pools, such as hit points. Keeping what is missing rather than
 * what is left lets a later version of a pack change how much there is.
 *
 * @param pools How much is missing of each, in thousandths, without those that are full.
 */
public record Lost(@NonNull SortedMap<String, Integer> pools) {

    /** Nothing is. */
    static final Lost NOTHING = new Lost(Collections.emptySortedMap());

    /** Makes the map unchangeable. */
    public Lost {
        pools = Collections.unmodifiableSortedMap(new TreeMap<>(pools));
    }

    /**
     * How much is missing of a pool.
     *
     * @param pool The pool.
     * @return How much, in thousandths.
     */
    public int of(@NonNull String pool) {
        return pools.getOrDefault(pool, 0);
    }

    /**
     * This with another amount missing of a pool.
     *
     * @param pool The pool.
     * @param amount How much is missing, in thousandths.
     * @return The changed one.
     */
    Lost with(@NonNull String pool, int amount) {
        final SortedMap<String, Integer> out = new TreeMap<>(pools);
        if (amount == 0) {
            out.remove(pool);
        } else {
            out.put(pool, amount);
        }
        return new Lost(out);
    }
}
