package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.TurnRules;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.rules.ActionKind;
import com.ikalagaming.rpg.rules.Dice;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.state.GameState;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.LongConsumer;

/**
 * Has creatures attack someone after words didn't help. They keep at it until one of the two can't
 * go on or they lose sight of each other.
 */
@RequiredArgsConstructor
final class Fights {

    /** How many steps of time are between tries to get to someone. */
    private static final int RETRY = 20;

    /** The playthrough. */
    private final GameState state;

    /** What is around characters. */
    private final Surroundings surroundings;

    /** Knows what fits an action. */
    private final Happenings happenings;

    /** Has a creature know what is around it, and be able to do things. */
    private final LongConsumer awaken;

    /**
     * Have a creature attack someone.
     *
     * @param who The creature.
     * @param whom Whom.
     */
    void start(long who, long whom) {
        awaken.accept(who);
        state.attach(Parts.ORDERS, who, Orders.NONE);
        state.attach(Parts.FOE, who, new Foe(surroundings.id(whom)));
    }

    /**
     * Whether a creature is after anyone.
     *
     * @param who The creature.
     * @return True if so.
     */
    boolean isFighting(long who) {
        return state.get(Parts.FOE, who) != null;
    }

    /**
     * Have everyone who fights and has nothing to do attack once more.
     *
     * @param time Which step of time it is.
     */
    void pass(long time) {
        for (long who : surroundings.sorted(state.having(Parts.FOE))) {
            final Foe foe = state.get(Parts.FOE, who);
            final long whom = state.find(foe.whom()).orElse(Names.NOBODY);
            if (whom == Names.NOBODY
                    || surroundings.isHelpless(who)
                    || surroundings.isHelpless(whom)
                    || !state.whereIs(who).map().equals(state.whereIs(whom).map())
                    || state.get(Parts.KNOWLEDGE, who).view(foe.whom()) == null) {
                state.detach(Parts.FOE, who);
                state.attach(Parts.ORDERS, who, Orders.NONE);
            } else if (time % RETRY == 0 && state.get(Parts.ORDERS, who).steps().isEmpty()) {
                state.attach(Parts.ORDERS, who, Orders.only(attack(who, whom, foe)));
            }
        }
    }

    private Step attack(long who, long whom, @NonNull Foe foe) {
        final TurnRules turns = state.getPacks().definitions().turns();
        final ActionKind action = state.getPacks().rules().actions().get(turns.attack());
        long weapon = who;
        long best = value(action, who, whom, who);
        final List<Long> held = surroundings.sorted(new ArrayList<>(state.on(who)));
        held.removeIf(
                one ->
                        state.get(GameState.HELD, one).relation() != Relation.HELD_BY
                                || action.instrument() != null
                                        && !happenings.fits(action.instrument(), one));
        for (long one : held) {
            final long value = value(action, who, whom, one);
            if (value > best) {
                weapon = one;
                best = value;
            }
        }
        return new Step.Act(
                action.id(), foe.whom(), weapon == who ? null : surroundings.id(weapon));
    }

    /** How good something is to attack with, where bare hands are only better than nothing. */
    private long value(@NonNull ActionKind action, long who, long whom, long instrument) {
        if (action.best() == null) {
            return 0;
        }
        final Names names =
                new Names(
                        state,
                        role ->
                                switch (role) {
                                    case Rules.ACTOR -> who;
                                    case Rules.INSTRUMENT -> instrument;
                                    default -> whom;
                                },
                        Map.of());
        return action.best().value(names, Dice.MOST);
    }
}
