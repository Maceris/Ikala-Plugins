package com.ikalagaming.rpg.content;

import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.Arrays;
import java.util.Optional;

/** How something can be on another thing rather than on the floor. */
@Getter
@RequiredArgsConstructor
public enum Relation {
    /** On top of it, like a mug on a table. */
    ON("on", "supporter"),
    /** Inside it, like a coin in a mug. */
    IN("in", "container"),
    /** In its hands. */
    HELD_BY("held_by", "creature"),
    /** Worn by it, like a hat. */
    WORN_BY("worn_by", "creature"),
    /** Put away somewhere on it, like in a pocket or a pack. Nobody else can see it there. */
    CARRIED_BY("carried_by", "creature");

    /**
     * How files write it.
     *
     * @return The key.
     */
    private final String key;

    /**
     * The tag a thing needs for something to be on it in this way. Packs declare these tags like
     * any others.
     *
     * @return The tag.
     */
    private final String holderTag;

    /**
     * The relation files write in some way.
     *
     * @param key The key.
     * @return The relation, or empty if there is none.
     */
    public static Optional<Relation> of(@NonNull String key) {
        return Arrays.stream(values()).filter(relation -> relation.key.equals(key)).findFirst();
    }
}
