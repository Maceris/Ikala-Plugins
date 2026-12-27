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
}
