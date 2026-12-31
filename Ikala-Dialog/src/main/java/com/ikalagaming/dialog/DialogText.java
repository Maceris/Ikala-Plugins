package com.ikalagaming.dialog;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Writes a dialog down as one text, the way a script is read: each line with its words, what can be
 * answered below it, and what that leads to below that. Every line is there in full once.
 *
 * @param <T> What conditions are. They are written with {@code toString}.
 * @param <E> What effects are.
 */
@RequiredArgsConstructor
public final class DialogText<T, E> {

    /** What goes before what belongs to something. */
    private static final String INDENT = "    ";

    /** How deep lines go below each other before the next one starts at the edge again. */
    private static final int DEEPEST = 4;

    /** The dialog. */
    private final Dialog<T, E> dialog;

    /** Finds the words for a line or a reply, or null if there are none. */
    private final Function<String, Words> words;

    /** Says what an effect does. */
    private final Function<E, String> effects;

    /** What is written. */
    private final List<String> out = new ArrayList<>();

    /** The lines that are there already, or will be. */
    private final Set<String> done = new HashSet<>();

    /** The lines that are to come at the edge. */
    private final Deque<String> later = new ArrayDeque<>();

    /**
     * Write it all down.
     *
     * @return The lines of text.
     */
    public List<String> write() {
        out.add(dialog.id());
        dialog.cast()
                .forEach(
                        (role, member) ->
                                out.add(
                                        INDENT
                                                + DialogStrings.format(
                                                        member.isOptional()
                                                                ? "TEXT_CAST_OPTIONAL"
                                                                : "TEXT_CAST",
                                                        role,
                                                        member.who())));
        out.add(INDENT + DialogStrings.format("TEXT_START", ways(dialog.start())));
        dialog.start().forEach(way -> plan(way.go()));
        writeLater();
        for (String name : dialog.lines().keySet()) {
            if (!done.contains(name) && dialog.lines().get(name).from().equals(dialog.id())) {
                plan(name);
                writeLater();
            }
        }
        return List.copyOf(out);
    }

    private void plan(@NonNull String name) {
        if (dialog.lines().containsKey(name) && done.add(name)) {
            later.add(name);
        }
    }

    private void writeLater() {
        while (!later.isEmpty()) {
            out.add("");
            line(later.remove(), 0);
        }
    }

    private void line(@NonNull String name, int depth) {
        final Dialog.Line<T, E> line = dialog.lines().get(name);
        final String indent = INDENT.repeat(depth * 2);
        final String speaker = dialog.speaker(line);
        out.add(indent + upper(speaker) + "  " + name);
        said(name, speaker, indent + INDENT);
        pool(line.pool(), indent + INDENT);
        does(line.effects(), indent + INDENT);
        todo(line.todo(), indent + INDENT);
        if (!line.next().isEmpty()) {
            out.add(indent + INDENT + DialogStrings.format("TEXT_GO", ways(line.next())));
            line.next().forEach(way -> plan(way.go()));
        } else if (line.replies().isEmpty()) {
            out.add(indent + INDENT + DialogStrings.format("TEXT_END"));
        }
        for (String reply : line.replies()) {
            reply(reply, dialog.replies().get(reply), depth);
        }
    }

    private void pool(String pool, @NonNull String indent) {
        if (pool != null) {
            out.add(indent + DialogStrings.format("TEXT_POOL", pool));
        }
    }

    private void reply(@NonNull String name, @NonNull Dialog.Reply<T, E> reply, int depth) {
        final String indent = INDENT.repeat(depth * 2 + 1);
        final Words found = words.apply(name);
        final StringBuilder head = new StringBuilder(indent).append("- ");
        head.append(found == null || found.pick() == null ? "<" + name + ">" : found.pick());
        final List<String> limits = limits(reply);
        if (!limits.isEmpty()) {
            head.append("  [").append(String.join("; ", limits)).append(']');
        }
        final boolean isNested =
                reply.next().size() == 1
                        && reply.next().getFirst().test() == null
                        && depth < DEEPEST
                        && dialog.lines().containsKey(reply.next().getFirst().go())
                        && done.add(reply.next().getFirst().go());
        if (reply.trial() != null) {
            reply.ways().forEach(way -> plan(way.go()));
        } else if (!isNested && reply.menu().isEmpty()) {
            head.append("  ")
                    .append(
                            reply.next().isEmpty()
                                    ? DialogStrings.format("TEXT_END")
                                    : DialogStrings.format("TEXT_GO", ways(reply.next())));
            reply.next().forEach(way -> plan(way.go()));
        }
        out.add(head.toString());
        said(name, Dialog.ACTOR, indent + INDENT);
        pool(reply.pool(), indent + INDENT);
        for (String one : reply.menu()) {
            reply(one, dialog.replies().get(one), depth + 1);
        }
        does(reply.effects(), indent + INDENT);
        todo(reply.todo(), indent + INDENT);
        if (reply.trial() != null) {
            reply.trial()
                    .then()
                    .forEach(
                            (result, ways) ->
                                    out.add(
                                            indent
                                                    + INDENT
                                                    + DialogStrings.format(
                                                            "TEXT_RESULT",
                                                            result,
                                                            ways.isEmpty()
                                                                    ? DialogStrings.format(
                                                                            "TEXT_END")
                                                                    : DialogStrings.format(
                                                                            "TEXT_GO",
                                                                            ways(ways)))));
        }
        if (isNested) {
            line(reply.next().getFirst().go(), depth + 1);
        }
    }

    private List<String> limits(@NonNull Dialog.Reply<T, E> reply) {
        final List<String> limits = new ArrayList<>();
        if (reply.test() != null) {
            limits.add(DialogStrings.format("TEXT_IF", reply.test()));
        }
        if (!reply.with().isEmpty()) {
            limits.add(DialogStrings.format("TEXT_WITH", String.join(", ", reply.with())));
        }
        reply.needs().forEach(need -> limits.add(DialogStrings.format("TEXT_NEEDS", need.test())));
        if (reply.price() != null) {
            limits.add(DialogStrings.format("TEXT_PRICE", reply.price()));
        }
        if (reply.use() != null) {
            limits.add(DialogStrings.format("TEXT_USE", reply.use()));
        }
        if (reply.isOnce()) {
            limits.add(DialogStrings.format("TEXT_ONCE"));
        }
        final Dialog.Trial<T> trial = reply.trial();
        if (trial != null) {
            limits.add(DialogStrings.format("TEXT_CHECK", trial.check(), trial.difficulty()));
            trial.helps()
                    .forEach(one -> limits.add(DialogStrings.format("TEXT_HELPS", one.test())));
            trial.hurts()
                    .forEach(one -> limits.add(DialogStrings.format("TEXT_HURTS", one.test())));
            if (trial.canRetry()) {
                limits.add(DialogStrings.format("TEXT_RETRY"));
            }
        }
        return limits;
    }

    private void said(@NonNull String name, @NonNull String speaker, @NonNull String indent) {
        final Words found = words.apply(name);
        if (found == null) {
            return;
        }
        for (Words.Way way : found.ways()) {
            final String when =
                    way.when().isEmpty() ? "" : "(" + String.join(", ", way.when()) + ") ";
            if (way.said().size() == 1 && way.said().getFirst().who() == null) {
                out.add(indent + when + quote(way.said().getFirst().text()));
                continue;
            }
            if (!when.isEmpty()) {
                out.add(indent + when.strip());
            }
            for (Words.Said said : way.said()) {
                out.add(
                        indent
                                + upper(said.who() == null ? speaker : said.who())
                                + ": "
                                + quote(said.text()));
            }
        }
        todo(found.todo(), indent);
    }

    private void does(@NonNull List<E> all, @NonNull String indent) {
        if (!all.isEmpty()) {
            out.add(
                    indent
                            + DialogStrings.format(
                                    "TEXT_DOES",
                                    all.stream().map(effects).collect(Collectors.joining(", "))));
        }
    }

    private void todo(String todo, @NonNull String indent) {
        if (todo != null) {
            out.add(indent + DialogStrings.format("TEXT_TODO", todo));
        }
    }

    private static <T> String ways(@NonNull List<Dialog.Branch<T>> ways) {
        return ways.stream()
                .map(
                        way ->
                                way.test() == null
                                        ? way.go()
                                        : DialogStrings.format("TEXT_WAY", way.go(), way.test()))
                .collect(Collectors.joining(", "));
    }

    private static String quote(@NonNull String text) {
        return '"' + text + '"';
    }

    private static String upper(@NonNull String role) {
        return role.toUpperCase(Locale.ROOT);
    }
}
