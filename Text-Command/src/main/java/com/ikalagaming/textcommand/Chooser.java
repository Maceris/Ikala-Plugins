package com.ikalagaming.textcommand;

import com.ikalagaming.textcommand.Answer.Reason;
import com.ikalagaming.textcommand.Explanation.Miss;
import com.ikalagaming.textcommand.Explanation.Why;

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
import java.util.function.Predicate;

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

    /** The clause being worked out, or null if it is only about names. */
    private final Clause clause;

    /** What it comes after. */
    @NonNull private final Attempt<T> before;

    /** Whether to keep how it was found. */
    private final boolean isExplained;

    /** What was said when it was asked before. */
    @NonNull private final List<Reply<T>> replies;

    /** How each name was worked out, if that is wanted. */
    private final List<Explanation.Choice<T>> choices = new ArrayList<>();

    /** What rules out things that are called the right name, for the name being worked out. */
    private final Map<T, Miss> misses = new LinkedHashMap<>();

    /** What decided on the name being worked out. */
    private Why why = Why.NOTHING;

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
        final int speaksAgainst = AGAINST * against(first);
        cost += speaksAgainst;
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
        final List<Explanation.Step<T>> steps = new ArrayList<>(before.steps());
        if (isExplained) {
            steps.add(
                    new Explanation.Step<>(
                            action(),
                            clause.said(),
                            found.cost(),
                            choices,
                            speaksAgainst,
                            before.world().objections(action(), first)));
        }
        return new Attempt<>(
                found.end(),
                world,
                mentioned(),
                List.copyOf(orders),
                problem,
                List.copyOf(steps),
                before.cost() + found.cost() + cost);
    }

    private String action() {
        return clause.verb().action.id();
    }

    private int against(@NonNull Map<String, T> things) {
        return before.world().against(action(), things);
    }

    private int against(@NonNull String role, @NonNull T thing) {
        return against(with(role, thing));
    }

    private Map<String, T> with(@NonNull String role, @NonNull T thing) {
        final Map<String, T> things = new TreeMap<>(first);
        things.put(role, thing);
        return things;
    }

    /**
     * Keep how something was worked out, if anyone wants to know.
     *
     * @param role The role it has.
     * @param at Where it was typed, or null if it wasn't.
     * @param chosen What it is.
     * @param options What else it could have been.
     * @param worse What it added to the cost.
     */
    private void note(
            @NonNull String role,
            Explanation.Span at,
            @NonNull Collection<T> chosen,
            @NonNull Collection<T> options,
            int worse) {
        if (!isExplained) {
            return;
        }
        // If it is asked, the rest is worked out with one of them, but none is chosen
        final Collection<T> meant = why == Why.ASKED ? List.of() : chosen;
        final Set<T> all = new LinkedHashSet<>(chosen);
        all.addAll(options);
        all.addAll(misses.keySet());
        // Where something is taken from has no role in the action
        final boolean isRole = clause.verb().said.containsKey(role);
        final List<Explanation.Option<T>> out = new ArrayList<>();
        for (T thing : all) {
            out.add(
                    new Explanation.Option<>(
                            thing,
                            meant.contains(thing),
                            meant.contains(thing) ? null : misses.get(thing),
                            isRole ? against(role, thing) : 0,
                            isRole
                                    ? before.world().objections(action(), with(role, thing))
                                    : List.of()));
        }
        // What was chosen, then what could have been, then what couldn't
        out.sort(
                Comparator.comparing((Explanation.Option<T> option) -> !option.isChosen())
                        .thenComparing(option -> option.miss() != null)
                        .thenComparingInt(Explanation.Option::against));
        choices.add(new Explanation.Choice<>(role, at, why, worse, out));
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

    /**
     * What was said about a role when it was asked.
     *
     * @param role The role.
     * @return The reply, or null if it wasn't asked.
     */
    private Reply<T> reply(@NonNull String role) {
        return replies.stream()
                .filter(reply -> reply.action().equals(action()) && reply.role().equals(role))
                .reduce((one, later) -> later)
                .orElse(null);
    }

    /**
     * Use what was said about a role that has no name in the text.
     *
     * @param role The role.
     * @return False if it wasn't asked.
     */
    private boolean isReplied(@NonNull String role) {
        final Reply<T> reply = reply(role);
        if (reply == null || reply.things().isEmpty()) {
            return false;
        }
        final List<T> out;
        if (reply.isAll()) {
            out = reply.things();
            why = Why.ALL;
        } else {
            out = List.of(sensible(role, "", reply.things()));
        }
        note(role, null, out, reply.things(), 0);
        set(role, out);
        return true;
    }

    /**
     * Everything some names could mean.
     *
     * @param names The names.
     * @return The things, whether or not they make sense.
     */
    List<T> meant(@NonNull List<Phrase> names) {
        final Set<T> out = new LinkedHashSet<>();
        names.forEach(name -> out.addAll(options(name, false)));
        return List.copyOf(out);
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
            final int cheaper = cost;
            misses.clear();
            List<T> options = options(name, true);
            if (Language.OBJECT.equals(part) && !clause.verb().said.containsValue(Language.FROM)) {
                options = from(options);
            }
            if (options.isEmpty()) {
                final Reason reason =
                        name.kind() == Phrase.Kind.LAST && before.mentioned().isEmpty()
                                ? Reason.NOTHING_MENTIONED
                                : Reason.NOTHING_CALLED;
                ask(reason, role, name.words(), List.of(), NOTHING);
                why = Why.NOTHING;
                note(role, name.at(), List.of(), List.of(), cost - cheaper);
                continue;
            }
            int count = count(part, name);
            final Reply<T> reply = reply(role);
            if (reply != null && options.stream().anyMatch(reply.things()::contains)) {
                options = options.stream().filter(reply.things()::contains).toList();
                count = reply.isAll() ? Phrase.ALL : count;
            }
            final List<T> picked = pick(role, name, options, count);
            note(role, name.at(), picked, options, cost - cheaper);
            out.addAll(picked);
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
        final List<T> there = new ArrayList<>();
        final boolean isNew =
                choices.stream().noneMatch(choice -> Language.FROM.equals(choice.role()));
        for (Phrase place : places) {
            final List<T> found = options(place, false);
            there.addAll(found);
            if (isNew) {
                final Map<T, Miss> kept = new LinkedHashMap<>(misses);
                misses.clear();
                why = found.isEmpty() ? Why.NOTHING : Why.ALL;
                note(Language.FROM, place.at(), found, List.of(), 0);
                misses.putAll(kept);
            }
        }
        return keep(
                things,
                thing -> there.stream().anyMatch(at -> before.world().isFrom(thing, at)),
                Miss.FROM);
    }

    /**
     * Leave out what something rules out, and keep in mind that it did.
     *
     * @param things The things.
     * @param test What has to be true of them.
     * @param miss What rules out the others, or null if that doesn't matter.
     * @return The rest.
     */
    private List<T> keep(@NonNull Collection<T> things, @NonNull Predicate<T> test, Miss miss) {
        final List<T> out = new ArrayList<>();
        for (T thing : things) {
            if (test.test(thing)) {
                out.add(thing);
            } else if (miss != null) {
                misses.put(thing, miss);
            }
        }
        return out;
    }

    /**
     * Everything a name could mean.
     *
     * @param name The name.
     * @param isNoted Whether to keep in mind what is only ruled out by the rest of the name.
     * @return The things, whether or not they make sense.
     */
    private List<T> options(@NonNull Phrase name, boolean isNoted) {
        final World<T> world = before.world();
        final List<T> out =
                switch (name.kind()) {
                    case SELF -> speaker();
                    case LAST -> before.mentioned().stream().flatMap(List::stream).toList();
                    case ANY, NAMED ->
                            keep(
                                    world.known().stream()
                                            .filter(
                                                    thing ->
                                                            thing.equals(world.self())
                                                                    ? name.nouns().stream()
                                                                            .anyMatch(
                                                                                    world
                                                                                            ::isOwnName)
                                                                    : isCalled(thing, name))
                                            .toList(),
                                    thing -> isLike(thing, name),
                                    // "The burning one" would rule out nearly everything
                                    isNoted && name.kind() == Phrase.Kind.NAMED
                                            ? Miss.ADJECTIVE
                                            : null);
                };
        if (name.relation() == null) {
            return out;
        }
        final Collection<T> places;
        if (name.place() == null) {
            places = speaker();
        } else {
            places = options(name.place(), false);
        }
        return keep(
                out,
                thing ->
                        places.stream()
                                .anyMatch(place -> world.isAt(thing, name.relation(), place)),
                isNoted ? Miss.PLACE : null);
    }

    private List<T> speaker() {
        final T out = before.world().speaker();
        return out == null ? List.of() : List.of(out);
    }

    private boolean isCalled(@NonNull T thing, @NonNull Phrase name) {
        return name.kind() == Phrase.Kind.ANY
                || name.nouns().stream().anyMatch(noun -> before.world().isCalled(thing, noun));
    }

    private boolean isLike(@NonNull T thing, @NonNull Phrase name) {
        return name.adjectives().stream()
                .allMatch(words -> words.stream().anyMatch(word -> before.world().is(thing, word)));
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
            return pickMentioned(role, options, count);
        }
        final Map<T, Integer> against = against(role, options);
        final List<T> sorted = List.copyOf(against.keySet());
        final int least = against.get(sorted.getFirst());
        if (count == Phrase.ALL) {
            why = Why.ALL;
            // All that make sense, or simply all if none do
            return least > 0
                    ? sorted
                    : sorted.stream().filter(thing -> against.get(thing) == 0).toList();
        }
        if (count > 0) {
            why = Why.COUNTED;
            return List.copyOf(sorted.subList(0, Math.min(count, sorted.size())));
        }
        final T out = sensible(role, name.words(), options);
        if (name.kind() == Phrase.Kind.SELF) {
            why = Why.SELF;
        } else if (why == Why.ONLY && options.size() > 1) {
            why = Why.SENSIBLE;
        }
        return List.of(out);
    }

    /**
     * How much speaks against each of some things.
     *
     * @param role The role they would have.
     * @param options The things.
     * @return How much, the least first, and then the closest.
     */
    private Map<T, Integer> against(@NonNull String role, @NonNull List<T> options) {
        final Map<T, Integer> found = new LinkedHashMap<>();
        options.forEach(thing -> found.put(thing, against(role, thing)));
        final List<T> sorted = new ArrayList<>(options);
        sorted.sort(
                Comparator.<T>comparingInt(found::get)
                        .thenComparing(Comparator.comparingLong(before.world()::distance)));
        final Map<T, Integer> out = new LinkedHashMap<>();
        sorted.forEach(thing -> out.put(thing, found.get(thing)));
        return out;
    }

    /**
     * Choose the one of several things that makes the most sense, see {@link #single}.
     *
     * @param role The role it has.
     * @param words How it was typed, or empty.
     * @param options The things.
     * @return The best one.
     */
    private T sensible(@NonNull String role, @NonNull String words, @NonNull List<T> options) {
        final Map<T, Integer> against = against(role, options);
        final int least = against.values().iterator().next();
        return single(
                role,
                words,
                against.keySet().stream().filter(thing -> against.get(thing) == least).toList());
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
        if (options.size() == 1) {
            why = Why.ONLY;
            return options.getFirst();
        }
        why = Why.MENTIONED;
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
        why = isAtHand ? Why.IN_HAND : Why.CLOSEST;
        if (!best.stream().allMatch(thing -> before.world().areAlike(out, thing))) {
            // Another action isn't meant just because it leaves only one to choose from
            ask(Reason.WHICH, role, words, best, 0);
            why = Why.ASKED;
        }
        return out;
    }

    /**
     * Choose what "it" means: what was mentioned last, unless something mentioned with it makes
     * more sense.
     *
     * @param role The role it has.
     * @param options What was mentioned and isn't ruled out, as by where it is taken from.
     * @param count How many are meant.
     * @return The things.
     */
    private List<T> pickMentioned(@NonNull String role, @NonNull List<T> options, int count) {
        why = Why.LAST;
        List<T> out = List.of();
        int least = Integer.MAX_VALUE;
        for (List<T> all : before.mentioned()) {
            final List<T> group = all.stream().filter(options::contains).toList();
            if (group.isEmpty()) {
                continue;
            }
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
        misses.clear();
        if (isReplied(role)) {
            return;
        }
        if (language.mayOmit.contains(part) && !before.mentioned().isEmpty()) {
            final List<T> mentioned = before.mentioned().stream().flatMap(List::stream).toList();
            final List<T> last = pickMentioned(role, mentioned, clause.count());
            note(role, null, last, mentioned, 1);
            set(role, last);
            ++cost;
            return;
        }
        final List<T> usual = before.world().usual(action(), role);
        if (!usual.isEmpty()) {
            final List<T> best = List.of(sensible(role, "", usual));
            guessed.add(role);
            note(role, null, best, usual, 1);
            set(role, best);
            ++cost;
        } else {
            ask(Reason.MISSING, role, "", List.of(), MISSING);
            why = Why.NOTHING;
            note(role, null, List.of(), List.of(), MISSING);
        }
    }

    /**
     * Fill in something that is needed and wasn't mentioned, if only one thing would do.
     *
     * @param role The role it has.
     * @param part Which part of the sentence it would be.
     */
    private void fillIn(@NonNull String role, @NonNull String part) {
        if (isReplied(role)) {
            return;
        }
        final World<T> world = before.world();
        // What is wrong with the rest isn't its fault
        final int usual = against(first);
        misses.clear();
        final List<T> options =
                keep(
                        world.known().stream()
                                .filter(thing -> !first.containsValue(thing))
                                .sorted(Comparator.comparingLong(world::distance))
                                .toList(),
                        thing -> against(role, thing) <= usual,
                        Miss.UNFIT);
        if (options.isEmpty()) {
            ask(Reason.MISSING, role, "", List.of(), MISSING);
            why = Why.NOTHING;
            note(role, null, List.of(), List.of(), MISSING);
            return;
        }
        final T best = single(role, "", options);
        guessed.add(role);
        final int worse = Language.TOOL.equals(part) ? 1 : UNSAID;
        cost += worse;
        note(role, null, List.of(best), options, worse);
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
