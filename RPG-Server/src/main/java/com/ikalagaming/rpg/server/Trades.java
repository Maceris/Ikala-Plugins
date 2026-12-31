package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.rules.Hands;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.rules.Trade;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.SequencedMap;
import java.util.Set;
import java.util.TreeMap;

/**
 * Has characters trade with people. What those have put away is for sale, and the player's other
 * characters who are close by can sell their things as well.
 */
@RequiredArgsConstructor
final class Trades {

    /** How far two who trade can be apart, in thousandths of a meter. */
    private static final int FURTHEST = 4000;

    /** How close others have to be to sell something too. */
    private static final int CLOSE = 10_000;

    /** The playthrough. */
    private final GameState state;

    /** What is around characters. */
    private final Surroundings surroundings;

    /** Told what changes hands. */
    private final Party party;

    /** Puts things into packs. */
    private final Happenings happenings;

    /** Notices what someone has now. */
    private final Stories stories;

    /** Ends conversations. */
    private final Conversations conversations;

    /** Knows who is busy. */
    private final Scripts scripts;

    /**
     * Whether a character trades with someone.
     *
     * @param who The character.
     * @param with The other.
     * @return True if so.
     */
    boolean isTrading(long who, @NonNull ThingId with) {
        final Bargain bargain = state.get(Parts.BARGAIN, who);
        return bargain != null && bargain.with().equals(with);
    }

    /**
     * Have a character trade with someone it stands next to.
     *
     * @param who The character.
     * @param with Whom to trade with.
     * @return The ID of the message about why that can't be, or null if they trade.
     */
    String start(long who, long with) {
        final ThingId partner = surroundings.id(with);
        if (!trades(who, with)) {
            return MessageIds.TRADE_NOTHING;
        }
        final boolean isTaken =
                scripts.isIn(partner)
                        || state.having(Parts.BARGAIN).stream()
                                .anyMatch(one -> one != who && isTrading(one, partner))
                        || state.having(Parts.TALK).stream()
                                .anyMatch(
                                        one -> one != who && conversations.isTalking(one, partner));
        if (isTaken) {
            return MessageIds.TALK_BUSY;
        }
        conversations.end(who, false);
        state.attach(Parts.BARGAIN, who, new Bargain(partner, null));
        return null;
    }

    /** Whether someone would trade with a character. */
    private boolean trades(long who, long with) {
        final Trade trade = state.getPacks().rules().trade();
        return trade != null
                && state.get(Parts.CONTROL, with) == null
                && state.get(Parts.FOE, with) == null
                && !surroundings.isHelpless(with)
                && trade.with().isTrue(names(who, with, Names.NOBODY));
    }

    private Names names(long who, long with, long thing) {
        return new Names(
                state,
                role ->
                        switch (role) {
                            case Rules.ACTOR -> who;
                            case Trade.TRADER -> with;
                            case Rules.SELF -> thing;
                            default -> Names.NOBODY;
                        },
                Map.of());
    }

    /**
     * Do what was offered, and end every trade that can't go on, or that a character's orders are
     * no longer about.
     */
    void pass() {
        for (long who : surroundings.sorted(state.having(Parts.BARGAIN))) {
            final ThingId partner = state.get(Parts.BARGAIN, who).with();
            final long with = state.find(partner).orElse(Names.NOBODY);
            final Orders orders = state.get(Parts.ORDERS, who);
            if (orders == null
                    || orders.steps().isEmpty()
                    || !new Step.Trade(partner).equals(orders.steps().getFirst())) {
                state.detach(Parts.BARGAIN, who);
            } else if (with == Names.NOBODY
                    || surroundings.isHelpless(who)
                    || !isWithin(who, with, FURTHEST)
                    || !trades(who, with)) {
                state.detach(Parts.BARGAIN, who);
                state.attach(Parts.ORDERS, who, orders.next());
                party.tell(
                        who,
                        MessageIds.TRADE_OVER,
                        new ToClient.Value(MessageIds.THING, partner.toString()));
            } else if (state.get(Parts.BARGAIN, who).deal() != null) {
                final ToServer.Deal deal = state.get(Parts.BARGAIN, who).deal();
                state.attach(Parts.BARGAIN, who, new Bargain(partner, null));
                deal(who, with, deal);
            }
        }
    }

    /**
     * Have a player offer to swap something, which is done with the next step of time.
     *
     * @param who The character.
     * @param deal What for what.
     */
    void offer(long who, @NonNull ToServer.Deal deal) {
        final Bargain bargain = state.get(Parts.BARGAIN, who);
        if (bargain == null) {
            party.tell(who, MessageIds.TRADE_NOBODY);
        } else {
            state.attach(Parts.BARGAIN, who, new Bargain(bargain.with(), deal));
        }
    }

    private boolean isWithin(long one, long other, int distance) {
        final Position from = state.whereIs(one);
        final Position to = state.whereIs(other);
        return from.map().equals(to.map()) && from.at().distance(to.at()) <= distance;
    }

    /** What a thing costs with everything in and on it. */
    private long price(long who, long with, long thing, boolean isAsked) {
        long out = state.getPacks().rules().trade().price(names(who, with, thing), isAsked);
        for (long other : state.on(thing)) {
            out += price(who, with, other, isAsked);
        }
        return out;
    }

    private boolean isItem(long thing) {
        return state.getPacks().rules().isItem(state.blueprint(thing));
    }

    /** What someone has for sale. What they hold or wear is their own. */
    private List<Long> wares(long with) {
        final List<Long> out = new ArrayList<>(state.on(with));
        out.removeIf(
                thing ->
                        state.get(GameState.HELD, thing).relation() != Relation.CARRIED_BY
                                || !isItem(thing));
        return surroundings.sorted(out);
    }

    /** What a character and the player's others close by have on them, and what is in that. */
    private List<Long> goods(long who) {
        final List<Long> out = new ArrayList<>();
        for (long one : sellers(who)) {
            addGoods(one, out);
        }
        return out;
    }

    private void addGoods(long holder, @NonNull List<Long> out) {
        for (long thing : surroundings.sorted(new ArrayList<>(state.on(holder)))) {
            if (isItem(thing)) {
                out.add(thing);
            }
            addGoods(thing, out);
        }
    }

    private List<Long> sellers(long who) {
        final String player = state.get(Parts.CONTROL, who).player();
        final List<Long> out = new ArrayList<>(List.of(who));
        for (long other : party.of(player)) {
            if (other != who && isWithin(who, other, CLOSE)) {
                out.add(other);
            }
        }
        return out;
    }

    /**
     * What the characters of a player trade in.
     *
     * @param player The player.
     * @return One for each who does.
     */
    List<ToClient.Trade> of(@NonNull String player) {
        final List<ToClient.Trade> out = new ArrayList<>();
        for (long who : party.of(player)) {
            final Bargain bargain = state.get(Parts.BARGAIN, who);
            final long with =
                    bargain == null
                            ? Names.NOBODY
                            : state.find(bargain.with()).orElse(Names.NOBODY);
            if (with != Names.NOBODY) {
                out.add(
                        new ToClient.Trade(
                                surroundings.id(who),
                                bargain.with(),
                                state.getPacks()
                                        .rules()
                                        .manners()
                                        .attitude(stories.attitude(with, who)),
                                Purse.of(state, with).amount(),
                                priced(who, with, wares(with), true),
                                priced(who, with, goods(who), false)));
            }
        }
        return out;
    }

    private List<ToClient.Ware> priced(
            long who, long with, @NonNull List<Long> things, boolean isAsked) {
        return things.stream()
                .map(
                        thing ->
                                new ToClient.Ware(
                                        surroundings.id(thing),
                                        clamp(price(who, with, thing, isAsked))))
                .toList();
    }

    private static int clamp(long amount) {
        return (int) Math.clamp(amount, 0, Integer.MAX_VALUE);
    }

    /**
     * Swap things and money, if both sides can and the other thinks it is worth it. Otherwise the
     * player is told why not.
     *
     * @param who The character.
     * @param with Whom it trades with.
     * @param deal What for what.
     */
    private void deal(long who, long with, @NonNull ToServer.Deal deal) {
        final String partner = surroundings.id(with).toString();
        final List<Long> gives = find(deal.gives(), goods(who));
        final List<Long> gets = find(deal.gets(), wares(with));
        final String reason = whyNot(who, with, deal, gives, gets);
        if (reason != null) {
            party.tell(who, reason, new ToClient.Value(MessageIds.THING, partner));
            return;
        }
        final Map<Long, SequencedMap<String, Integer>> given = new TreeMap<>();
        for (long thing : gives) {
            count(given, holder(thing), thing);
            happenings.hand(thing, Relation.CARRIED_BY, with);
        }
        final Map<Long, SequencedMap<String, Integer>> got = new TreeMap<>();
        for (long thing : gets) {
            count(got, who, thing);
            happenings.hand(thing, Relation.CARRIED_BY, who);
        }
        final int more = deal.earns() - deal.pays();
        if (more != 0) {
            state.attach(Parts.MONEY, who, Purse.of(state, who).plus(more));
            state.attach(Parts.MONEY, with, Purse.of(state, with).plus(-more));
        }
        given.forEach(
                (one, kinds) ->
                        party.tellAround(
                                one,
                                one,
                                MessageIds.TRADE_GAVE,
                                List.of(
                                        new ToClient.Value(MessageIds.THING, partner),
                                        MessageIds.goods(kinds))));
        if (more != 0) {
            party.tellAround(
                    who,
                    who,
                    more < 0 ? MessageIds.TRADE_PAID : MessageIds.TRADE_EARNED,
                    List.of(
                            new ToClient.Value(
                                    MessageIds.MONEY, Integer.toString(Math.abs(more)))));
        }
        got.forEach(
                (one, kinds) ->
                        party.tellAround(
                                one, one, MessageIds.TRADE_GOT, List.of(MessageIds.goods(kinds))));
        stories.refresh();
    }

    /**
     * Find things by what they are called.
     *
     * @param ids What they are called.
     * @param from Those it can be.
     * @return The things, or null if one isn't there, is meant twice, or is in another.
     */
    private List<Long> find(@NonNull List<ThingId> ids, @NonNull List<Long> from) {
        final Set<Long> there = new HashSet<>(from);
        final List<Long> out = new ArrayList<>();
        for (ThingId id : ids) {
            final long thing = state.find(id).orElse(Names.NOBODY);
            if (!there.remove(thing)) {
                return null;
            }
            out.add(thing);
        }
        final boolean isNested =
                out.stream()
                        .anyMatch(
                                thing ->
                                        state.holding(thing).stream()
                                                .anyMatch(held -> out.contains(held.holder())));
        return isNested ? null : out;
    }

    private String whyNot(
            long who, long with, @NonNull ToServer.Deal deal, List<Long> gives, List<Long> gets) {
        if (gives == null || gets == null || deal.pays() < 0 || deal.earns() < 0) {
            return MessageIds.TRADE_CANNOT;
        }
        if (gives.isEmpty() && gets.isEmpty()) {
            return MessageIds.TRADE_EMPTY;
        }
        if (deal.pays() > Purse.of(state, who).amount()) {
            return MessageIds.TRADE_TOO_POOR;
        }
        if (deal.earns() > Purse.of(state, with).amount()) {
            return MessageIds.TRADE_THEY_POOR;
        }
        final long offered =
                deal.pays()
                        + gives.stream().mapToLong(thing -> price(who, with, thing, false)).sum();
        final long wanted =
                deal.earns()
                        + gets.stream().mapToLong(thing -> price(who, with, thing, true)).sum();
        if (offered < wanted) {
            return MessageIds.TRADE_TOO_LITTLE;
        }
        final Rules rules = state.getPacks().rules();
        final Hands hands = rules.hands();
        final long limit = hands == null ? 0 : hands.limit(rules, state.blueprint(who));
        final long more =
                gets.stream().mapToLong(surroundings::weight).sum()
                        - gives.stream()
                                .filter(thing -> holder(thing) == who)
                                .mapToLong(surroundings::weight)
                                .sum();
        return limit > 0 && more > 0 && surroundings.carried(who) + more > limit
                ? MessageIds.TRADE_TOO_HEAVY
                : null;
    }

    /** Whoever has a thing on them, however many things it is in. */
    private long holder(long thing) {
        return state.holding(thing).getLast().holder();
    }

    private void count(
            @NonNull Map<Long, SequencedMap<String, Integer>> all, long who, long thing) {
        final Blueprint kind = state.blueprint(thing);
        all.computeIfAbsent(who, one -> new TreeMap<>()).merge(kind.id(), 1, Integer::sum);
    }
}
