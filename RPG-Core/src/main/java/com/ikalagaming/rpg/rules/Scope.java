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

    /**
     * Whether someone has anything of a kind on them. Only conversations and quests ask.
     *
     * @param holder Who, such as {@code actor}.
     * @param kind The ID of the blueprint it has to be or build on.
     * @return True if they do.
     */
    default boolean carriesKind(@NonNull String holder, @NonNull String kind) {
        return false;
    }

    /**
     * What someone thinks of someone else. Only what is about people asks, see {@link Manners}.
     *
     * @param who Who, such as {@code trader}.
     * @param whom Of whom.
     * @return It, in thousandths.
     */
    default long attitude(@NonNull String who, @NonNull String whom) {
        return 0;
    }

    /**
     * Whether a quest is in a state. Only conversations and quests ask.
     *
     * @param quest The ID of the quest.
     * @param state The state.
     * @return True if it is.
     */
    default boolean quest(@NonNull String quest, @NonNull String state) {
        return false;
    }

    /**
     * Whether something is remembered. Only conversations and quests ask.
     *
     * @param who Who, such as {@code actor}.
     * @param memory The ID of what is remembered.
     * @return True if it is.
     */
    default boolean remembers(@NonNull String who, @NonNull String memory) {
        return false;
    }

    /**
     * Whether someone has enough money. Only conversations and quests ask.
     *
     * @param who Who, such as {@code actor}.
     * @param amount How much it has to be, in thousandths of the smallest coin.
     * @return True if they do.
     */
    default boolean canPay(@NonNull String who, long amount) {
        return false;
    }
}
