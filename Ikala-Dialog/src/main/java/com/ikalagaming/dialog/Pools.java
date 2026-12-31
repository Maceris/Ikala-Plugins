package com.ikalagaming.dialog;

import lombok.NonNull;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Words that many lines share, such as all the ways to greet someone. People can have a voice,
 * which is their own version of any of them.
 */
public final class Pools {

    /**
     * What one file says about a pool.
     *
     * @param words The words.
     * @param isAdded Whether they join those there would be without them, instead of taking their
     *     place.
     */
    private record Entry(@NonNull Words words, boolean isAdded) {}

    /** The pools anyone can use, by name. */
    private final Map<String, Words> shared = new HashMap<>();

    /** The pools of each person or kind of person. */
    private final Map<String, Map<String, Entry>> voices = new HashMap<>();

    /**
     * Add what a file says about a pool that anyone can use. What is added later goes first.
     *
     * @param name What it is called.
     * @param words Its words.
     * @param isAdded Whether they join those there are already, instead of taking their place.
     */
    public void share(@NonNull String name, @NonNull Words words, boolean isAdded) {
        shared.merge(name, words, (before, now) -> isAdded ? now.with(before) : now);
    }

    /**
     * Add someone's own version of a pool. What is added later takes the place of what was there,
     * or joins it.
     *
     * @param who Who, or what kind of person.
     * @param name What the pool is called.
     * @param words Its words.
     * @param isAdded Whether they join those that person would use otherwise, instead of taking
     *     their place.
     */
    public void voice(
            @NonNull String who, @NonNull String name, @NonNull Words words, boolean isAdded) {
        voices.computeIfAbsent(who, one -> new HashMap<>())
                .merge(
                        name,
                        new Entry(words, isAdded),
                        (before, now) ->
                                isAdded
                                        ? new Entry(words.with(before.words()), before.isAdded())
                                        : now);
    }

    /**
     * The names of all shared pools.
     *
     * @return The names in order.
     */
    public Collection<String> names() {
        return Collections.unmodifiableCollection(new TreeSet<>(shared.keySet()));
    }

    /**
     * The words someone uses.
     *
     * @param name What the pool is called.
     * @param who Who, and then what kinds of person that is, the closest first.
     * @return The words, or null if there are none.
     */
    public Words find(@NonNull String name, @NonNull List<String> who) {
        Words out = null;
        for (String one : who) {
            final Entry entry = voices.getOrDefault(one, Map.of()).get(name);
            if (entry != null) {
                out = out == null ? entry.words() : out.with(entry.words());
                if (!entry.isAdded()) {
                    return out;
                }
            }
        }
        final Words last = shared.get(name);
        if (out == null || last == null) {
            return out == null ? last : out;
        }
        return out.with(last);
    }
}
