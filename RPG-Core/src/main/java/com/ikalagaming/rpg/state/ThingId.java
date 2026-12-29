package com.ikalagaming.rpg.state;

import lombok.NonNull;

/**
 * What a thing is called for as long as the playthrough lasts, wherever it goes.
 *
 * @param map The ID of the map it started on, or was made on.
 * @param id Its ID there. One made in play has a {@value #MADE} in it, which IDs in files can't.
 */
public record ThingId(@NonNull String map, @NonNull String id) {

    /** What is between the name and the number of something made in play. */
    public static final char MADE = '#';

    /** What is between the map and the ID when written as one. */
    private static final char SEPARATOR = '/';

    /**
     * Read an ID.
     *
     * @param text The map's ID, a slash and the thing's, like {@code test_world:hub/table}.
     * @return The ID.
     * @throws IllegalArgumentException If it isn't one.
     */
    public static ThingId parse(@NonNull String text) {
        final int separator = text.lastIndexOf(SEPARATOR);
        if (separator <= 0 || separator == text.length() - 1) {
            throw new IllegalArgumentException(text + " isn't the ID of a thing");
        }
        return new ThingId(text.substring(0, separator), text.substring(separator + 1));
    }

    /**
     * Whether the thing was made in play, rather than being on a map from the start.
     *
     * @return True if it was.
     */
    public boolean isMade() {
        return id.indexOf(MADE) >= 0;
    }

    @Override
    public String toString() {
        return map + SEPARATOR + id;
    }
}
