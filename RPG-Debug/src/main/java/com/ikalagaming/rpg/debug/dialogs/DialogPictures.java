package com.ikalagaming.rpg.debug.dialogs;

import com.ikalagaming.dialog.editor.window.DialogWindow;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.ui.automation.Steps;
import com.ikalagaming.launcher.events.Shutdown;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Writes a small conversation like someone with a mouse and a keyboard, tries it out, and saves
 * what that looks like.
 */
@Slf4j
public final class DialogPictures {

    /** How many frames it takes until what is kept between frames has settled. */
    private static final int SETTLE_FRAMES = 12;

    /** How many frames to wait before the first picture. */
    private static final int LOAD_FRAMES = 60;

    /** How long to look for something, in seconds. */
    private static final double WAIT = 3;

    /** Where the window's items are. */
    private static final String SCOPE = "window=" + DialogWindow.WINDOW_NAME;

    /** Where the items of its popups are, too. */
    private static final String ANYWHERE = "*";

    /**
     * Copy packs, so that nothing is written into the real ones.
     *
     * @param from The folder they are in.
     * @param to Where to put a folder with them.
     * @return That folder.
     */
    public static Path copy(@NonNull Path from, @NonNull Path to) {
        final Path out = to.resolve("packs");
        try (Stream<Path> all = Files.walk(from)) {
            for (Path one : (Iterable<Path>) all::iterator) {
                final Path there = out.resolve(from.relativize(one).toString());
                if (Files.isDirectory(one)) {
                    Files.createDirectories(there);
                } else {
                    Files.copy(one, there, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }

    /**
     * Go through the window. Then the game stops.
     *
     * @param graphics The plugin's graphics.
     * @param folder Where to save the pictures.
     */
    public static void take(@NonNull GraphicsContext graphics, @NonNull Path folder) {
        final Thread thread = new Thread(() -> run(graphics, folder), "rpg-debug-dialog-pictures");
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * One picture.
     *
     * @param name What to call it.
     * @param steps What to do before.
     */
    private record Shot(@NonNull String name, @NonNull Consumer<Steps> steps) {}

    private static final List<Shot> SHOTS =
            List.of(
                    new Shot("start", steps -> steps.frames(LOAD_FRAMES)),
                    new Shot("line", steps -> steps.clickItem(SCOPE, "##row wants_hat")),
                    new Shot("reply", steps -> steps.clickItem(SCOPE, "##text talk_out_of pick 0")),
                    new Shot(
                            "played",
                            steps ->
                                    steps.clickItem(SCOPE, "Start")
                                            .clickItem(SCOPE, "##answer ask_wrong")
                                            .clickItem(SCOPE, "##answer ask_why")),
                    new Shot("tried", steps -> steps.clickItem(SCOPE, "##answer talk_out_of")),
                    new Shot("failed", steps -> steps.clickItem(SCOPE, "It goes: failure")),
                    new Shot(
                            "new",
                            steps ->
                                    steps.clickItem(SCOPE, "New conversation")
                                            .clickItem(ANYWHERE, "With##who")
                                            .clickItem(ANYWHERE, "walker")
                                            .typeItem(ANYWHERE, "##first", "Nice morning.")),
                    new Shot("begun", steps -> steps.clickItem(ANYWHERE, "Write it")),
                    new Shot(
                            "written",
                            steps -> {
                                steps.clickItem(SCOPE, "##text hello hello 0")
                                        .frames(SETTLE_FRAMES);
                                type(steps, Key.TAB, "Ask about the road");
                                type(steps, Key.ENTER, "It goes over the hill.");
                                type(steps, Key.TAB, "Ask what is there");
                                type(steps, Key.ENTER, "Sheep.");
                                steps.key(Key.ENTER);
                            }),
                    new Shot(
                            "tried_out",
                            steps ->
                                    steps.clickItem(SCOPE, "Start")
                                            .frames(SETTLE_FRAMES)
                                            .clickItem(SCOPE, "##answer ask_about_the_road")),
                    new Shot(
                            "effect",
                            steps ->
                                    steps.clickItem(SCOPE, "##row sheep")
                                            .clickItem(SCOPE, "##add effect")
                                            .clickItem(ANYWHERE, "Remember")
                                            .frames(SETTLE_FRAMES)
                                            .clickItem(SCOPE, "New memory")
                                            .typeItem(ANYWHERE, "##made0", "saw_sheep")),
                    new Shot("made", steps -> steps.clickItem(ANYWHERE, "Make it")),
                    new Shot("undone", steps -> steps.clickItem(SCOPE, "Undo")));

    /** Go on with something new and write it. */
    private static void type(Steps steps, Key how, String text) {
        steps.key(how).frames(SETTLE_FRAMES).chars(text).frames(SETTLE_FRAMES);
    }

    private static void run(@NonNull GraphicsContext graphics, @NonNull Path folder) {
        try {
            for (Shot shot : SHOTS) {
                graphics.ui()
                        .automate(
                                steps -> {
                                    steps.timeout(WAIT);
                                    shot.steps().accept(steps);
                                    steps.frames(SETTLE_FRAMES);
                                })
                        .join();
                save(folder, shot.name());
            }
        } catch (RuntimeException e) {
            log.warn("No more pictures", e);
            save(folder, "stopped");
        } finally {
            new Shutdown().fire();
        }
    }

    private static void save(Path folder, String name) {
        GraphicsManager.getRenderInstance().saveWindow(folder.resolve(name + ".png")).join();
    }

    private DialogPictures() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
