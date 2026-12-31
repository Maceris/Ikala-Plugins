package com.ikalagaming.rpg.rules;

import lombok.NonNull;

import java.util.Set;

/**
 * Who buys and sells things, and what they cost. Prices are in the smallest coin.
 *
 * @param with Whether someone, called {@link #TRADER}, trades with the actor.
 * @param asks What a trader wants for a thing, called {@link Rules#SELF}.
 * @param gives What a trader gives for a thing.
 */
public record Trade(@NonNull Formula with, @NonNull Formula asks, @NonNull Formula gives) {

    /** What formulas call whoever is traded with. */
    public static final String TRADER = "trader";

    /** Whom it can matter for if someone trades. */
    static final Set<String> PEOPLE = Set.of(Rules.ACTOR, TRADER);

    /** Whom and what a price can be about. */
    static final Set<String> PRICED = Set.of(Rules.ACTOR, TRADER, Rules.SELF);

    /**
     * What a trader wants for something, or gives for it.
     *
     * @param scope Knows whom and what it is about.
     * @param isAsked Whether the trader sells it, rather than buys it.
     * @return The price, in the smallest coin. Fractions of one are for nobody.
     */
    public int price(@NonNull Scope scope, boolean isAsked) {
        return (int)
                Math.clamp(
                        Math.floorDiv(
                                (isAsked ? asks : gives).value(scope, Dice.MOST), Formula.ONE),
                        0,
                        Integer.MAX_VALUE);
    }
}
