package com.ikalagaming.dialog.editor.window;

import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.dialog.Words;
import com.ikalagaming.dialog.editor.Problem;
import com.ikalagaming.dialog.editor.Project;
import com.ikalagaming.dialog.editor.edit.Draft;
import com.ikalagaming.dialog.editor.edit.Editor;
import com.ikalagaming.dialog.editor.edit.Entry;
import com.ikalagaming.dialog.editor.edit.Outline;
import com.ikalagaming.dialog.editor.edit.Row;
import com.ikalagaming.dialog.editor.edit.Writing;
import com.ikalagaming.dialog.editor.play.Play;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NonNull;

import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * What everything in the window is about: the conversation that is written, what is selected in it,
 * and what is played. Changes wait until the frame is drawn, so all of it shows the same.
 *
 * @param <T> What conditions are.
 * @param <E> What effects are.
 */
@Getter(AccessLevel.PACKAGE)
final class Desk<T, E> {

    /** How often to look for files that something else changed, in nanoseconds. */
    private static final long OFTEN = 1_000_000_000L;

    /** Something that is still to be done. */
    record Todo(@NonNull String dialog, Entry entry, @NonNull String text) {}

    /** What changes files. */
    private final Editor<T, E> editor;

    /** The ID of the conversation, or null if there is none. */
    private String dialog;

    /** The line or reply that is selected, or null for the whole conversation. */
    private Entry selected;

    /** The language that is written. */
    private String language;

    /** What is played. */
    private Play<T, E> play;

    /** The conversation as a script. */
    private List<Row> rows = List.of();

    /** The files of the conversation, only to look at, or null if they are broken. */
    private Writing now;

    /** Everything that is still to be done, in all conversations. */
    private List<Todo> todos = List.of();

    /** The text box with the change that couldn't be made, or null. */
    private String refusedAt;

    /** Whether the script still has to be scrolled to what is selected. */
    private boolean isToScroll;

    private int shown = -1;
    private long looked = System.nanoTime();
    private final List<Runnable> waiting = new ArrayList<>();

    /**
     * Show the conversations of a game.
     *
     * @param editor What changes files.
     * @param dialog The ID of the first to show, or null for any.
     */
    Desk(@NonNull Editor<T, E> editor, String dialog) {
        this.editor = editor;
        language = project().languages().getFirst();
        play = new Play<>(project(), language);
        if (dialog != null && project().dialogs().containsKey(dialog)) {
            this.dialog = dialog;
        } else if (!project().dialogs().isEmpty()) {
            this.dialog = project().dialogs().firstKey();
        }
        update();
    }

    /**
     * Everything there is.
     *
     * @return The project.
     */
    Project<T, E> project() {
        return editor.getProject();
    }

    /**
     * The conversation that is written.
     *
     * @return It, or null if there is none.
     */
    Dialog<T, E> current() {
        return dialog == null ? null : project().dialogs().get(dialog);
    }

    /**
     * A line of the conversation.
     *
     * @param entry Which.
     * @return It, or null if it isn't one.
     */
    Dialog.Line<T, E> line(Entry entry) {
        return entry == null || !entry.isLine() || current() == null
                ? null
                : current().lines().get(entry.name());
    }

    /**
     * A reply of the conversation.
     *
     * @param entry Which.
     * @return It, or null if it isn't one.
     */
    Dialog.Reply<T, E> reply(Entry entry) {
        return entry == null || entry.isLine() || current() == null
                ? null
                : current().replies().get(entry.name());
    }

    /**
     * The conversation that a line or a reply is written in.
     *
     * @param entry Which.
     * @return The ID, or null if there is no such entry.
     */
    String from(@NonNull Entry entry) {
        final Dialog.Line<T, E> line = line(entry);
        final Dialog.Reply<T, E> reply = reply(entry);
        return line != null ? line.from() : reply != null ? reply.from() : null;
    }

    /**
     * Whether something can be changed here.
     *
     * @param entry What.
     * @return False if it is from a parent, or the file is broken.
     */
    boolean canChange(@NonNull Entry entry) {
        return now != null && Objects.equals(dialog, from(entry));
    }

    /**
     * The whole ID of a conversation.
     *
     * @param id What the file of the current one calls it.
     * @return The ID.
     */
    String whole(@NonNull String id) {
        if (project().dialogs().containsKey(id)) {
            return id;
        }
        return project().dialogs().keySet().stream()
                .filter(one -> project().within(dialog, one).equals(id))
                .findFirst()
                .orElse(id);
    }

    /**
     * What something is about, short enough for a list.
     *
     * @param dialog The conversation.
     * @param entry The line or reply.
     * @return How the menu calls it or the first thing that is said, or empty.
     */
    String gist(@NonNull String dialog, @NonNull Entry entry) {
        if (!project().dialogs().containsKey(dialog)) {
            return "";
        }
        for (String code : List.of(language, project().languages().getFirst())) {
            final String pick = project().pick(dialog, entry.name(), code);
            if (pick != null && !entry.isLine()) {
                return pick;
            }
            final List<Words.Way> ways = project().said(dialog, entry.name(), code);
            if (!ways.isEmpty()) {
                return ways.getFirst().said().getFirst().text();
            }
        }
        return "";
    }

    /**
     * Do something once the frame is drawn.
     *
     * @param what What.
     */
    void later(@NonNull Runnable what) {
        waiting.add(what);
    }

    /**
     * Look at something else.
     *
     * @param dialog The ID of the conversation.
     * @param entry The line or reply, or null for the whole conversation.
     */
    void select(@NonNull String dialog, Entry entry) {
        later(
                () -> {
                    if (!project().dialogs().containsKey(dialog)) {
                        return;
                    }
                    isToScroll = !dialog.equals(this.dialog) || !Objects.equals(entry, selected);
                    if (!dialog.equals(this.dialog)) {
                        shown = -1;
                    }
                    this.dialog = dialog;
                    selected = entry;
                });
    }

    /** Note that the script was scrolled. */
    void scrolled() {
        isToScroll = false;
    }

    /**
     * Write another language.
     *
     * @param code What the files call it.
     */
    void write(@NonNull String code) {
        later(
                () -> {
                    language = code;
                    shown = -1;
                });
    }

    /**
     * Change files.
     *
     * @param id What it is done with, to show there if it isn't possible.
     * @param what What it is, in words.
     * @param how Does it, and says what to select then, or null to leave that.
     * @param then Told what was selected, if it was possible.
     */
    void change(
            @NonNull String id,
            @NonNull String what,
            @NonNull Function<Writing, Entry> how,
            Consumer<Entry> then) {
        final String about = dialog;
        final String code = language;
        later(
                () -> {
                    final Entry[] next = {null};
                    final boolean isDone =
                            editor.change(
                                    what,
                                    draft ->
                                            next[0] =
                                                    how.apply(
                                                            new Writing(
                                                                    project(), draft, about,
                                                                    code)));
                    refusedAt = isDone ? null : id;
                    if (isDone && next[0] != null && about.equals(dialog)) {
                        isToScroll = !next[0].equals(selected);
                        selected = next[0];
                    }
                    if (isDone && then != null) {
                        then.accept(next[0]);
                    }
                });
    }

    /**
     * Change files and leave selected what is.
     *
     * @param id What it is done with, to show there if it isn't possible.
     * @param what What it is, in words.
     * @param how Does it.
     */
    void change(@NonNull String id, @NonNull String what, @NonNull Consumer<Writing> how) {
        change(
                id,
                what,
                writing -> {
                    how.accept(writing);
                    return null;
                },
                null);
    }

    /**
     * Begin a new conversation and look at it.
     *
     * @param id What it is done with, to show there if it isn't possible.
     * @param name The ID of the conversation.
     * @param how Writes it.
     */
    void begin(@NonNull String id, @NonNull String name, @NonNull Consumer<Writing> how) {
        final String code = language;
        later(
                () -> {
                    final boolean isDone =
                            editor.change(
                                    "New conversation " + name,
                                    draft -> how.accept(new Writing(project(), draft, name, code)));
                    refusedAt = isDone ? null : id;
                    if (isDone) {
                        dialog = name;
                        selected = Entry.line(Writing.FIRST_LINE);
                        shown = -1;
                    }
                });
    }

    /** Go back to what the files say after a change that wasn't possible. */
    void forgetRefusal() {
        refusedAt = null;
        editor.forgetRefusals();
    }

    /** Play as if nothing had been played before. */
    void forget() {
        later(() -> play = new Play<>(project(), language));
    }

    /** Take back the last change. */
    void undo() {
        later(
                () -> {
                    refusedAt = null;
                    editor.undo();
                });
    }

    /** Do again what was taken back. */
    void redo() {
        later(
                () -> {
                    refusedAt = null;
                    editor.redo();
                });
    }

    /** Do everything that waited for the frame to be drawn. */
    void update() {
        final List<Runnable> all = List.copyOf(waiting);
        waiting.clear();
        all.forEach(Runnable::run);
        final long time = System.nanoTime();
        if (time - looked > OFTEN) {
            looked = time;
            editor.refresh();
        }
        if (shown == editor.getVersion()) {
            return;
        }
        shown = editor.getVersion();
        if (dialog == null || current() == null) {
            dialog = project().dialogs().isEmpty() ? null : project().dialogs().firstKey();
            selected = null;
        }
        if (selected != null && from(selected) == null) {
            selected = null;
        }
        final Play<T, E> before = play;
        play = new Play<>(project(), language);
        play.resume(before);
        now = null;
        rows = List.of();
        if (dialog != null) {
            readCurrent();
        }
        findTodos();
    }

    private void readCurrent() {
        final TreeSet<String> entrances = new TreeSet<>();
        for (String line : current().lines().keySet()) {
            if (!project().uses(dialog, line).isEmpty()) {
                entrances.add(line);
            }
        }
        rows = Outline.of(current(), entrances);
        try {
            now = new Writing(project(), new Draft(), dialog, language);
        } catch (IllegalArgumentException | UncheckedIOException e) {
            // The problems say what is wrong with it
            now = null;
        }
    }

    private void findTodos() {
        final List<Todo> out = new ArrayList<>();
        final String first = project().languages().getFirst();
        for (Dialog<T, E> one : project().dialogs().values()) {
            one.lines()
                    .forEach(
                            (name, line) -> {
                                if (line.from().equals(one.id())) {
                                    findTodo(out, one.id(), Entry.line(name), line.todo(), first);
                                }
                            });
            one.replies()
                    .forEach(
                            (name, reply) -> {
                                if (reply.from().equals(one.id())) {
                                    findTodo(out, one.id(), Entry.reply(name), reply.todo(), first);
                                }
                            });
        }
        todos = List.copyOf(out);
    }

    private void findTodo(
            List<Todo> out, String dialog, Entry entry, String todo, String language) {
        if (todo != null) {
            out.add(new Todo(dialog, entry, todo));
        }
        final Words words = project().find(dialog, entry.name(), language);
        if (words != null && words.todo() != null) {
            out.add(new Todo(dialog, entry, words.todo()));
        }
    }

    /**
     * How much is still to be done in each conversation.
     *
     * @return The numbers, by ID.
     */
    Map<String, Integer> todoCounts() {
        final Map<String, Integer> out = new HashMap<>();
        todos.forEach(one -> out.merge(one.dialog(), 1, Integer::sum));
        return out;
    }

    /**
     * What a problem is about.
     *
     * @param problem The problem.
     * @return The line or reply, or null if it isn't about one.
     */
    Entry about(@NonNull Problem problem) {
        final String[] steps = problem.field().split("[.\\[]");
        final Dialog<T, E> in =
                problem.dialog() == null ? null : project().dialogs().get(problem.dialog());
        for (int i = 0; in != null && i < Math.min(2, steps.length); ++i) {
            if (in.replies().containsKey(steps[i])) {
                return Entry.reply(steps[i]);
            }
            if (in.lines().containsKey(steps[i])) {
                return Entry.line(steps[i]);
            }
        }
        return null;
    }
}
