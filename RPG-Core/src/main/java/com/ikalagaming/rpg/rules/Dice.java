package com.ikalagaming.rpg.rules;

/** Something that rolls dice. */
@FunctionalInterface
public interface Dice {

    /** Dice that always show their highest side, for asking what is possible at all. */
    Dice MOST = sides -> sides;

    /** Dice that always show a 1. */
    Dice LEAST = sides -> 1;

    /**
     * Roll one.
     *
     * @param sides How many sides it has, at least 1.
     * @return The side, from 1.
     */
    int roll(int sides);
}
