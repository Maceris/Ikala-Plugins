package com.ikalagaming.rpg.map;

import com.ikalagaming.rpg.content.State;

import lombok.NonNull;

import java.util.List;

/**
 * A thing a map starts with, openings in walls included.
 *
 * @param id Its ID on the map.
 * @param blueprint The ID of the kind of thing it is.
 * @param place Where it is.
 * @param states The states the map says it is in. The others are as its blueprint says.
 */
public record MapThing(
        @NonNull String id,
        @NonNull String blueprint,
        @NonNull Place place,
        @NonNull List<State> states) {
    /** Makes the states unchangeable. */
    public MapThing {
        states = List.copyOf(states);
    }
}
