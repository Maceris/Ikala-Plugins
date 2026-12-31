package com.ikalagaming.dialog;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Finds what is probably a mistake in dialogs that can be used as they are, such as a line nothing
 * leads to.
 *
 * @param <T> What conditions are.
 * @param <E> What effects are.
 */
@RequiredArgsConstructor
public final class DialogChecker<T, E> {

    /** Every dialog by ID, put together with their parents. */
    private final Map<String, Dialog<T, E>> dialogs;

    /** Told about whatever is found. */
    private final Told told;

    /** Check how all of them go. */
    public void check() {
        check(Set.of());
    }

    /**
     * Check how all of them go.
     *
     * @param entrances The lines the game starts with by itself, each with its dialog in front, as
     *     in {@code pack:dialog/line}.
     */
    public void check(@NonNull Set<String> entrances) {
        final Set<String> elsewhere = new HashSet<>(entrances);
        for (Dialog<T, E> dialog : dialogs.values()) {
            for (String go : targets(dialog)) {
                if (Dialog.isElsewhere(go)) {
                    elsewhere.add(go);
                }
            }
        }
        final Set<String> parents =
                dialogs.values().stream()
                        .map(Dialog::parent)
                        .filter(parent -> parent != null)
                        .collect(Collectors.toSet());
        for (Dialog<T, E> dialog : dialogs.values()) {
            check(dialog, elsewhere, parents.contains(dialog.id()));
        }
    }

    private static <T, E> List<String> targets(@NonNull Dialog<T, E> dialog) {
        final List<String> out = new ArrayList<>();
        dialog.start().forEach(way -> out.add(way.go()));
        dialog.lines().values().forEach(line -> line.next().forEach(way -> out.add(way.go())));
        dialog.replies().values().forEach(reply -> reply.ways().forEach(way -> out.add(way.go())));
        return out;
    }

    /**
     * Check one of them.
     *
     * @param dialog The dialog.
     * @param elsewhere Where other dialogs lead.
     * @param isParent Whether others have its entries too, and so may be the ones to use them.
     */
    private void check(
            @NonNull Dialog<T, E> dialog, @NonNull Set<String> elsewhere, boolean isParent) {
        if (dialog.start().stream().noneMatch(way -> way.test() == null)) {
            told.warn(dialog.id(), DialogReader.KEY_START, "START_NO_DEFAULT");
        }
        final Set<String> offered = new HashSet<>();
        dialog.lines().values().forEach(line -> offered.addAll(dialog.answers(line)));
        final Map<String, Set<String>> there = there(dialog, elsewhere);
        dialog.lines()
                .forEach(
                        (name, line) -> {
                            if (!line.from().equals(dialog.id())) {
                                return;
                            }
                            final String field = DialogReader.KEY_LINES + "." + name;
                            if (!there.containsKey(name)) {
                                if (!isParent) {
                                    told.warn(dialog.id(), field, "LINE_UNREACHED");
                                }
                                return;
                            }
                            checkStuck(dialog, field, line);
                            checkThere(
                                    dialog, field, Set.of(dialog.speaker(line)), there.get(name));
                        });
        dialog.replies()
                .forEach(
                        (name, reply) -> {
                            if (reply.from().equals(dialog.id())
                                    && !offered.contains(name)
                                    && !isParent) {
                                told.warn(
                                        dialog.id(),
                                        DialogReader.KEY_REPLIES + "." + name,
                                        "REPLY_UNOFFERED");
                            }
                        });
    }

    private void checkStuck(
            @NonNull Dialog<T, E> dialog, @NonNull String field, @NonNull Dialog.Line<T, E> line) {
        if (!line.replies().isEmpty()
                && line.replies().stream()
                        .map(dialog.replies()::get)
                        .noneMatch(reply -> isAlways(dialog, reply))) {
            told.warn(dialog.id(), field + "." + DialogReader.KEY_REPLIES, "LINE_STUCK");
        }
        if (!line.next().isEmpty() && line.next().stream().noneMatch(way -> way.test() == null)) {
            told.warn(dialog.id(), field + "." + DialogReader.KEY_GO, "GO_NO_DEFAULT");
        }
    }

    /** Whether there is always something to pick, even if it is in a menu. */
    private static <T, E> boolean isAlways(
            @NonNull Dialog<T, E> dialog, @NonNull Dialog.Reply<T, E> reply) {
        return reply.isAlways()
                && (reply.menu().isEmpty()
                        || reply.menu().stream()
                                .map(dialog.replies()::get)
                                .anyMatch(Dialog.Reply::isAlways));
    }

    /**
     * Check that those who say something can be counted on to be there.
     *
     * @param dialog The dialog.
     * @param field The field.
     * @param speakers The roles of those who say something.
     * @param there The roles of those who are there.
     */
    private void checkThere(
            @NonNull Dialog<T, E> dialog,
            @NonNull String field,
            @NonNull Collection<String> speakers,
            @NonNull Set<String> there) {
        for (String role : speakers) {
            final Dialog.Member member = dialog.cast().get(role);
            if (member != null && member.isOptional() && !there.contains(role)) {
                told.warn(dialog.id(), field, "SPEAKER_OPTIONAL", role);
            }
        }
    }

    /**
     * Work out who of those who don't have to be there surely is, for every line that something
     * leads to.
     *
     * @param dialog The dialog.
     * @param elsewhere Where other dialogs lead.
     * @return Their roles, by the name of the line.
     */
    private Map<String, Set<String>> there(
            @NonNull Dialog<T, E> dialog, @NonNull Set<String> elsewhere) {
        final Map<String, Set<String>> out = new HashMap<>();
        final Deque<String> next = new ArrayDeque<>();
        dialog.start().forEach(way -> reach(dialog, way.go(), Set.of(), out, next));
        for (String name : dialog.lines().keySet()) {
            if (elsewhere.contains(dialog.id() + Dialog.INTO + name)) {
                reach(dialog, name, Set.of(), out, next);
            }
        }
        while (!next.isEmpty()) {
            final String name = next.remove();
            final Dialog.Line<T, E> line = dialog.lines().get(name);
            final Set<String> here = out.get(name);
            line.next().forEach(way -> reach(dialog, way.go(), here, out, next));
            for (String one : line.replies()) {
                final Dialog.Reply<T, E> reply = dialog.replies().get(one);
                final Set<String> after = new HashSet<>(here);
                after.addAll(reply.with());
                reply.ways().forEach(way -> reach(dialog, way.go(), after, out, next));
                for (String inner : reply.menu()) {
                    final Dialog.Reply<T, E> of = dialog.replies().get(inner);
                    final Set<String> then = new HashSet<>(after);
                    then.addAll(of.with());
                    of.ways().forEach(way -> reach(dialog, way.go(), then, out, next));
                }
            }
        }
        return out;
    }

    private static <T, E> void reach(
            @NonNull Dialog<T, E> dialog,
            @NonNull String name,
            @NonNull Set<String> there,
            @NonNull Map<String, Set<String>> out,
            @NonNull Deque<String> next) {
        if (!dialog.lines().containsKey(name)) {
            return;
        }
        final Set<String> before = out.get(name);
        final Set<String> now = new HashSet<>(there);
        if (before != null) {
            // Only those who are there whichever way one comes
            now.retainAll(before);
        }
        if (!now.equals(before)) {
            out.put(name, now);
            next.add(name);
        }
    }

    /**
     * Check the words of a dialog in one language.
     *
     * @param id The ID of the dialog.
     * @param words The words its file has, by the name of what they are for.
     * @param inherited Finds the words that a parent has for a name, or null if it has none.
     * @param isComplete Whether everything has to have words.
     * @param isFact Whether a way to say something can need a fact.
     * @param wordsTold Told about what is wrong with the words, with fields of their file.
     */
    public void checkWords(
            @NonNull String id,
            @NonNull Map<String, Words> words,
            @NonNull Function<String, Words> inherited,
            boolean isComplete,
            @NonNull Predicate<String> isFact,
            @NonNull Told wordsTold) {
        final Dialog<T, E> dialog = dialogs.get(id);
        final Map<String, Set<String>> there = there(dialog, Set.of());
        dialog.lines()
                .forEach(
                        (name, line) -> {
                            final Words own = words.getOrDefault(name, inherited.apply(name));
                            if (isComplete
                                    && line.pool() == null
                                    && (own == null || own.ways().isEmpty())) {
                                wordsTold.warn(id, name, "WORDS_MISSING");
                            }
                            if (own != null && own.pick() != null && words.containsKey(name)) {
                                wordsTold.warn(id, name + "." + Words.KEY_PICK, "PICK_ON_LINE");
                            }
                        });
        dialog.replies()
                .forEach(
                        (name, reply) -> {
                            final Words own = words.getOrDefault(name, inherited.apply(name));
                            if (isComplete && (own == null || own.pick() == null)) {
                                wordsTold.warn(id, name, "PICK_MISSING");
                            }
                        });
        words.forEach(
                (name, own) -> {
                    final Dialog.Reply<T, E> reply = dialog.replies().get(name);
                    if (reply == null && !dialog.lines().containsKey(name)) {
                        wordsTold.warn(id, name, "WORDS_UNUSED");
                        return;
                    }
                    if (!own.ways().isEmpty()
                            && own.ways().stream().allMatch(way -> !way.when().isEmpty())) {
                        wordsTold.error(id, name + "." + Words.KEY_LINES, "WAYS_NO_DEFAULT");
                    }
                    final Set<String> present =
                            reply == null
                                    ? there.getOrDefault(name, dialog.cast().keySet())
                                    : new HashSet<>(reply.with());
                    if (reply != null) {
                        // Whoever is there wherever it is offered
                        Set<String> all = null;
                        for (Map.Entry<String, Set<String>> line : there.entrySet()) {
                            if (dialog.answers(dialog.lines().get(line.getKey())).contains(name)) {
                                all = all == null ? new HashSet<>(line.getValue()) : all;
                                all.retainAll(line.getValue());
                            }
                        }
                        present.addAll(all == null ? Set.of() : all);
                    }
                    own.ways().forEach(way -> checkWay(dialog, way, present, isFact, wordsTold));
                });
    }

    /**
     * Check the words of a pool, which belongs to no dialog.
     *
     * @param id What to call its file when something is wrong.
     * @param name What it is called in there.
     * @param pool Its words.
     * @param isWhole Whether one of its lines has to fit whatever is true. Lines that only join
     *     others don't need that.
     * @param roles Who can say something in it.
     * @param isFact Whether a way to say something can need a fact.
     * @param told Told about what is wrong.
     */
    public static void checkPool(
            @NonNull String id,
            @NonNull String name,
            @NonNull Words pool,
            boolean isWhole,
            @NonNull Set<String> roles,
            @NonNull Predicate<String> isFact,
            @NonNull Told told) {
        if (pool.note() == null) {
            told.warn(id, name, "POOL_NO_NOTE");
        }
        if (isWhole && pool.ways().stream().noneMatch(way -> way.when().isEmpty())) {
            told.error(id, name, "WAYS_NO_DEFAULT");
        }
        for (Words.Way way : pool.ways()) {
            checkFacts(id, way, isFact, told);
            for (Words.Said said : way.said()) {
                if (said.who() != null && !roles.contains(said.who())) {
                    told.error(
                            id, way.field(), "ROLE_UNKNOWN", said.who(), String.join(", ", roles));
                }
            }
        }
    }

    private static void checkFacts(
            @NonNull String id,
            @NonNull Words.Way way,
            @NonNull Predicate<String> isFact,
            @NonNull Told told) {
        for (String fact : way.when()) {
            if (!isFact.test(fact)) {
                told.error(id, way.field(), "FACT_UNKNOWN", fact);
            }
        }
    }

    private void checkWay(
            @NonNull Dialog<T, E> dialog,
            @NonNull Words.Way way,
            @NonNull Set<String> present,
            @NonNull Predicate<String> isFact,
            @NonNull Told wordsTold) {
        checkFacts(dialog.id(), way, isFact, wordsTold);
        final Set<String> speakers = new LinkedHashSet<>();
        for (Words.Said said : way.said()) {
            if (said.who() != null && !Dialog.ACTOR.equals(said.who())) {
                speakers.add(said.who());
            }
        }
        for (String role : speakers) {
            final Dialog.Member member = dialog.cast().get(role);
            if (member == null) {
                wordsTold.error(
                        dialog.id(),
                        way.field(),
                        "ROLE_UNKNOWN",
                        role,
                        Dialog.ACTOR + ", " + String.join(", ", dialog.cast().keySet()));
            } else if (member.isOptional() && !present.contains(role)) {
                wordsTold.warn(dialog.id(), way.field(), "SPEAKER_OPTIONAL", role);
            }
        }
    }
}
