package com.ikalagaming.factory.world.gen;

import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;

/**
 * How settled a world is, chosen when it is made: which structure sets and roads that say they are
 * settlements are placed, and how far apart. See the Settlements design doc.
 */
@Getter
@RequiredArgsConstructor
public enum Settlements {
    /** Nobody lives here: no settlements, no lone places and no roads. */
    NONE("none"),
    /** A frontier: towns and villages far apart. */
    SPARSE("sparse"),
    /** As the data is written. */
    NORMAL("normal"),
    /** Settled country: settlements close together. */
    DENSE("dense");

    /** Its name in data and saves. */
    private final String id;

    /**
     * Find a level by its name.
     *
     * @param id The name, or null.
     * @param fallback The level for a name that isn't one.
     * @return The level.
     */
    public static Settlements named(String id, @NonNull Settlements fallback) {
        for (Settlements level : values()) {
            if (level.id.equals(id)) {
                return level;
            }
        }
        return fallback;
    }
}
