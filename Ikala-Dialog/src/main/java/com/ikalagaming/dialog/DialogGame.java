package com.ikalagaming.dialog;

import lombok.NonNull;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a game brings to the conversations in one file: what can be asked, and what can happen. It
 * tells its own players or authors what is wrong with either.
 *
 * @param <T> What a condition is once it is read.
 * @param <E> What an effect is once it is read.
 */
public interface DialogGame<T, E> {

    /**
     * Read a condition.
     *
     * @param field The field it is in.
     * @param text What the file says.
     * @param roles Whom it can be about: the cast, and {@link Dialog#ACTOR}.
     * @return The condition, or null if it is no good, which this has noted.
     */
    T test(@NonNull String field, @NonNull String text, @NonNull Set<String> roles);

    /**
     * Find a kind of check, for replies where something is tried. Games without any don't need
     * this.
     *
     * @param field The field it is in.
     * @param name What the file calls it.
     * @return The ways it can go, as hoped first, or an empty list if there is no such check, which
     *     this has noted.
     */
    default List<String> check(@NonNull String field, @NonNull String name) {
        throw new UnsupportedOperationException("This game has no checks");
    }

    /**
     * Read an effect.
     *
     * @param field The field it is in.
     * @param given The fields of the effect, once its schema has gone over them.
     * @param roles Whom it can be about: the cast, and {@link Dialog#ACTOR}.
     * @return The effect, or null if it is no good, which this has noted.
     */
    E effect(@NonNull String field, @NonNull Map<String, Object> given, @NonNull Set<String> roles);
}
