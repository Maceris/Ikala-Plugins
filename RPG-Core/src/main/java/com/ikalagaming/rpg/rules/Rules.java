package com.ikalagaming.rpg.rules;

import com.ikalagaming.content.Tag;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.Definitions;
import com.ikalagaming.rpg.content.Size;

import lombok.NonNull;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * How things work, as packs say it. The engine knows none of the names in here: that there are hit
 * points, and what happens without any, is up to a ruleset.
 *
 * @param definitions What there is.
 * @param stats The numbers things have, by name.
 * @param sizes How big things can be, the smallest first. Empty if no pack says.
 * @param properties The numbers each blueprint says itself or has from its material.
 * @param checks The checks by ID.
 * @param actions The actions by ID.
 * @param rules The rules, those of packs that load later last.
 * @param info What there is to tell about things.
 * @param hands How much creatures can hold, or null if there is no end to it.
 * @param skills What people can be good at, or null if there is no such thing.
 * @param trade Who buys and sells, or null if nobody does.
 * @param manners What people think of each other, and how they speak.
 * @param hiding How creatures go unnoticed, or null if they can't.
 */
public record Rules(
        @NonNull Definitions definitions,
        @NonNull SortedMap<String, Stat> stats,
        @NonNull List<SizeClass> sizes,
        @NonNull SortedMap<String, Map<String, Formula>> properties,
        @NonNull SortedMap<String, Check> checks,
        @NonNull SortedMap<String, ActionKind> actions,
        @NonNull List<Rule> rules,
        @NonNull Info info,
        Hands hands,
        Skills skills,
        Trade trade,
        @NonNull Manners manners,
        Hiding hiding) {

    /** Who does something. */
    public static final String ACTOR = "actor";

    /** What it is done with. */
    public static final String INSTRUMENT = "instrument";

    /** What it is done to. */
    public static final String PATIENT = "patient";

    /** The thing whose stat is worked out. */
    public static final String SELF = "self";

    /** What goes before a pool's name for how much it is when full. */
    public static final String FULL = "full_";

    /**
     * What goes before a stat's name for the sum of it over everything a thing has on or in it, in
     * its hands or on its body. Only what is happening can be asked about it, not a kind of thing.
     */
    public static final String CARRIED = "carried_";

    /** In a rule for each round, for how many rounds the thing has been in the state. */
    public static final String ROUNDS = "rounds";

    /** What goes before a number of the size a thing has. */
    public static final String SIZE = "size.";

    /** The longest side of a thing, in meters. */
    public static final String LONGEST = "longest";

    /** How high a thing is, in meters. */
    public static final String HEIGHT = "height";

    /** How much floor a thing covers, or how much of a wall an opening does, in square meters. */
    public static final String AREA = "area";

    /** The numbers that come from how big a thing is. */
    static final Set<String> MEASURES = Set.of(LONGEST, HEIGHT, AREA);

    /** A circle's area by the square of its radius, in thousandths. */
    private static final long PI = 3142;

    /** Makes the collections unchangeable. */
    public Rules {
        stats = Collections.unmodifiableSortedMap(new TreeMap<>(stats));
        sizes = List.copyOf(sizes);
        properties = Collections.unmodifiableSortedMap(new TreeMap<>(properties));
        checks = Collections.unmodifiableSortedMap(new TreeMap<>(checks));
        actions = Collections.unmodifiableSortedMap(new TreeMap<>(actions));
        rules = List.copyOf(rules);
    }

    /**
     * No rules at all.
     *
     * @param definitions What there is.
     * @return The rules.
     */
    public static Rules none(@NonNull Definitions definitions) {
        return new Rules(
                definitions,
                Collections.emptySortedMap(),
                List.of(),
                Collections.emptySortedMap(),
                Collections.emptySortedMap(),
                Collections.emptySortedMap(),
                List.of(),
                Info.NONE,
                null,
                null,
                null,
                Manners.NONE,
                null);
    }

    /**
     * Whether something is a pool.
     *
     * @param name The name of a stat.
     * @return True if it can go down.
     */
    public boolean isPool(@NonNull String name) {
        return stats.containsKey(name) && stats.get(name).isPool();
    }

    /**
     * Every number a formula can ask of a thing.
     *
     * @return The names.
     */
    Set<String> numbers() {
        final Set<String> out = new TreeSet<>(MEASURES);
        for (Stat stat : stats.values()) {
            out.add(stat.name());
            if (stat.isPool()) {
                out.add(FULL + stat.name());
            }
        }
        sizes.forEach(size -> size.numbers().keySet().forEach(name -> out.add(SIZE + name)));
        return out;
    }

    /**
     * A number of a kind of thing, with its pools full.
     *
     * @param kind The kind of thing, which isn't abstract.
     * @param name The number.
     * @param dice Rolls dice, if the number has any.
     * @return The number, in thousandths, or 0 if there is no such number.
     */
    public long number(@NonNull Blueprint kind, @NonNull String name, @NonNull Dice dice) {
        if (name.startsWith(SIZE)) {
            final long longest = measure(kind.size(), LONGEST);
            return sizes.stream()
                    .filter(size -> longest <= size.upTo())
                    .findFirst()
                    .map(size -> size.numbers().get(name.substring(SIZE.length())))
                    .orElse(0L);
        }
        if (MEASURES.contains(name)) {
            return measure(kind.size(), name);
        }
        if (name.startsWith(FULL)) {
            return number(kind, name.substring(FULL.length()), dice);
        }
        final Stat stat = stats.get(name);
        if (stat == null) {
            return 0;
        }
        final Formula own = properties.getOrDefault(kind.id(), Map.of()).get(name);
        // What a pool holds when full never changes, so there is nothing to roll
        return (own == null ? stat.usual() : own)
                .value(new KindScope(kind), stat.isPool() ? Dice.MOST : dice);
    }

    /**
     * What a number of a kind of thing is rolled with.
     *
     * @param kind The kind of thing.
     * @param name The number.
     * @return The dice as written, or null if it isn't made of nothing but dice and numbers.
     */
    String dice(@NonNull Blueprint kind, @NonNull String name) {
        final Stat stat = stats.get(name);
        final Formula own = properties.getOrDefault(kind.id(), Map.of()).get(name);
        final Formula formula = own != null ? own : stat == null ? null : stat.usual();
        return formula != null && formula.toString().matches("[-+ d\\d]*\\dd\\d[-+ d\\d]*")
                ? formula.toString()
                : null;
    }

    /**
     * The tags a kind of thing has that are under another, without those that have some of them
     * under themselves.
     *
     * @param over The other tag.
     * @param kind The kind of thing.
     * @return The tags, sorted.
     */
    List<String> tagsUnder(@NonNull String over, @NonNull Blueprint kind) {
        final List<String> under =
                kind.tags().stream()
                        .filter(tag -> !tag.equals(over) && isUnder(tag, over))
                        .toList();
        return under.stream()
                .filter(
                        tag ->
                                under.stream()
                                        .noneMatch(
                                                other -> !other.equals(tag) && isUnder(other, tag)))
                .toList();
    }

    /**
     * Whether a tag is a kind of another.
     *
     * @param tag The tag.
     * @param over The other.
     * @return True if it is the other or under it.
     */
    public boolean isUnder(@NonNull String tag, @NonNull String over) {
        Tag now = definitions.tags().findTag(tag).orElse(null);
        while (now != null && !now.name().equals(over)) {
            now = now.parent();
        }
        return now != null;
    }

    /**
     * Whether a kind of thing is an item, so that there is more to tell about it.
     *
     * @param kind The kind of thing.
     * @return True if it is.
     */
    public boolean isItem(@NonNull Blueprint kind) {
        return info.isItem(this, kind);
    }

    /**
     * Whether a kind of thing is named when someone looks around, rather than being part of the
     * scenery.
     *
     * @param kind The kind of thing.
     * @return True if it is.
     */
    public boolean isListed(@NonNull Blueprint kind) {
        return info.isListed(this, kind);
    }

    /**
     * Everything the rules and actions say.
     *
     * @return The IDs of the messages.
     */
    public Set<String> messages() {
        final Set<String> out = new TreeSet<>();
        actions.values().forEach(action -> out.addAll(action.messages()));
        for (Rule rule : rules) {
            if (rule.outcome().say() != null) {
                out.add(rule.outcome().say());
            }
        }
        if (info.health() != null) {
            out.add(info.health().say());
        }
        return out;
    }

    /**
     * What there is to tell about a kind of thing, for comparing and searching. {@link
     * com.ikalagaming.rpg.language.Narration} puts it into words.
     *
     * @param kind The kind of thing, which isn't abstract.
     * @return The facts, in the order they are shown.
     */
    public List<Fact> facts(@NonNull Blueprint kind) {
        return info.of(this, kind);
    }

    /**
     * What the names in a formula stand for if it is about a kind of thing.
     *
     * @param kind The kind of thing.
     * @return The scope.
     */
    Scope scope(@NonNull Blueprint kind) {
        return new KindScope(kind);
    }

    /** The numbers of a kind of thing, for working out others from them. */
    private final class KindScope implements Scope {
        private final Blueprint kind;

        private KindScope(Blueprint kind) {
            this.kind = kind;
        }

        @Override
        public long number(@NonNull Formula.Name name, @NonNull Dice dice) {
            return Rules.this.number(kind, name.name(), dice);
        }

        @Override
        public boolean has(@NonNull String role, @NonNull String tag) {
            return kind.has(tag);
        }

        @Override
        public boolean is(@NonNull String role, @NonNull String state) {
            return false;
        }

        @Override
        public boolean carries(@NonNull String holder, @NonNull String role) {
            return false;
        }

        @Override
        public boolean holds(@NonNull String holder, @NonNull String role) {
            return false;
        }
    }

    /**
     * How big something is.
     *
     * @param size Its size, or null.
     * @param name Which measure.
     * @return The measure, in thousandths.
     */
    private static long measure(Size size, @NonNull String name) {
        if (size == null) {
            return 0;
        }
        final long across = size.isRound() ? 2L * size.radius() : size.width();
        return switch (name) {
            case HEIGHT -> size.height();
            case LONGEST -> Math.max(Math.max(across, size.depth()), size.height());
            default -> {
                if (size.isRound()) {
                    yield (long) size.radius() * size.radius() * PI / (Formula.ONE * Formula.ONE);
                }
                final long other = size.isOpening() ? size.height() : size.depth();
                yield across * other / Formula.ONE;
            }
        };
    }

    /**
     * Whether one rule goes before another where both fit. It does if it says so, or if it is only
     * about some of what the other is about.
     *
     * @param one The one.
     * @param other The other.
     * @return True if it does.
     */
    public boolean goesBefore(@NonNull Rule one, @NonNull Rule other) {
        if (one.over().contains(other.id())) {
            return true;
        }
        return !other.over().contains(one.id()) && isWithin(one, other) && !isWithin(other, one);
    }

    /**
     * Whether another rule fits wherever one does.
     *
     * @param one The one.
     * @param other The other.
     * @return True if it does.
     */
    private boolean isWithin(@NonNull Rule one, @NonNull Rule other) {
        return one.patient().isWithin(other.patient(), definitions)
                && one.actor().isWithin(other.actor(), definitions)
                && one.instrument().isWithin(other.instrument(), definitions)
                && (other.test() == null || other.test().equals(one.test()));
    }

    /**
     * Whether nothing says which of two rules answers when both fit.
     *
     * @param one The one.
     * @param other The other.
     * @return True if that can happen.
     */
    public boolean isUnclear(@NonNull Rule one, @NonNull Rule other) {
        return one.trigger().equals(other.trigger())
                && !goesBefore(one, other)
                && !goesBefore(other, one)
                && one.patient().overlaps(other.patient(), definitions)
                && one.actor().overlaps(other.actor(), definitions)
                && one.instrument().overlaps(other.instrument(), definitions);
    }

    /**
     * The rule that answers. If nothing says which goes first, it is that of the pack that loads
     * last.
     *
     * @param fitting The rules that fit, in the order they are in here.
     * @return The rule, or null if there are none.
     */
    public Rule first(@NonNull List<Rule> fitting) {
        Rule out = null;
        for (Rule rule : fitting) {
            if (fitting.stream().noneMatch(other -> goesBefore(other, rule))) {
                out = rule;
            }
        }
        // Rules that go before each other in a circle
        return out == null && !fitting.isEmpty() ? fitting.getLast() : out;
    }
}
