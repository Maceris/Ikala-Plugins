package com.ikalagaming.factory.render;

import lombok.NonNull;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Builds started for keys, kept so a later request for the same key shares the build: a crowd in
 * one look is built once. Only the most recently used few are kept, and all are dropped when what
 * they were built against changes, like the loaded definitions. A build that fails is dropped so a
 * later request tries again. Safe from any thread.
 *
 * @param <K> The keys, compared by equality.
 * @param <V> What is built.
 * @author Ches Burks
 */
final class BuildCache<K, V> {
    /** The most builds kept. */
    private final int capacity;

    /** Guards {@link #builds} and {@link #builtAgainst}. */
    private final ReentrantLock lock = new ReentrantLock();

    /** The builds, least recently used first. */
    private final Map<K, CompletableFuture<V>> builds;

    /** What the kept builds were built against, compared by identity. */
    private Object builtAgainst;

    /**
     * An empty cache.
     *
     * @param capacity The most builds kept, at least 1.
     */
    BuildCache(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("A cache keeps at least 1 build, not " + capacity);
        }
        this.capacity = capacity;
        builds = new LinkedHashMap<>(capacity * 2, 0.75f, true);
    }

    /**
     * The build for a key, started if none is kept for it.
     *
     * @param key The key.
     * @param against What it is built against; kept builds are dropped if it isn't the same object
     *     as last time.
     * @param start Starts a build.
     * @return The build, maybe shared with earlier requests.
     */
    CompletableFuture<V> get(
            @NonNull K key,
            @NonNull Object against,
            @NonNull Supplier<CompletableFuture<V>> start) {
        CompletableFuture<V> started;
        lock.lock();
        try {
            if (against != builtAgainst) {
                builds.clear();
                builtAgainst = against;
            }
            CompletableFuture<V> kept = builds.get(key);
            if (kept != null) {
                return kept;
            }
            started = start.get();
            builds.put(key, started);
            if (builds.size() > capacity) {
                var oldest = builds.keySet().iterator();
                oldest.next();
                oldest.remove();
            }
        } finally {
            lock.unlock();
        }
        started.whenComplete(
                (value, failure) -> {
                    if (failure != null) {
                        forget(key, started);
                    }
                });
        return started;
    }

    /**
     * How many builds are kept.
     *
     * @return The count.
     */
    int size() {
        lock.lock();
        try {
            return builds.size();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Drop a build if it is still the one kept for its key.
     *
     * @param key The key.
     * @param build The build.
     */
    private void forget(K key, CompletableFuture<V> build) {
        lock.lock();
        try {
            builds.remove(key, build);
        } finally {
            lock.unlock();
        }
    }
}
