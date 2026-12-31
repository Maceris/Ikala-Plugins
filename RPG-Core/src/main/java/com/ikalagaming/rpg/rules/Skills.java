package com.ikalagaming.rpg.rules;

import com.ikalagaming.rpg.message.ToClient;

import lombok.NonNull;

import java.util.Collections;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * What people can be more or less good at, and how to find out how well they do.
 *
 * @param check How it is rolled, the same for every skill.
 * @param uses The stat that each skill goes by, by the name of the skill.
 */
public record Skills(@NonNull Check check, @NonNull SortedMap<String, String> uses) {

    /** What the check calls how good someone is at it. */
    public static final String BONUS = "bonus";

    /** What the check calls how hard it is. */
    public static final String DIFFICULTY = "difficulty";

    /** What the check calls whether anything makes it easier. */
    public static final String HELPED = "helped";

    /** What the check calls whether anything makes it harder. */
    public static final String HURT = "hurt";

    /** What only this check can use. */
    static final Set<String> LOCALS = Set.of(BONUS, DIFFICULTY, HELPED, HURT);

    /** What goes before a skill for the stat of how much someone has learned about it. */
    public static final String TRAINED = "trained_";

    /** What goes before a skill for the stat of how well someone does without trying. */
    public static final String PASSIVE = "passive_";

    /** Makes the map unchangeable. */
    public Skills {
        uses = Collections.unmodifiableSortedMap(new TreeMap<>(uses));
    }

    /**
     * What the names in the check stand for when someone tries something.
     *
     * @param bonus How good they are at it.
     * @param difficulty How hard it is.
     * @param isHelped Whether anything makes it easier.
     * @param isHurt Whether anything makes it harder.
     */
    public record Try(int bonus, int difficulty, boolean isHelped, boolean isHurt)
            implements Scope {
        /**
         * What the names stand for in a conversation.
         *
         * @param attempt What is tried there.
         */
        public Try(@NonNull ToClient.Attempt attempt) {
            this(
                    attempt.bonus(),
                    attempt.difficulty(),
                    !attempt.helps().isEmpty(),
                    !attempt.hurts().isEmpty());
        }

        @Override
        public long number(@NonNull Formula.Name name, @NonNull Dice dice) {
            return switch (name.toString()) {
                case BONUS -> (long) bonus * Formula.ONE;
                case DIFFICULTY -> (long) difficulty * Formula.ONE;
                case HELPED -> isHelped ? Formula.ONE : 0;
                case HURT -> isHurt ? Formula.ONE : 0;
                default -> 0;
            };
        }

        @Override
        public boolean has(@NonNull String role, @NonNull String tag) {
            return false;
        }

        @Override
        public boolean is(@NonNull String role, @NonNull String state) {
            return false;
        }

        @Override
        public boolean carries(@NonNull String holder, @NonNull String role) {
            return false;
        }

        @Override
        public boolean holds(@NonNull String holder, @NonNull String role) {
            return false;
        }
    }
}
