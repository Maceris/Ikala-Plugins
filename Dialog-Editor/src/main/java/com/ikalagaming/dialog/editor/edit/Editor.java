package com.ikalagaming.dialog.editor.edit;

import com.ikalagaming.dialog.editor.EditorGame;
import com.ikalagaming.dialog.editor.Problem;
import com.ikalagaming.dialog.editor.Project;

import lombok.Getter;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Changes conversations and writes that into their files at once. Every change can be taken back.
 *
 * <p>A change after which there would be a new error isn't kept, so the game can always be played.
 *
 * @param <T> What conditions are.
 * @param <E> What effects are.
 */
@Slf4j
public final class Editor<T, E> {

    /** The most changes that can be taken back. */
    private static final int MOST = 500;

    /** The game. */
    private final EditorGame<T, E> game;

    /** Everything there is. */
    @Getter private Project<T, E> project;

    /** What is wrong now, even if {@link #project} is from before that. */
    @Getter private List<Problem> problems;

    /** How often {@link #project} was read. */
    @Getter private int version;

    /** Why the last change wasn't made, or empty. */
    @Getter private List<String> refusals = List.of();

    private final Deque<Change> done = new ArrayDeque<>();
    private final Deque<Change> undone = new ArrayDeque<>();

    /** When each file was changed last. */
    private Map<Path, String> stamps;

    /**
     * Read everything.
     *
     * @param game The game.
     */
    public Editor(@NonNull EditorGame<T, E> game) {
        this.game = game;
        project = game.load();
        problems = project.problems();
        stamps = stamps();
    }

    /**
     * Change some files.
     *
     * @param what What is done, in words, such as "Add a reply".
     * @param how Does it. If it throws an {@link IllegalArgumentException}, nothing is changed.
     * @return Whether it was done. If not, {@link #getRefusals} says why.
     */
    public boolean change(@NonNull String what, @NonNull Consumer<Draft> how) {
        refusals = List.of();
        final Change change;
        try {
            final Draft draft = new Draft();
            how.accept(draft);
            change = draft.finish(what);
        } catch (IllegalArgumentException | UncheckedIOException e) {
            return refuse(List.of(String.valueOf(e.getMessage())));
        }
        if (change.files().isEmpty()) {
            return true;
        }
        if (!write(change)) {
            return false;
        }
        final Project<T, E> now = game.load();
        final List<String> wrong = wrong(now);
        if (!wrong.isEmpty()) {
            write(change.undone());
            stamps = stamps();
            return refuse(wrong);
        }
        take(now);
        done.push(change);
        undone.clear();
        while (done.size() > MOST) {
            done.removeLast();
        }
        return true;
    }

    /** What is an error now that wasn't before. */
    private List<String> wrong(Project<T, E> now) {
        final Set<Problem> before = new HashSet<>(problems);
        final List<String> out = new ArrayList<>();
        for (Problem problem : now.problems()) {
            if (problem.isError() && !before.contains(problem)) {
                out.add(
                        problem.file()
                                + (problem.field().isEmpty() ? "" : " " + problem.field())
                                + ": "
                                + problem.message());
            }
        }
        return out;
    }

    private boolean refuse(List<String> why) {
        refusals = List.copyOf(why);
        return false;
    }

    /** Forget why the last change wasn't made. */
    public void forgetRefusals() {
        refusals = List.of();
    }

    private boolean write(Change change) {
        try {
            final Path other = TextFiles.write(change);
            return other == null
                    || refuse(List.of(other.getFileName() + " was changed by something else"));
        } catch (IOException e) {
            log.warn("Can't write a conversation", e);
            return refuse(List.of(String.valueOf(e.getMessage())));
        }
    }

    private void take(Project<T, E> now) {
        problems = now.problems();
        // Without the conversations, there would be nothing to look at until it is fixed
        if (!now.dialogs().isEmpty() || project.dialogs().isEmpty()) {
            project = now;
        }
        stamps = stamps();
        ++version;
    }

    /**
     * What was changed last.
     *
     * @return What {@link #undo} takes back, or null if nothing.
     */
    public String lastChange() {
        return done.isEmpty() ? null : done.peek().what();
    }

    /**
     * What was taken back last.
     *
     * @return What {@link #redo} does again, or null if nothing.
     */
    public String lastUndone() {
        return undone.isEmpty() ? null : undone.peek().what();
    }

    /**
     * Take back the last change.
     *
     * @return Whether that was possible. It isn't if something else changed one of its files.
     */
    public boolean undo() {
        return move(done, undone, true);
    }

    /**
     * Do again what was taken back.
     *
     * @return Whether that was possible.
     */
    public boolean redo() {
        return move(undone, done, false);
    }

    private boolean move(Deque<Change> from, Deque<Change> to, boolean isBack) {
        refusals = List.of();
        if (from.isEmpty()) {
            return false;
        }
        final Change change = from.peek();
        if (!write(isBack ? change.undone() : change)) {
            return false;
        }
        to.push(from.pop());
        take(game.load());
        return true;
    }

    /**
     * Read everything again if somebody else changed any files.
     *
     * @return Whether anything was read.
     */
    public boolean refresh() {
        if (stamps().equals(stamps)) {
            return false;
        }
        take(game.load());
        return true;
    }

    /** When the files of conversations were changed, and which there are. */
    private Map<Path, String> stamps() {
        final Set<Path> all = new HashSet<>(project.others());
        for (String dialog : project.dialogs().keySet()) {
            all.add(project.logic(dialog));
            for (String language : project.languages()) {
                all.add(project.words(dialog, language));
            }
        }
        final Map<Path, String> out = new HashMap<>();
        for (Path path : all) {
            // Folders change when files are added or taken away
            final Path folder = path.toAbsolutePath().getParent();
            out.computeIfAbsent(folder, Editor::stamp);
            out.put(path, stamp(path));
        }
        return out;
    }

    private static String stamp(Path path) {
        try {
            return Files.exists(path)
                    ? Files.getLastModifiedTime(path)
                            + (Files.isDirectory(path) ? "" : " " + Files.size(path))
                    : "";
        } catch (IOException e) {
            return Objects.toString(e.getMessage());
        }
    }
}
