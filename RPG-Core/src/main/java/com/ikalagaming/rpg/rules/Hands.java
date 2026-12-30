package com.ikalagaming.rpg.rules;

import com.ikalagaming.rpg.content.Blueprint;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

/**
 * How much creatures can have in their hands. What doesn't fit is put away, which is still on them.
 *
 * @param room How many hands someone has.
 * @param takes How many of them a thing takes.
 * @param keep How much a thing should stay in hand when something else needs room, or null if they
 *     are all the same. What has the least is put away first.
 * @param apply What is done to what is put away, for rules to answer, or null for nothing.
 * @param weighs How much a thing adds to what someone carries, or null if that isn't limited.
 * @param most How much of that someone can carry, or null if it isn't limited.
 */
public record Hands(
        @NonNull Formula room,
        @NonNull Formula takes,
        Formula keep,
        String apply,
        Formula weighs,
        Formula most) {

    /**
     * What has to be put away for someone to hold no more than they can.
     *
     * @param <T> What stands for a thing.
     * @param rules The rules these are part of.
     * @param holder What kind of creature it is.
     * @param held What it would have in its hands.
     * @param kind Tells what kind of thing each is.
     * @param last What goes last, whatever it is, or null.
     * @return What doesn't fit, nothing if all of it does.
     */
    public <T> List<T> tooMuch(
            @NonNull Rules rules,
            @NonNull Blueprint holder,
            @NonNull List<T> held,
            @NonNull Function<T, Blueprint> kind,
            T last) {
        long over =
                held.stream().mapToLong(one -> of(rules, takes, kind.apply(one))).sum()
                        - of(rules, room, holder);
        final List<T> order = new ArrayList<>(held);
        order.sort(
                Comparator.comparing((T one) -> one.equals(last))
                        .thenComparing(
                                one -> keep == null ? 0L : of(rules, keep, kind.apply(one))));
        final List<T> out = new ArrayList<>();
        for (T one : order) {
            if (over <= 0) {
                break;
            }
            final long less = of(rules, takes, kind.apply(one));
            if (less > 0) {
                out.add(one);
                over -= less;
            }
        }
        return out;
    }

    /**
     * How many things someone could take in hand besides what they hold.
     *
     * @param rules The rules these are part of.
     * @param holder What kind of creature it is.
     * @param held What it holds.
     * @return How many that take one hand each.
     */
    public int free(
            @NonNull Rules rules, @NonNull Blueprint holder, @NonNull List<Blueprint> held) {
        final long left =
                of(rules, room, holder)
                        - held.stream().mapToLong(kind -> of(rules, takes, kind)).sum();
        return (int) Math.max(0, left / Formula.ONE);
    }

    /**
     * How much a thing adds to what someone carries, without what is in it.
     *
     * @param rules The rules these are part of.
     * @param kind What kind of thing it is.
     * @return How much, in thousandths, or 0 if it doesn't matter.
     */
    public long weight(@NonNull Rules rules, @NonNull Blueprint kind) {
        return weighs == null ? 0 : of(rules, weighs, kind);
    }

    /**
     * How much someone can carry.
     *
     * @param rules The rules these are part of.
     * @param holder What kind of creature it is.
     * @return How much, in thousandths, or 0 if there is no limit.
     */
    public long limit(@NonNull Rules rules, @NonNull Blueprint holder) {
        return weighs == null || most == null ? 0 : of(rules, most, holder);
    }

    private static long of(
            @NonNull Rules rules, @NonNull Formula formula, @NonNull Blueprint kind) {
        return formula.value(rules.scope(kind), Dice.MOST);
    }
}
