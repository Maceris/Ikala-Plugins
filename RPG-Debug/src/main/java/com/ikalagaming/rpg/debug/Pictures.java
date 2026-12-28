package com.ikalagaming.rpg.debug;

import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.launcher.events.Shutdown;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.nio.file.Path;
import java.util.List;

/** Goes through the sentence window like someone with a mouse, and saves what it looks like. */
@Slf4j
final class Pictures {

    /** How many frames it takes until what is kept between frames has settled. */
    private static final int SETTLE_FRAMES = 45;

    /** How many frames to wait before the first picture. */
    private static final int LOAD_FRAMES = 240;

    /** How long to look for a row, in seconds. */
    private static final double WAIT = 0.5;

    /** Where the window's items are. */
    private static final String SCOPE = "window=" + SentenceWindow.WINDOW_NAME;

    /**
     * Save pictures of the window as it is, after typing something, with the mouse over some of its
     * rows, and after doing it. Then the game stops.
     *
     * @param graphics The plugin's graphics.
     * @param folder Where to save them.
     * @param text What to type.
     */
    static void take(
            @NonNull GraphicsContext graphics, @NonNull Path folder, @NonNull String text) {
        final Thread thread = new Thread(() -> run(graphics, folder, text), "rpg-debug-pictures");
        thread.setDaemon(true);
        thread.start();
    }

    private static void run(
            @NonNull GraphicsContext graphics, @NonNull Path folder, @NonNull String text) {
        try {
            graphics.ui().automate(steps -> steps.frames(LOAD_FRAMES)).join();
            save(folder, "start");
            graphics.ui()
                    .automate(
                            steps ->
                                    steps.typeItem(SCOPE, SentenceWindow.TEXT_ID, text)
                                            .frames(SETTLE_FRAMES))
                    .join();
            save(folder, "typed");
            for (String row :
                    List.of(
                            SentenceWindow.READING_ID + 0,
                            SentenceWindow.READING_ID + 1,
                            SentenceWindow.CHOICE_ID + "0_0",
                            SentenceWindow.CHOICE_ID + "0_1",
                            SentenceWindow.OPTION_ID + "0_0_1")) {
                try {
                    graphics.ui()
                            .automate(
                                    steps ->
                                            steps.timeout(WAIT)
                                                    .hoverItem(SCOPE, row)
                                                    .frames(SETTLE_FRAMES))
                            .join();
                    save(folder, row.replaceAll("\\W", ""));
                } catch (RuntimeException e) {
                    // Not every sentence has all of them
                    log.info("No picture of {}: {}", row, e.getMessage());
                }
            }
            graphics.ui()
                    .automate(
                            steps ->
                                    steps.clickItem(SCOPE, SentenceWindow.DO_ID)
                                            .frames(SETTLE_FRAMES))
                    .join();
            save(folder, "done");
        } finally {
            new Shutdown().fire();
        }
    }

    private static void save(@NonNull Path folder, @NonNull String name) {
        GraphicsManager.getRenderInstance().saveWindow(folder.resolve(name + ".png")).join();
    }

    private Pictures() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
