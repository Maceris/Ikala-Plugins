package com.ikalagaming.dialog.editor.edit;

import com.ikalagaming.dialog.Dialog;

import lombok.NonNull;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Puts a conversation into the order people read it in: each line, what can be answered below it,
 * and what that leads to below that. Every line is there in full once, and only named wherever else
 * something leads to it.
 *
 * @param <T> What conditions are.
 * @param <E> What effects are.
 */
public final class Outline<T, E> {

    /** How deep lines go below each other before the next one starts at the edge again. */
    private static final int DEEPEST = 5;

    private final Dialog<T, E> dialog;
    private final List<Row> rows = new ArrayList<>();

    /** The lines that are there already, or will be. */
    private final Set<String> done = new HashSet<>();

    /** The lines that are to come at the edge. */
    private final Deque<String> later = new ArrayDeque<>();

    private Outline(Dialog<T, E> dialog) {
        this.dialog = dialog;
    }

    /**
     * Write a conversation down.
     *
     * @param dialog The conversation.
     * @param entrances The lines that something other than a conversation leads to.
     * @param <T> What conditions are.
     * @param <E> What effects are.
     * @return Its rows. Lines nothing leads to come last, except those of its parent, which aren't
     *     there.
     */
    public static <T, E> List<Row> of(
            @NonNull Dialog<T, E> dialog, @NonNull Set<String> entrances) {
        final Outline<T, E> out = new Outline<>(dialog);
        dialog.start().forEach(way -> out.plan(way.go()));
        entrances.forEach(out::plan);
        out.writeLater();
        for (String name : dialog.lines().keySet()) {
            if (!out.done.contains(name) && dialog.lines().get(name).from().equals(dialog.id())) {
                out.plan(name);
                out.writeLater();
            }
        }
        final Set<String> offered = new LinkedHashSet<>();
        dialog.lines().values().forEach(line -> offered.addAll(dialog.answers(line)));
        dialog.replies()
                .forEach(
                        (name, reply) -> {
                            if (!offered.contains(name) && reply.from().equals(dialog.id())) {
                                out.reply(name, null, 0);
                                out.writeLater();
                            }
                        });
        return List.copyOf(out.rows);
    }

    private void plan(String name) {
        if (dialog.lines().containsKey(name) && done.add(name)) {
            later.add(name);
        }
    }

    private void writeLater() {
        while (!later.isEmpty()) {
            line(later.remove(), 0);
        }
    }

    private void line(String name, int depth) {
        final Dialog.Line<T, E> line = dialog.lines().get(name);
        final Entry entry = Entry.line(name);
        rows.add(new Row(Row.Kind.LINE, entry, null, null, null, null, depth));
        ways(entry, null, line.next(), depth + 1);
        line.replies().forEach(reply -> reply(reply, entry, depth + 1));
    }

    private void reply(String name, Entry under, int depth) {
        final Dialog.Reply<T, E> reply = dialog.replies().get(name);
        final Entry entry = Entry.reply(name);
        if (reply == null) {
            return;
        }
        final List<Dialog.Branch<T>> next = reply.next();
        final boolean isSimple =
                reply.trial() == null && next.size() == 1 && next.getFirst().test() == null;
        final String go = isSimple ? next.getFirst().go() : null;
        final boolean isBelow = isSimple && isNew(go, depth);
        rows.add(new Row(Row.Kind.REPLY, entry, under, null, null, isBelow ? null : go, depth));
        reply.menu().forEach(one -> reply(one, entry, depth + 1));
        if (isBelow) {
            line(go, depth + 1);
        } else if (reply.trial() != null) {
            for (Map.Entry<String, List<Dialog.Branch<T>>> way : reply.trial().then().entrySet()) {
                if (way.getValue().isEmpty()) {
                    rows.add(
                            new Row(
                                    Row.Kind.WAY,
                                    entry,
                                    null,
                                    way.getKey(),
                                    null,
                                    null,
                                    depth + 1));
                }
                ways(entry, way.getKey(), way.getValue(), depth + 1);
            }
        } else if (!isSimple) {
            ways(entry, null, next, depth + 1);
        }
    }

    private void ways(Entry from, String result, List<Dialog.Branch<T>> ways, int depth) {
        for (Dialog.Branch<T> way : ways) {
            final boolean isBelow = isNew(way.go(), depth);
            rows.add(
                    new Row(
                            Row.Kind.WAY,
                            from,
                            null,
                            result,
                            way.test() == null ? null : way.test().toString(),
                            way.go(),
                            depth));
            if (isBelow) {
                line(way.go(), depth + 1);
            }
        }
    }

    /** Whether a line is to be written right here. If it is too far in, it comes later. */
    private boolean isNew(String name, int depth) {
        if (!dialog.lines().containsKey(name) || !done.add(name)) {
            return false;
        }
        if (depth >= DEEPEST * 2) {
            later.add(name);
            return false;
        }
        return true;
    }
}
