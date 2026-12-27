package com.ikalagaming.rpg.map;

import lombok.NonNull;

/**
 * Something built: a floor, walls on its edges, and a ceiling, any of which it may lack.
 *
 * @param id Its ID on the map, which is also the area it covers.
 * @param shape Where it is.
 * @param floor The ID of its floor's kind of terrain, or null.
 * @param walls The ID of its kind of wall, or null.
 * @param ceiling The ID of its kind of ceiling, or null.
 */
public record Room(
        @NonNull String id, @NonNull Shape shape, String floor, String walls, String ceiling) {}
