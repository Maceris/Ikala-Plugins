package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.rules.Dice;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.rules.Hands;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.talk.Consequence;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.SequencedMap;
import java.util.Set;
import java.util.TreeMap;

/**
 * Has come true what comes of something said: things and money change hands, quests go on and
 * people start to fight. It can also tell beforehand whether something can.
 */
@Slf4j
@RequiredArgsConstructor
final class Consequences {

    /** The playthrough. */
    private final GameState state;

    /** What is around characters. */
    private final Surroundings surroundings;

    /** Told what changes hands. */
    private final Party party;

    /** Puts things into hands, and people into states. */
    private final Happenings happenings;

    /** Keeps quests and what is remembered. */
    private final Stories stories;

    /** Has people fight. */
    private final Fights fights;

    /** Has the clock wait for that. */
    private final Turns turns;

    /**
     * Those in a conversation.
     *
     * @param names Finds who has a role, and how things are for them.
     * @param all Everyone, the one who talks first.
     */
    record People(@NonNull Names names, @NonNull List<Long> all) {
        /** Makes the list unchangeable. */
        People {
            all = List.copyOf(all);
        }
    }

    /**
     * What several consequences in a row would change, which finds out whether they can happen
     * without any of them happening.
     */
    final class Plan {
        private final Map<Long, Long> money = new HashMap<>();
        private final Map<Long, Long> weights = new HashMap<>();
        private final Set<Long> moved = new HashSet<>();

        /** Who gets something, and so may have too much to carry. */
        private final Set<Long> getters = new HashSet<>();

        /**
         * One that starts where this is, to try something else.
         *
         * @return The plan.
         */
        Plan copy() {
            final Plan out = new Plan();
            out.money.putAll(money);
            out.weights.putAll(weights);
            out.moved.addAll(moved);
            out.getters.addAll(getters);
            return out;
        }

        /**
         * Have someone pay, if they can.
         *
         * @param from Who, or null if the money comes from nowhere.
         * @param to Who gets it.
         * @param amount How much.
         * @return The ID of the message about why that can't be, or null if it can.
         */
        String pay(People people, Long from, long to, int amount) {
            if (to == Names.NOBODY || from != null && from == Names.NOBODY) {
                return MessageIds.TRADE_CANNOT;
            }
            if (from != null) {
                final long left =
                        Purse.of(state, from).amount() + money.getOrDefault(from, 0L) - amount;
                if (left < 0) {
                    return people.all().getFirst().equals(from)
                            ? MessageIds.TRADE_TOO_POOR
                            : MessageIds.TRADE_CANNOT;
                }
                money.merge(from, (long) -amount, Long::sum);
            }
            money.merge(to, (long) amount, Long::sum);
            return null;
        }

        /**
         * Add something more.
         *
         * @param people Who is there.
         * @param what What.
         * @return The ID of the message about why that can't be, or null if it can.
         */
        String add(@NonNull People people, @NonNull Consequence what) {
            return switch (what) {
                case Consequence.Give(List<Consequence.Gift> gifts) -> give(people, gifts);
                case Consequence.Move(List<Consequence.Handover> things) -> {
                    for (Consequence.Handover one : things) {
                        if (move(people, one) == Names.NOBODY) {
                            yield MessageIds.TRADE_CANNOT;
                        }
                    }
                    yield null;
                }
                case Consequence.Pay pay ->
                        pay(
                                people,
                                pay.from() == null ? null : people.names().entity(pay.from()),
                                people.names().entity(pay.to()),
                                amount(people, pay.amount()));
                default -> null;
            };
        }

        private String give(@NonNull People people, @NonNull List<Consequence.Gift> gifts) {
            final Rules rules = state.getPacks().rules();
            for (Consequence.Gift gift : gifts) {
                final long to = people.names().entity(gift.to());
                if (to == Names.NOBODY || !state.canHold(Relation.HELD_BY, to)) {
                    return MessageIds.TRADE_CANNOT;
                }
                final Blueprint kind = state.getPacks().blueprint(gift.kind());
                if (rules.hands() != null) {
                    weights.merge(to, rules.hands().weight(rules, kind) * gift.count(), Long::sum);
                }
                getters.add(to);
            }
            return null;
        }

        /**
         * Have something change hands, if someone else has it.
         *
         * @param people Who is there.
         * @param what What.
         * @return The thing, or {@link Names#NOBODY} if it can't.
         */
        long move(@NonNull People people, @NonNull Consequence.Handover what) {
            final long to = people.names().entity(what.to());
            if (to == Names.NOBODY || !state.canHold(what.relation(), to)) {
                return Names.NOBODY;
            }
            for (long from : people.all()) {
                final long thing = from == to ? Names.NOBODY : find(from, what.kind());
                if (thing != Names.NOBODY) {
                    moved.add(thing);
                    getters.add(to);
                    weights.merge(from, -surroundings.weight(thing), Long::sum);
                    weights.merge(to, surroundings.weight(thing), Long::sum);
                    return thing;
                }
            }
            return Names.NOBODY;
        }

        private long find(long holder, @NonNull String kind) {
            for (long thing : surroundings.sorted(new ArrayList<>(state.on(holder)))) {
                if (moved.contains(thing)) {
                    continue;
                }
                final long out = stories.isKind(thing, kind) ? thing : find(thing, kind);
                if (out != Names.NOBODY) {
                    return out;
                }
            }
            return Names.NOBODY;
        }

        /**
         * Whether everyone can carry what they have in the end.
         *
         * @param people Who is there.
         * @return The ID of the message about why not, or null if so.
         */
        String finish(@NonNull People people) {
            final Rules rules = state.getPacks().rules();
            final Hands hands = rules.hands();
            for (long who : getters) {
                final long limit = hands == null ? 0 : hands.limit(rules, state.blueprint(who));
                if (limit > 0
                        && surroundings.carried(who) + weights.getOrDefault(who, 0L) > limit) {
                    return people.all().getFirst() == who
                            ? MessageIds.TRADE_TOO_HEAVY
                            : MessageIds.TRADE_CANNOT;
                }
            }
            return null;
        }
    }

    /**
     * How much money a formula comes to.
     *
     * @param people Who is there.
     * @param amount The formula.
     * @return The amount, in the smallest coin.
     */
    static int amount(@NonNull People people, @NonNull Formula amount) {
        return (int)
                Math.clamp(
                        Math.floorDiv(amount.value(people.names(), Dice.MOST), Formula.ONE),
                        0,
                        Integer.MAX_VALUE);
    }

    /**
     * Have something come true. What can't is left out.
     *
     * @param people Who is there.
     * @param what What. Scripts are for others to run.
     */
    void carryOut(@NonNull People people, @NonNull Consequence what) {
        final Names names = people.names();
        final long who = people.all().getFirst();
        final Plan plan = new Plan();
        switch (what) {
            case Consequence.SetQuest(String quest, String to) -> stories.move(who, quest, to);
            case Consequence.Remember(String memory) -> stories.remember(who, memory);
            case Consequence.Introduce(String role) -> {
                if (names.entity(role) != Names.NOBODY) {
                    stories.introduce(names.entity(role));
                }
            }
            case Consequence.Attitude(var changes) ->
                    changes.forEach(
                            (role, change) -> {
                                if (names.entity(role) != Names.NOBODY) {
                                    stories.please(names.entity(role), who, change);
                                }
                            });
            case Consequence.SetState(String role, var now) -> {
                if (names.entity(role) != Names.NOBODY) {
                    happenings.set(who, names.entity(role), now);
                    stories.refresh();
                }
            }
            case Consequence.Give(List<Consequence.Gift> gifts) -> {
                if (isPossible(plan.add(people, what), what)) {
                    give(people, gifts);
                }
            }
            case Consequence.Move(List<Consequence.Handover> things) -> {
                final Map<Long, SequencedMap<String, Integer>> got = new TreeMap<>();
                for (Consequence.Handover one : things) {
                    final long thing = plan.move(people, one);
                    if (isPossible(thing == Names.NOBODY ? MessageIds.TRADE_CANNOT : null, what)) {
                        final long to = names.entity(one.to());
                        happenings.hand(thing, one.relation(), to);
                        count(got, to, state.blueprint(thing).id(), 1);
                    }
                }
                tellGot(got);
            }
            case Consequence.Pay pay ->
                    pay(
                            people,
                            pay.from() == null ? null : names.entity(pay.from()),
                            names.entity(pay.to()),
                            amount(people, pay.amount()));
            case Consequence.Fight(List<String> roles) ->
                    roles.stream()
                            .map(names::entity)
                            .filter(one -> one != Names.NOBODY && !surroundings.isHelpless(one))
                            .forEach(one -> fight(one, who));
            case Consequence.Trade(String role) -> trade(who, names.entity(role));
            case Consequence.Run run -> throw new IllegalArgumentException("Not run here: " + run);
        }
    }

    /** Trading is something to do like any other, so it ends when they do something else. */
    private void trade(long who, long with) {
        if (with != Names.NOBODY) {
            state.attach(Parts.ORDERS, who, Orders.only(new Step.Trade(surroundings.id(with))));
        }
    }

    private void fight(long who, long whom) {
        fights.start(who, whom);
        final Control control = state.get(Parts.CONTROL, whom);
        if (control != null) {
            turns.start(whom, control.player());
        }
    }

    private static boolean isPossible(String reason, @NonNull Consequence what) {
        if (reason != null) {
            log.warn("Couldn't {}: {}", what, reason);
        }
        return reason == null;
    }

    private static void count(
            @NonNull Map<Long, SequencedMap<String, Integer>> got,
            long who,
            @NonNull String kind,
            int count) {
        got.computeIfAbsent(who, one -> new TreeMap<>()).merge(kind, count, Integer::sum);
    }

    private void give(@NonNull People people, @NonNull List<Consequence.Gift> gifts) {
        final Map<Long, SequencedMap<String, Integer>> got = new TreeMap<>();
        for (Consequence.Gift gift : gifts) {
            final long to = people.names().entity(gift.to());
            for (int i = 0; i < gift.count(); ++i) {
                happenings.hand(state.make(gift.kind(), state.whereIs(to)), Relation.HELD_BY, to);
            }
            count(got, to, gift.kind(), gift.count());
        }
        tellGot(got);
    }

    private void tellGot(@NonNull Map<Long, SequencedMap<String, Integer>> got) {
        got.forEach(
                (who, kinds) ->
                        party.tellAround(
                                who, who, MessageIds.TRADE_GOT, List.of(MessageIds.goods(kinds))));
        stories.refresh();
    }

    /**
     * Have someone pay, and tell those around.
     *
     * @param people Who is there.
     * @param from Who pays, or null if the money comes from nowhere.
     * @param to Who gets it.
     * @param amount How much.
     */
    void pay(@NonNull People people, Long from, long to, int amount) {
        final String reason = new Plan().pay(people, from, to, amount);
        if (reason != null) {
            log.warn("Nobody could pay {}: {}", amount, reason);
            return;
        }
        if (amount == 0) {
            return;
        }
        if (from != null) {
            state.attach(Parts.MONEY, from, Purse.of(state, from).plus(-amount));
        }
        state.attach(Parts.MONEY, to, Purse.of(state, to).plus(amount));
        final boolean isPaying = from != null && state.get(Parts.CONTROL, from) != null;
        final long about = isPaying ? from : to;
        party.tellAround(
                about,
                about,
                isPaying ? MessageIds.TRADE_PAID : MessageIds.TRADE_EARNED,
                List.of(new ToClient.Value(MessageIds.MONEY, Integer.toString(amount))));
    }
}
