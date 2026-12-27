package com.ikalagaming.rpg.content;

import lombok.NonNull;

import java.util.Collections;
import java.util.List;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * A kind of thing that can be on a map: furniture, items, creatures, people, doors.
 *
 * @param id Its ID.
 * @param parent The ID of the blueprint it builds on, or null.
 * @param isAbstract Whether it is only for others to build on.
 * @param material What it is made of, or null.
 * @param tags Its tags: its own, those of what it builds on and of its material, and the tags all
 *     of those are under.
 * @param size How much room it takes up. Only null if it is abstract.
 * @param blocks Whether creatures have to walk around it.
 * @param states The states it starts in where they aren't a group's first.
 * @param properties The stats it says itself, by name, as its file has them.
 */
public record Blueprint(
        @NonNull String id,
        String parent,
        boolean isAbstract,
        String material,
        @NonNull SortedSet<String> tags,
        Size size,
        boolean blocks,
        @NonNull List<State> states,
        @NonNull SortedMap<String, String> properties) {

    /** Makes the collections unchangeable. */
    public Blueprint {
        tags = Collections.unmodifiableSortedSet(new TreeSet<>(tags));
        states = List.copyOf(states);
        properties = Collections.unmodifiableSortedMap(new TreeMap<>(properties));
    }

    /**
     * Whether it has a tag.
     *
     * @param tag The tag.
     * @return True if it does.
     */
    public boolean has(@NonNull String tag) {
        return tags.contains(tag);
    }

    /**
     * Whether there can be new ones in play.
     *
     * @return False if it is only for others to build on, or an opening, which only maps can have.
     */
    public boolean canBeMade() {
        return !isAbstract && !size.isOpening();
    }
}
