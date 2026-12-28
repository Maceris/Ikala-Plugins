package com.ikalagaming.factory.client;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Things kept for entities, one for each, in the order of the entities' numbers. Finding one and
 * walking them all by index allocate nothing, so they can be done every drawn frame.
 *
 * @param <E> The type of thing.
 */
public final class EntityList<E extends EntityList.Entry> {

    /** Something kept for an entity. */
    @FunctionalInterface
    public interface Entry {
        /**
         * The entity it is for, which never changes.
         *
         * @return The entity's number.
         */
        long id();
    }

    /** The things, by entity. */
    private final List<E> entries = new ArrayList<>();

    /**
     * What is kept for an entity.
     *
     * @param id The entity.
     * @return It, or null if there is nothing.
     */
    public E find(long id) {
        final int at = search(id);
        return at < 0 ? null : entries.get(at);
    }

    /**
     * Keep something, in place of what was kept for its entity.
     *
     * @param entry It.
     */
    public void put(@NonNull E entry) {
        final int at = search(entry.id());
        if (at < 0) {
            entries.add(-at - 1, entry);
        } else {
            entries.set(at, entry);
        }
    }

    /**
     * How many are kept.
     *
     * @return The count.
     */
    public int size() {
        return entries.size();
    }

    /**
     * One of those kept.
     *
     * @param index Which, from 0, in the order of their entities.
     * @return It.
     */
    public E get(int index) {
        return entries.get(index);
    }

    /**
     * Stop keeping one, moving those after it down.
     *
     * @param index Which.
     * @return What was kept.
     */
    public E remove(int index) {
        return entries.remove(index);
    }

    /** Stop keeping them all. */
    public void clear() {
        entries.clear();
    }

    /**
     * Find where an entity's is.
     *
     * @param id The entity.
     * @return Its index, or if there is none, where it would go, plus one, negated.
     */
    private int search(long id) {
        int low = 0;
        int high = entries.size() - 1;
        while (low <= high) {
            final int middle = (low + high) >>> 1;
            final long here = entries.get(middle).id();
            if (here < id) {
                low = middle + 1;
            } else if (here > id) {
                high = middle - 1;
            } else {
                return middle;
            }
        }
        return -low - 1;
    }
}
