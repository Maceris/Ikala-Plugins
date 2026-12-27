package com.ikalagaming.rpg.content;

import com.ikalagaming.content.MaterialRegistry;
import com.ikalagaming.content.Tag;
import com.ikalagaming.content.TagRegistry;

import lombok.NonNull;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * What packs say things can be. Everything is by ID, except tags, materials and states, whose names
 * all packs share.
 *
 * @param tags The tags.
 * @param materials The materials.
 * @param states The groups of states by name.
 * @param terrain Kinds of ground and floor.
 * @param ceilings Kinds of ceiling.
 * @param walls Kinds of wall.
 * @param blueprints Kinds of things.
 * @param turns How time and moving work, or null if no pack says.
 */
public record Definitions(
        @NonNull TagRegistry tags,
        @NonNull MaterialRegistry materials,
        @NonNull SortedMap<String, StateGroup> states,
        @NonNull SortedMap<String, Surface> terrain,
        @NonNull SortedMap<String, Surface> ceilings,
        @NonNull SortedMap<String, WallKind> walls,
        @NonNull SortedMap<String, Blueprint> blueprints,
        TurnRules turns) {

    /** No definitions at all. */
    public static final Definitions NONE = none();

    /** Makes the maps unchangeable. */
    public Definitions {
        states = Collections.unmodifiableSortedMap(new TreeMap<>(states));
        terrain = Collections.unmodifiableSortedMap(new TreeMap<>(terrain));
        ceilings = Collections.unmodifiableSortedMap(new TreeMap<>(ceilings));
        walls = Collections.unmodifiableSortedMap(new TreeMap<>(walls));
        blueprints = Collections.unmodifiableSortedMap(new TreeMap<>(blueprints));
    }

    /**
     * Makes {@link #NONE}.
     *
     * @return Definitions without anything in them.
     */
    private static Definitions none() {
        final TagRegistry tags = new TagRegistry();
        return new Definitions(
                tags,
                new MaterialRegistry(tags),
                new TreeMap<>(),
                new TreeMap<>(),
                new TreeMap<>(),
                new TreeMap<>(),
                new TreeMap<>(),
                null);
    }

    /**
     * The groups of states a kind of thing has.
     *
     * @param blueprint The kind of thing.
     * @return The groups, by name.
     */
    public List<StateGroup> statesOf(@NonNull Blueprint blueprint) {
        return states.values().stream().filter(group -> group.isFor(blueprint)).toList();
    }

    /**
     * Whether a kind of thing can be in a state.
     *
     * @param blueprint The kind of thing.
     * @param state The state.
     * @return True if it can.
     */
    public boolean canBe(@NonNull Blueprint blueprint, @NonNull State state) {
        return has(state) && states.get(state.group()).isFor(blueprint);
    }

    /**
     * Whether a kind of thing is another, or builds on it.
     *
     * @param blueprint The kind of thing.
     * @param id The ID of the other.
     * @return True if it does.
     */
    public boolean isA(@NonNull Blueprint blueprint, @NonNull String id) {
        Blueprint next = blueprint;
        while (next != null && !next.id().equals(id)) {
            next = next.parent() == null ? null : blueprints.get(next.parent());
        }
        return next != null;
    }

    /**
     * What a kind of thing turns into, because of what it is made of.
     *
     * @param blueprint The kind of thing.
     * @param event What happens to it, such as {@code broken}.
     * @return The ID of a blueprint, or null if it turns into nothing.
     */
    public String product(@NonNull Blueprint blueprint, @NonNull String event) {
        return blueprint.material() == null
                ? null
                : materials.find(blueprint.material()).orElseThrow().products().get(event);
    }

    /**
     * Tags with the tags they are under.
     *
     * @param names Names of tags.
     * @return The names and those above them.
     */
    public SortedSet<String> withParents(@NonNull Collection<String> names) {
        return withParents(tags, names);
    }

    /**
     * Whether there is such a state.
     *
     * @param state The state.
     * @return True if a pack declares it.
     */
    public boolean has(@NonNull State state) {
        final StateGroup group = states.get(state.group());
        return group != null && group.states().contains(state.value());
    }

    /**
     * Tags with the tags they are under.
     *
     * @param registry The tags.
     * @param names Names of tags. Ones nobody declared are left out.
     * @return The names and those above them.
     */
    static SortedSet<String> withParents(
            @NonNull TagRegistry registry, @NonNull Collection<String> names) {
        final SortedSet<String> out = new TreeSet<>();
        for (String name : names) {
            if (registry.containsKey(name)) {
                Tag tag = registry.find(name).orElse(null);
                while (tag != null) {
                    out.add(tag.name());
                    tag = tag.parent();
                }
            }
        }
        return out;
    }
}
