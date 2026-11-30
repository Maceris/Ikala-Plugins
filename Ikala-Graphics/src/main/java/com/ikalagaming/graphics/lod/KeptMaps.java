package com.ikalagaming.graphics.lod;

import com.ikalagaming.util.LongIntMap;

import lombok.NonNull;

/**
 * Maps kept on each thread for the LOD build's short-lived lookups, so building a group doesn't
 * allocate a new table each time. Each place that uses one has its own, as two in use at once must
 * not be the same map.
 */
final class KeptMaps {

    /**
     * The most keys a kept map is sized for; a bigger request gets a map of its own, so a rare huge
     * mesh doesn't leave its table on the thread.
     */
    static final int MOST_KEPT = 1 << 18;

    /** Not made. */
    private KeptMaps() {}

    /**
     * A map for one place, kept on each thread.
     *
     * @return The thread local.
     */
    static ThreadLocal<LongIntMap> perThread() {
        return ThreadLocal.withInitial(() -> new LongIntMap(0));
    }

    /**
     * This thread's map, emptied and sized for about so many keys, or a new one past {@link
     * #MOST_KEPT}. Use it only until the method that took it returns.
     *
     * @param kept The place's maps.
     * @param expected About how many keys.
     * @return An empty map.
     */
    static LongIntMap take(@NonNull ThreadLocal<LongIntMap> kept, int expected) {
        if (expected > MOST_KEPT) {
            return new LongIntMap(expected);
        }
        return kept.get().reset(expected);
    }
}
