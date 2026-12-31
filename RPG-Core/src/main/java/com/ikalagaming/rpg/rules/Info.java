package com.ikalagaming.rpg.rules;

import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.State;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SequencedMap;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * What there is to tell about kinds of things. A ruleset decides which numbers and tags matter to
 * players and which texts things have, and languages say all of it.
 *
 * @param items What has to be true of a kind of thing for it to be an item, or null if none are.
 * @param listed What has to be true of a kind of thing for it to be named when someone looks
 *     around, or null if all are.
 * @param texts The kinds of texts by ID. The first is what looking at something says.
 * @param facts What the rules can say about things, by ID, in the order it is shown.
 * @param health What tells how well a thing is, or null if nothing does.
 * @param dangers The states in which it is better to stay away from a thing.
 * @param money How much money someone has at first and what coins there are, the smallest being 1,
 *     or null if there is no money.
 */
public record Info(
        Formula items,
        Formula listed,
        @NonNull SequencedMap<String, TextKind> texts,
        @NonNull SequencedMap<String, FactKind> facts,
        Health health,
        @NonNull Set<State> dangers,
        Number money) {

    /** Nothing to tell. */
    public static final Info NONE =
            new Info(
                    null, null, new LinkedHashMap<>(), new LinkedHashMap<>(), null, Set.of(), null);

    /** Makes the maps unchangeable. */
    public Info {
        dangers = Set.copyOf(dangers);
        texts = Collections.unmodifiableSequencedMap(new LinkedHashMap<>(texts));
        facts = Collections.unmodifiableSequencedMap(new LinkedHashMap<>(facts));
    }

    /**
     * The pool everyone can see of everything, and is told about when it changes.
     *
     * @param pool The pool, such as hit points.
     * @param say The ID of the message for how much of it is lost.
     * @param colors Colors by what was done to a thing that took some, as {@code 0xRRGGBB}.
     */
    public record Health(
            @NonNull String pool, @NonNull String say, @NonNull SortedMap<String, Integer> colors) {
        /** Makes the map unchangeable. */
        public Health {
            colors = Collections.unmodifiableSortedMap(new TreeMap<>(colors));
        }
    }

    /** Where a fact is shown, from the top of a card to its end. */
    public enum Place {
        /** Under the name. */
        SUBTITLE,
        /** What matters most, big. */
        MAIN,
        /** What else is special about it. */
        TRAITS,
        /** What kind of item it is, after the texts. */
        TYPE,
        /** What it weighs and the like, at the end. */
        FOOTER
    }

    /** What kind of text something is, for how it looks. */
    public enum Style {
        /** It says what the thing is. */
        PLAIN,
        /** It sets a mood, such as a joke or something ominous. */
        FLAVOR
    }

    /**
     * A kind of text about things, which each language writes.
     *
     * @param id What it is called.
     * @param isNeeded Whether every item has to have it.
     * @param hasRemarks Whether what is to be seen of the thing is told after it.
     * @param style What it is for.
     */
    public record TextKind(
            @NonNull String id, boolean isNeeded, boolean hasRemarks, @NonNull Style style) {}

    /**
     * Something the rules say about things.
     *
     * @param id What it is called.
     * @param place Where it is shown.
     * @param test What has to be true of the kind of thing, or null.
     * @param numbers Its numbers, by name.
     * @param tag There is one fact for each tag right under this that the thing has. Null if it
     *     isn't about tags.
     * @param otherwise The tag for items that have none of those, or null for no fact.
     */
    public record FactKind(
            @NonNull String id,
            @NonNull Place place,
            Formula test,
            @NonNull SortedMap<String, Number> numbers,
            String tag,
            String otherwise) {
        /** Makes the map unchangeable. */
        public FactKind {
            numbers = Collections.unmodifiableSortedMap(new TreeMap<>(numbers));
        }
    }

    /**
     * A number in a fact.
     *
     * @param name What {@link Rules#number} calls it.
     * @param units How much each unit is, in thousandths, the biggest first. Empty for a plain
     *     number.
     */
    public record Number(@NonNull String name, @NonNull SequencedMap<String, Long> units) {
        /** Makes the map unchangeable. */
        public Number {
            units = Collections.unmodifiableSequencedMap(new LinkedHashMap<>(units));
        }
    }

    /**
     * Whether a kind of thing is an item.
     *
     * @param rules The rules this belongs to.
     * @param kind The kind of thing.
     * @return True if it is.
     */
    boolean isItem(@NonNull Rules rules, @NonNull Blueprint kind) {
        return items != null && kind.canBeMade() && items.isTrue(rules.scope(kind));
    }

    /**
     * Whether a kind of thing is named when someone looks around, rather than being part of the
     * scenery.
     *
     * @param rules The rules this belongs to.
     * @param kind The kind of thing.
     * @return True if it is.
     */
    boolean isListed(@NonNull Rules rules, @NonNull Blueprint kind) {
        return listed == null || listed.isTrue(rules.scope(kind));
    }

    /**
     * What the rules say about a kind of thing.
     *
     * @param rules The rules this belongs to.
     * @param kind The kind of thing, which isn't abstract.
     * @return The facts, in the order they are shown.
     */
    List<Fact> of(@NonNull Rules rules, @NonNull Blueprint kind) {
        final List<Fact> out = new ArrayList<>();
        for (FactKind fact : facts.values()) {
            if (fact.test() != null && !fact.test().isTrue(rules.scope(kind))) {
                continue;
            }
            final SortedMap<String, Fact.Amount> amounts = new TreeMap<>();
            fact.numbers()
                    .forEach((name, number) -> amounts.put(name, amount(rules, kind, number)));
            if (fact.tag() == null) {
                out.add(new Fact(fact.id(), fact.place(), null, amounts));
                continue;
            }
            final List<String> tags = rules.tagsUnder(fact.tag(), kind);
            if (tags.isEmpty() && fact.otherwise() != null && isItem(rules, kind)) {
                out.add(new Fact(fact.id(), fact.place(), fact.otherwise(), amounts));
            }
            tags.forEach(tag -> out.add(new Fact(fact.id(), fact.place(), tag, amounts)));
        }
        return out;
    }

    /**
     * How much money is in coins.
     *
     * @param amount How much, in the smallest coin.
     * @return How many of each coin that is, the biggest first. Empty if there is no money.
     */
    public List<Fact.Count> coins(int amount) {
        return money == null ? List.of() : units(money, (long) amount * Formula.ONE);
    }

    private static Fact.Amount amount(
            @NonNull Rules rules, @NonNull Blueprint kind, @NonNull Number number) {
        final long most = rules.number(kind, number.name(), Dice.MOST);
        return new Fact.Amount(
                rules.number(kind, number.name(), Dice.LEAST),
                most,
                rules.dice(kind, number.name()),
                units(number, most));
    }

    private static List<Fact.Count> units(@NonNull Number number, long amount) {
        final List<Fact.Count> units = new ArrayList<>();
        long left = amount;
        for (Map.Entry<String, Long> unit : number.units().entrySet()) {
            final long count = left / unit.getValue();
            left -= count * unit.getValue();
            if (count > 0) {
                units.add(new Fact.Count(unit.getKey(), Math.toIntExact(count)));
            }
        }
        if (units.isEmpty() && !number.units().isEmpty()) {
            units.add(new Fact.Count(number.units().lastEntry().getKey(), 0));
        }
        return units;
    }
}
