package com.ikalagaming.rpg.rules;

import lombok.NonNull;

/** What the names in a formula stand for. */
public interface Scope {

    /**
     * A number.
     *
     * @param name What the formula calls it.
     * @param dice Rolls dice, if the number has any.
     * @return The number, in thousandths.
     */
    long number(@NonNull Formula.Name name, @NonNull Dice dice);

    /**
     * Whether someone or something has a tag.
     *
     * @param role Which one, such as {@code patient}.
     * @param tag The tag.
     * @return True if it does.
     */
    boolean has(@NonNull String role, @NonNull String tag);

    /**
     * Whether someone or something is in a state.
     *
     * @param role Which one, such as {@code patient}.
     * @param state The state as written.
     * @return True if it is.
     */
    boolean is(@NonNull String role, @NonNull String state);

    /**
     * Whether one is on another, in it, or held or worn by it, directly or not.
     *
     * @param holder The other, such as {@code actor}.
     * @param role The one, such as {@code patient}.
     * @return True if it is.
     */
    boolean carries(@NonNull String holder, @NonNull String role);

    /**
     * Whether one is in the hands of another.
     *
     * @param holder The other, such as {@code actor}.
     * @param role The one, such as {@code patient}.
     * @return True if it is.
     */
    boolean holds(@NonNull String holder, @NonNull String role);
}
