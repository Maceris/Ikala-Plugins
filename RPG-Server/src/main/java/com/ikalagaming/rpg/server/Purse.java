package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.rules.Dice;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.rules.Info;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.state.GameState;

import lombok.NonNull;

/**
 * How much money someone has.
 *
 * @param amount The amount, in the smallest coin.
 */
record Purse(int amount) {

    /** No money. */
    static final Purse EMPTY = new Purse(0);

    /**
     * What someone has.
     *
     * @param state The playthrough.
     * @param who Who.
     * @return It. Before anything changed it, that is what the rules say they start with.
     */
    static Purse of(@NonNull GameState state, long who) {
        final Purse out = state.get(Parts.MONEY, who);
        final Rules rules = state.getPacks().rules();
        final Info.Number money = rules.info().money();
        if (out != null || money == null) {
            return out == null ? EMPTY : out;
        }
        final long first = rules.number(state.blueprint(who), money.name(), Dice.MOST);
        return new Purse((int) Math.clamp(Math.floorDiv(first, Formula.ONE), 0, Integer.MAX_VALUE));
    }

    /**
     * This with more or less in it.
     *
     * @param more How much more.
     * @return What there is then.
     */
    Purse plus(int more) {
        return new Purse((int) Math.clamp((long) amount + more, 0, Integer.MAX_VALUE));
    }
}
