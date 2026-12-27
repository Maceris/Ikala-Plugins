package com.ikalagaming.rpg.map;

import lombok.NonNull;

import java.util.List;

/**
 * Walls that don't go around a room, such as a fence or a garden wall.
 *
 * @param id Its ID on the map.
 * @param line The points it goes through.
 * @param walls The ID of its kind of wall.
 */
public record Fence(@NonNull String id, @NonNull List<Point> line, @NonNull String walls) {
    /** Makes the line unchangeable. */
    public Fence {
        line = List.copyOf(line);
    }
}
