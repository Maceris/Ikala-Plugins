package com.ikalagaming.rpg.server;

/**
 * Where the dice of a playthrough are. Saves have it, so doing the same things after loading gives
 * the same rolls.
 *
 * @param state The state of the generator.
 */
record Rolls(long state) {

    /** What the state goes up by for each number, as SplitMix64 does. */
    private static final long STEP = 0x9E3779B97F4A7C15L;

    /**
     * The dice after one more number.
     *
     * @return The dice.
     */
    Rolls next() {
        return new Rolls(state + STEP);
    }

    /**
     * The number these dice are at.
     *
     * @return Any number from 0.
     */
    long number() {
        long out = state;
        out = (out ^ out >>> 30) * 0xBF58476D1CE4E5B9L;
        out = (out ^ out >>> 27) * 0x94D049BB133111EBL;
        return (out ^ out >>> 31) >>> 1;
    }
}
