package com.ikalagaming.graphics.vulkan;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import javax.annotation.Nullable;

/**
 * Counts how often each Vulkan debug message comes, so one that repeats every frame is logged a few
 * times and then only counted, instead of filling the log. Messages may come from any thread.
 */
final class MessageRepeats {

    /** How many copies of a message are logged before the rest are only counted. */
    static final int LIMIT = 5;

    /**
     * A message that came more often than it was logged.
     *
     * @param name The message's id name, or its number if it has no name.
     * @param count How many times it came in all.
     */
    record Repeated(@NonNull String name, int count) {}

    /**
     * How often one message came.
     *
     * @param name The message's id name, or its number if it has no name.
     * @param count How many times it came.
     */
    private record Seen(String name, AtomicInteger count) {}

    /** Counts by message id number. */
    private final Map<Integer, Seen> counts = new ConcurrentHashMap<>();

    /**
     * Count a message.
     *
     * @param id The message's id number. Messages without one (0) aren't counted.
     * @param name The message's id name, or null.
     * @return How many times the message has come, this time included: log it while this is at most
     *     {@link #LIMIT}. Always 1 for messages without an id number.
     */
    int seen(int id, @Nullable String name) {
        if (id == 0) {
            return 1;
        }
        return counts.computeIfAbsent(
                        id,
                        key ->
                                new Seen(
                                        name == null ? Integer.toString(key) : name,
                                        new AtomicInteger()))
                .count()
                .incrementAndGet();
    }

    /**
     * The messages that came more than {@link #LIMIT} times, and forget all counts.
     *
     * @return The messages whose later copies weren't logged, with how often each came.
     */
    List<Repeated> takeRepeated() {
        final List<Repeated> out = new ArrayList<>();
        for (final Seen seen : counts.values()) {
            final int count = seen.count().get();
            if (count > LIMIT) {
                out.add(new Repeated(seen.name(), count));
            }
        }
        counts.clear();
        return out;
    }
}
