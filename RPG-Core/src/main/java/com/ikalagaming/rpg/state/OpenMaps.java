package com.ikalagaming.rpg.state;

import com.ikalagaming.rpg.map.Cell;
import com.ikalagaming.rpg.map.Ground;

import lombok.NonNull;

import java.util.Collections;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * The maps whose things exist, since someone was there or something needed them.
 *
 * @param ground For each open map, the ground that has changed.
 * @param made How many things have been made in play, which numbers the next one.
 */
record OpenMaps(@NonNull SortedMap<String, SortedMap<Cell, Ground>> ground, long made) {
    /** Makes the maps unchangeable. */
    OpenMaps {
        final SortedMap<String, SortedMap<Cell, Ground>> copy = new TreeMap<>();
        ground.forEach(
                (map, cells) ->
                        copy.put(map, Collections.unmodifiableSortedMap(new TreeMap<>(cells))));
        ground = Collections.unmodifiableSortedMap(copy);
    }

    /**
     * These maps with one's changed ground replaced.
     *
     * @param map The map, which is opened if it wasn't.
     * @param cells All of its ground that has changed.
     * @return The maps.
     */
    OpenMaps with(@NonNull String map, @NonNull SortedMap<Cell, Ground> cells) {
        final SortedMap<String, SortedMap<Cell, Ground>> copy = new TreeMap<>(ground);
        copy.put(map, cells);
        return new OpenMaps(copy, made);
    }
}
