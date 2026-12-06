package com.ikalagaming.characters.view;

import com.ikalagaming.plugins.PluginThreads;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Runs every shown character's pose updates for a plugin on one thread, {@link #RATE} times a
 * second, in place of a thread for each: a crowd of fifty is one thread, not fifty. The thread is
 * started with the first character and stopped with the last, and is owned by the plugin, so it
 * stops when the plugin unloads even if a character is never closed.
 *
 * <p>An update that throws is dropped, as a timer of its own would have stopped; the others go on.
 *
 * @author Ches Burks
 */
@Slf4j
final class PoseScheduler {
    /** Updates per second. */
    static final int RATE = 60;

    /** What the thread is named after its plugin's name. */
    private static final String THREAD_NAME = "shown-characters";

    /** Guards {@link #BY_PLUGIN}. */
    private static final ReentrantLock LOCK = new ReentrantLock();

    /** Each plugin's scheduler, while it has updates. */
    private static final Map<String, PoseScheduler> BY_PLUGIN = new HashMap<>();

    /** Runs the updates. */
    private final ScheduledExecutorService timer;

    /** The updates, in the order they were added. */
    private final List<Runnable> updates = new CopyOnWriteArrayList<>();

    /** How much each tick moves {@link #tickMillis} toward its own time. */
    private static final double TICK_SMOOTHING = 0.05;

    /** Nanoseconds in a millisecond. */
    private static final double NANOS_PER_MILLI = 1e6;

    /** How long a tick takes, in milliseconds, smoothed over the last few dozen ticks. */
    private volatile double tickMillis;

    /**
     * Start a plugin's thread.
     *
     * @param plugin The plugin.
     */
    private PoseScheduler(String plugin) {
        timer = PluginThreads.scheduled(plugin, THREAD_NAME);
        timer.scheduleAtFixedRate(this::tick, 0, 1000 / RATE, TimeUnit.MILLISECONDS);
    }

    /**
     * Run an update with the plugin's others from now on.
     *
     * @param plugin The plugin.
     * @param update The update.
     */
    static void add(@NonNull String plugin, @NonNull Runnable update) {
        LOCK.lock();
        try {
            PoseScheduler scheduler = BY_PLUGIN.get(plugin);
            // A plugin that unloaded and loaded again had its thread stopped for it
            if (scheduler == null || scheduler.timer.isShutdown()) {
                scheduler = new PoseScheduler(plugin);
                BY_PLUGIN.put(plugin, scheduler);
            }
            scheduler.updates.add(update);
        } finally {
            LOCK.unlock();
        }
    }

    /**
     * Stop running an update, stopping the plugin's thread if it was the last. An update already
     * running may still finish; callers that must not overlap it wait for it themselves.
     *
     * @param plugin The plugin.
     * @param update The update.
     */
    static void remove(@NonNull String plugin, @NonNull Runnable update) {
        LOCK.lock();
        try {
            PoseScheduler scheduler = BY_PLUGIN.get(plugin);
            if (scheduler == null) {
                return;
            }
            scheduler.updates.remove(update);
            if (scheduler.updates.isEmpty()) {
                BY_PLUGIN.remove(plugin);
                scheduler.timer.shutdown();
            }
        } finally {
            LOCK.unlock();
        }
    }

    /**
     * How many updates a plugin's thread runs.
     *
     * @param plugin The plugin.
     * @return The count, 0 if it has no thread.
     */
    static int count(@NonNull String plugin) {
        LOCK.lock();
        try {
            PoseScheduler scheduler = BY_PLUGIN.get(plugin);
            return scheduler == null ? 0 : scheduler.updates.size();
        } finally {
            LOCK.unlock();
        }
    }

    /**
     * How long a plugin's thread takes to run all its updates once, for measuring.
     *
     * @param plugin The plugin.
     * @return The time in milliseconds, smoothed over the last few dozen ticks; 0 if it has no
     *     thread.
     */
    static double tickMillis(@NonNull String plugin) {
        LOCK.lock();
        try {
            PoseScheduler scheduler = BY_PLUGIN.get(plugin);
            return scheduler == null ? 0 : scheduler.tickMillis;
        } finally {
            LOCK.unlock();
        }
    }

    /** Run every update once. */
    private void tick() {
        long start = System.nanoTime();
        for (Runnable update : updates) {
            try {
                update.run();
            } catch (RuntimeException e) {
                // The update logged why; a timer of its own would have stopped
                updates.remove(update);
            }
        }
        double took = (System.nanoTime() - start) / NANOS_PER_MILLI;
        tickMillis += (took - tickMillis) * TICK_SMOOTHING;
    }
}
