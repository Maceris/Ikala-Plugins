package com.ikalagaming.rpg.client;

import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;

/**
 * What one of the player's characters trades in, and what the player has laid out for it so far. It
 * never changes. All money is in the smallest coin.
 *
 * @param who The character.
 * @param with Whom they trade with.
 * @param attitude What the rules call what those think of the character, or null.
 * @param money How much money those have.
 * @param wares What those sell, with what it costs.
 * @param goods What the player can sell, with what they get for it.
 * @param offered What of that is laid out.
 * @param wanted What of the wares is.
 * @param pays How much money is laid out as well.
 * @param earns How much money is wanted as well.
 */
public record Bargain(
        @NonNull ThingId who,
        @NonNull ThingId with,
        String attitude,
        int money,
        @NonNull Map<ThingId, Integer> wares,
        @NonNull Map<ThingId, Integer> goods,
        @NonNull List<ThingId> offered,
        @NonNull List<ThingId> wanted,
        int pays,
        int earns) {

    /** Makes the collections unchangeable. */
    public Bargain {
        wares = Collections.unmodifiableMap(new LinkedHashMap<>(wares));
        goods = Collections.unmodifiableMap(new LinkedHashMap<>(goods));
        offered = List.copyOf(offered);
        wanted = List.copyOf(wanted);
    }

    /**
     * One that has just begun.
     *
     * @param trade What the server says about it.
     * @return It, with nothing laid out.
     */
    static Bargain of(@NonNull ToClient.Trade trade) {
        return new Bargain(
                trade.who(),
                trade.with(),
                trade.attitude(),
                trade.money(),
                prices(trade.wares()),
                prices(trade.goods()),
                List.of(),
                List.of(),
                0,
                0);
    }

    private static Map<ThingId, Integer> prices(@NonNull List<ToClient.Ware> all) {
        final Map<ThingId, Integer> out = new LinkedHashMap<>();
        all.forEach(ware -> out.put(ware.thing(), ware.price()));
        return out;
    }

    /**
     * This, after things or prices changed. If anything that was laid out is gone, such as after a
     * deal, the money is as well.
     *
     * @param trade What the server says now.
     * @return How it is now.
     */
    Bargain update(@NonNull ToClient.Trade trade) {
        final Bargain now = of(trade);
        final List<ThingId> give = kept(offered, now.goods);
        final List<ThingId> get = kept(wanted, now.wares);
        final boolean isWhole = give.equals(offered) && get.equals(wanted);
        return now.with(give, get, isWhole ? pays : 0, isWhole ? earns : 0);
    }

    private static List<ThingId> kept(
            @NonNull List<ThingId> things, @NonNull Map<ThingId, Integer> from) {
        return things.stream().filter(from::containsKey).toList();
    }

    private Bargain with(
            @NonNull List<ThingId> give, @NonNull List<ThingId> get, int paying, int earning) {
        return new Bargain(who, with, attitude, money, wares, goods, give, get, paying, earning);
    }

    /**
     * Lay something out, or take it back.
     *
     * @param thing The thing. Nothing happens if it can't be traded.
     * @param isIn Whether the first of two things is in or on the second. Whatever goes along with
     *     what is laid out isn't laid out by itself.
     * @return How it is then.
     */
    Bargain toggle(@NonNull ThingId thing, @NonNull BiPredicate<ThingId, ThingId> isIn) {
        if (goods.containsKey(thing)) {
            return with(toggled(offered, thing, isIn), wanted, pays, earns);
        }
        return wares.containsKey(thing)
                ? with(offered, toggled(wanted, thing, isIn), pays, earns)
                : this;
    }

    private static List<ThingId> toggled(
            @NonNull List<ThingId> all,
            @NonNull ThingId thing,
            @NonNull BiPredicate<ThingId, ThingId> isIn) {
        final List<ThingId> out = new ArrayList<>(all);
        if (!out.remove(thing)) {
            out.removeIf(other -> isIn.test(other, thing) || isIn.test(thing, other));
            out.add(thing);
        }
        return out;
    }

    /**
     * This with other amounts of money.
     *
     * @param paying How much is laid out.
     * @param earning How much is wanted.
     * @return How it is then.
     */
    Bargain withMoney(int paying, int earning) {
        return with(offered, wanted, Math.max(0, paying), Math.max(0, earning));
    }

    /**
     * What the things that are laid out are worth, without money.
     *
     * @return How much.
     */
    public long offeredValue() {
        return sum(offered, goods);
    }

    /**
     * What the things that are wanted cost, without money.
     *
     * @return How much.
     */
    public long wantedValue() {
        return sum(wanted, wares);
    }

    private static long sum(
            @NonNull Collection<ThingId> things, @NonNull Map<ThingId, Integer> prices) {
        return things.stream().mapToLong(thing -> prices.getOrDefault(thing, 0)).sum();
    }

    /**
     * Whether nothing is laid out at all.
     *
     * @return True if so.
     */
    public boolean isEmpty() {
        return offered.isEmpty() && wanted.isEmpty();
    }

    /**
     * This with as much money as makes both sides worth the same, whether anyone has that much or
     * not.
     *
     * @return How it is then.
     */
    public Bargain settled() {
        final long more = wantedValue() - offeredValue();
        return withMoney(amount(more), amount(-more));
    }

    /**
     * The same as far as the money goes.
     *
     * @param purse How much the character has.
     * @return How it is then.
     */
    Bargain balanced(int purse) {
        final Bargain all = settled();
        return withMoney(Math.min(all.pays, purse), Math.min(all.earns, money));
    }

    private static int amount(long value) {
        return (int) Math.clamp(value, 0, Integer.MAX_VALUE);
    }

    /**
     * Why there can't be a deal.
     *
     * @param purse How much money the character has.
     * @return The ID of the message that says so, or null if the player knows of nothing.
     */
    public String obstacle(int purse) {
        if (isEmpty()) {
            return MessageIds.TRADE_EMPTY;
        }
        if (pays > purse) {
            return MessageIds.TRADE_TOO_POOR;
        }
        if (earns > money) {
            return MessageIds.TRADE_THEY_POOR;
        }
        return offeredValue() + pays < wantedValue() + earns ? MessageIds.TRADE_TOO_LITTLE : null;
    }

    /**
     * What to ask the server for.
     *
     * @return It.
     */
    ToServer.Deal deal() {
        return new ToServer.Deal(who, offered, pays, wanted, earns);
    }

    /**
     * Only one thing for money, whatever is laid out.
     *
     * @param thing What to buy or sell.
     * @return That.
     */
    Bargain only(@NonNull ThingId thing) {
        return with(List.of(), List.of(), 0, 0).toggle(thing, (one, other) -> false).settled();
    }
}
