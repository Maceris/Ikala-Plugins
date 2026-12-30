package com.ikalagaming.rpg.talk;

import lombok.NonNull;

import java.util.Arrays;
import java.util.Locale;

/** Whose something remembered or a quest is. */
public enum Owner {
    /** One character's. */
    CHARACTER,
    /** Everyone's who plays together. */
    PARTY,
    /** Everyone's. */
    WORLD;

    /**
     * How packs write it.
     *
     * @return The name in lower case.
     */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * All of them as packs write them.
     *
     * @return The keys.
     */
    static String[] keys() {
        return Arrays.stream(values()).map(Owner::key).toArray(String[]::new);
    }

    /**
     * The one a pack names.
     *
     * @param key One of {@link #keys()}.
     * @return The owner.
     */
    static Owner of(@NonNull String key) {
        return valueOf(key.toUpperCase(Locale.ROOT));
    }
}
