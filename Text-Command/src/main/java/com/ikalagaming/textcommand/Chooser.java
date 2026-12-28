package com.ikalagaming.textcommand;

import com.ikalagaming.textcommand.Answer.Reason;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Works out what the names in a clause mean, out of what someone knows. It prefers what makes
 * sense, but doesn't insist on it: whoever carries the orders out can explain better why not.
 *
 * @param <T> What the game calls things.
 */
@RequiredArgsConstructor
final class Chooser<T> {

    /** How much worse something is for each thing that speaks against it. */
    private static final int AGAINST = 10;

    /** How much worse it is if something is missing. */
    private static final int MISSING = 20;

    /** How much worse it is if there is nothing by a name. */
    private static final int NOTHING = 40;

    /**
     * How much worse it is if a part other than the tool wasn't said. It is a little more than
     * something speaking against it: "drop the rope" is about letting go of it, even without having
     * it, rather than about what to drop it into.
     */
    private static final int UNSAID = 12;

    /** The most things to do that one clause can mean. */
    private static final int MOST_ORDERS = 100;

    /** The language, for what can be left out. */
    @NonNull private final Language language;

    /** The clause being worked out. */
    @NonNull private final Clause clause;

    /** What it comes after. */
    @NonNull private final Attempt<T> before;

    /** Who and what is involved, by role. */
    private final Map<String, List<T>> chosen = new LinkedHashMap<>();

    /** The first of each, for working out the others. */
    private final Map<String, T> first = new TreeMap<>();

    /** The roles nobody mentioned. */
    private final Set<String> guessed = new HashSet<>();

    /** The first thing that isn't clear. */
    private Answer.Unclear<T> unclear;

    /** How unlikely all of it is. */
    private int cost;

    /**
     * Work out a clause.
     *
     * @param found The clause.
     * @return What the text means once it is read.
     */
    Attempt<T> choose(@NonNull Match<Clause> found) {
        final Map<String, String> said = clause.verb().said;
        said.forEach(
                (role, part) -> {
                    final List<Phrase> names = clause.parts().get(part);
                    if (names != null) {
                        named(role, part, names);
                    } else if (Language.OBJECT.equals(part)) {
                        omitted(role, part);
                    }
                });
        for (Action.Role role : clause.verb().action.roles()) {
            final String part = said.get(role.name());
            final boolean isLeft = !clause.parts().containsKey(part);
            if (role.isNeeded() && isLeft && !Language.OBJECT.equals(part)) {
                fillIn(role.name(), part);
            }
        }
        cost += AGAINST * against(first);
        World<T> world = before.world();
        final List<Order<T>> orders = new ArrayList<>(before.orders());
        final Answer.Unclear<T> problem = before.unclear() == null ? unclear : before.unclear();
        if (problem == null) {
            for (Map<String, T> things : combinations()) {
                final Order<T> order =
                        new Order<>(action(), new TreeMap<>(things), Set.copyOf(guessed));
                orders.add(order);
                world = world.after(order);
            }
        }
        return new Attempt<>(
                found.end(),
                world,
                mentioned(),
                List.copyOf(orders),
                problem,
                before.cost() + found.cost() + cost);
    }

    private String action() {
        return clause.verb().action.id();
    }

    private int against(@NonNull Map<String, T> things) {
        return before.world().against(action(), things);
    }

    private int against(@NonNull String role, @NonNull T thing) {
        final Map<String, T> things = new TreeMap<>(first);
        things.put(role, thing);
        return against(things);
    }

    /**
     * Note that something isn't clear.
     *
     * @param reason Why not.
     * @param role The role it is about.
     * @param words How it was typed, or empty.
     * @param options What it could be.
     * @param worse How unlikely it is that this was meant.
     */
    private void ask(
            @NonNull Reason reason,
            @NonNull String role,
            @NonNull String words,
            @NonNull List<T> options,
            int worse) {
        if (unclear == null) {
            unclear = new Answer.Unclear<>(reason, action(), role, words, options);
        }
        cost += worse;
    }

    private void set(@NonNull String role, @NonNull List<T> things) {
        chosen.put(role, things);
        first.put(role, things.getFirst());
    }

    /**
     * Work out a role that has names.
     *
     * @param role The role.
     * @param part Which part of the sentence it is.
     * @param names The names.
     */
    private void named(@NonNull String role, @NonNull String part, @NonNull List<Phrase> names) {
        final Set<T> out = new LinkedHashSet<>();
        for (Phrase name : names) {
            List<T> options = options(name);
            if (Language.OBJECT.equals(part) && !clause.verb().said.containsValue(Language.FROM)) {
                options = from(options);
            }
            if (options.isEmpty()) {
                final Reason reason =
                        name.kind() == Phrase.Kind.LAST && before.mentioned().isEmpty()
                                ? Reason.NOTHING_MENTIONED
                                : Reason.NOTHING_CALLED;
                ask(reason, role, name.words(), List.of(), NOTHING);
                continue;
            }
            out.addAll(pick(role, name, options, count(part, name)));
        }
        if (!out.isEmpty()) {
            set(role, List.copyOf(out));
        }
    }

    /**
     * How many of something are meant.
     *
     * @param part Which part of the sentence it is.
     * @param name Its name.
     * @return The number, {@link Phrase#ALL}, or 0 for one that isn't counted.
     */
    private int count(@NonNull String part, @NonNull Phrase name) {
        if (name.count() != 0) {
            return name.count();
        }
        if (Language.OBJECT.equals(part) && clause.count() != 0) {
            return clause.count();
        }
        return name.canCount() && language.isSeveral(name.forms()) ? Phrase.ALL : 0;
    }

    /**
     * Leave only what is at the place the clause says it is taken from.
     *
     * @param things The things.
     * @return Those that are there, or all if it doesn't say.
     */
    private List<T> from(@NonNull List<T> things) {
        final List<Phrase> places = clause.parts().get(Language.FROM);
        if (places == null) {
            return things;
        }
        final List<T> there = places.stream().flatMap(place -> options(place).stream()).toList();
        return things.stream()
                .filter(thing -> there.stream().anyMatch(at -> before.world().isFrom(thing, at)))
                .toList();
    }

    /**
     * Everything a name could mean.
     *
     * @param name The name.
     * @return The things, whether or not they make sense.
     */
    private List<T> options(@NonNull Phrase name) {
        final World<T> world = before.world();
        final List<T> out =
                switch (name.kind()) {
                    case SELF -> world.self() == null ? List.of() : List.of(world.self());
                    case LAST -> before.mentioned().stream().flatMap(List::stream).toList();
                    case ANY, NAMED ->
                            world.known().stream()
                                    .filter(thing -> !thing.equals(world.self()))
                                    .filter(thing -> isCalled(thing, name))
                                    .toList();
                };
        if (name.relation() == null) {
            return out;
        }
        final Collection<T> places;
        if (name.place() == null) {
            places = world.self() == null ? List.of() : List.of(world.self());
        } else {
            places = options(name.place());
        }
        return out.stream()
                .filter(
                        thing ->
                                places.stream()
                                        .anyMatch(
                                                place -> world.isAt(thing, name.relation(), place)))
                .toList();
    }

    private boolean isCalled(@NonNull T thing, @NonNull Phrase name) {
        final World<T> world = before.world();
        return (name.kind() == Phrase.Kind.ANY
                        || name.nouns().stream().anyMatch(noun -> world.isCalled(thing, noun)))
                && name.adjectives().stream()
                        .allMatch(words -> words.stream().anyMatch(word -> world.is(thing, word)));
    }

    /**
     * Choose between what a name could mean.
     *
     * @param role The role it has.
     * @param name The name.
     * @param options What it could mean.
     * @param count How many are meant.
     * @return The best, which is several if several are meant.
     */
    private List<T> pick(
            @NonNull String role, @NonNull Phrase name, @NonNull List<T> options, int count) {
        if (name.kind() == Phrase.Kind.LAST) {
            return pickMentioned(role, count);
        }
        final Map<T, Integer> against = new LinkedHashMap<>();
        options.forEach(thing -> against.put(thing, against(role, thing)));
        final Comparator<T> byDistance = Comparator.comparingLong(before.world()::distance);
        final List<T> sorted = new ArrayList<>(options);
        sorted.sort(Comparator.<T>comparingInt(against::get).thenComparing(byDistance));
        final int least = against.get(sorted.getFirst());
        if (count == Phrase.ALL) {
            // All that make sense, or simply all if none do
            return least > 0
                    ? sorted
                    : sorted.stream().filter(thing -> against.get(thing) == 0).toList();
        }
        if (count > 0) {
            return List.copyOf(sorted.subList(0, Math.min(count, sorted.size())));
        }
        return List.of(
                single(
                        role,
                        name.words(),
                        sorted.stream().filter(thing -> against.get(thing) == least).toList()));
    }

    /**
     * Choose one of several things that make as much sense as each other: what was mentioned
     * before, or else what they have on them, or else the closest. If that isn't enough, it is
     * asked.
     *
     * @param role The role it has.
     * @param words How it was typed, or empty.
     * @param options The things, the closest first.
     * @return The best one.
     */
    private T single(@NonNull String role, @NonNull String words, @NonNull List<T> options) {
        for (List<T> group : before.mentioned()) {
            for (T thing : group) {
                if (options.contains(thing)) {
                    return thing;
                }
            }
        }
        final List<T> carried = options.stream().filter(before.world()::isCarried).toList();
        // "The fire" isn't the torch in one's hand just because that burns, too
        final boolean isAtHand =
                !carried.isEmpty()
                        && (words.isEmpty()
                                || options.stream()
                                        .allMatch(
                                                thing ->
                                                        before.world()
                                                                .areOneKind(
                                                                        carried.getFirst(),
                                                                        thing)));
        final List<T> best = isAtHand ? carried : options;
        final T out = best.getFirst();
        if (!best.stream().allMatch(thing -> before.world().areAlike(out, thing))) {
            // Another action isn't meant just because it leaves only one to choose from
            ask(Reason.WHICH, role, words, best, 0);
        }
        return out;
    }

    /**
     * Choose what "it" means: what was mentioned last, unless something mentioned with it makes
     * more sense.
     *
     * @param role The role it has.
     * @param count How many are meant.
     * @return The things.
     */
    private List<T> pickMentioned(@NonNull String role, int count) {
        List<T> out = List.of();
        int least = Integer.MAX_VALUE;
        for (List<T> group : before.mentioned()) {
            final int against = against(role, group.getFirst());
            if (against < least) {
                least = against;
                out = group;
            }
        }
        return count == 0 ? out : List.copyOf(out.subList(0, Math.min(count, out.size())));
    }

    /**
     * Work out an object nobody mentioned.
     *
     * @param role The role it has.
     * @param part Which part of the sentence it is.
     */
    private void omitted(@NonNull String role, @NonNull String part) {
        if (language.mayOmit.contains(part) && !before.mentioned().isEmpty()) {
            set(role, pickMentioned(role, clause.count()));
            ++cost;
        } else {
            ask(Reason.MISSING, role, "", List.of(), MISSING);
        }
    }

    /**
     * Fill in something that is needed and wasn't mentioned, if only one thing would do.
     *
     * @param role The role it has.
     * @param part Which part of the sentence it would be.
     */
    private void fillIn(@NonNull String role, @NonNull String part) {
        final World<T> world = before.world();
        // What is wrong with the rest isn't its fault
        final int usual = against(first);
        final List<T> options =
                world.known().stream()
                        .filter(thing -> !first.containsValue(thing))
                        .filter(thing -> against(role, thing) <= usual)
                        .sorted(Comparator.comparingLong(world::distance))
                        .toList();
        if (options.isEmpty()) {
            ask(Reason.MISSING, role, "", List.of(), MISSING);
            return;
        }
        final T best = single(role, "", options);
        guessed.add(role);
        cost += Language.TOOL.equals(part) ? 1 : UNSAID;
        set(role, List.of(best));
    }

    /**
     * Everything to do, if there are several of something. Several of two roles are matched up, so
     * that two mugs put into two barrels end up in one each.
     *
     * @return Who and what is involved in each.
     */
    private List<Map<String, T>> combinations() {
        final int most = chosen.values().stream().mapToInt(List::size).max().orElse(1);
        final List<Map<String, T>> out = new ArrayList<>();
        for (int i = 0; i < Math.min(most, MOST_ORDERS); ++i) {
            final Map<String, T> things = new TreeMap<>();
            for (Map.Entry<String, List<T>> role : chosen.entrySet()) {
                things.put(role.getKey(), role.getValue().get(i % role.getValue().size()));
            }
            out.add(things);
        }
        return out;
    }

    /**
     * What "it" could mean from here on.
     *
     * @return The things in this clause, or those before it if there are none.
     */
    private List<List<T>> mentioned() {
        final List<List<T>> out = new ArrayList<>();
        clause.verb()
                .said
                .keySet()
                .forEach(
                        role -> {
                            if (chosen.containsKey(role) && !guessed.contains(role)) {
                                out.add(chosen.get(role));
                            }
                        });
        return out.isEmpty() ? before.mentioned() : List.copyOf(out);
    }
}
