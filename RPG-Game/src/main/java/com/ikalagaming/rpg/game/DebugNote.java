package com.ikalagaming.rpg.game;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.component.GuiWindow;
import com.ikalagaming.graphics.gui.data.Viewport;
import com.ikalagaming.graphics.gui.enums.Condition;
import com.ikalagaming.graphics.gui.flags.WindowFlags;
import com.ikalagaming.graphics.gui.util.Color;

import lombok.NonNull;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Text for whoever is making the game, over the game and apart from what players read in its log.
 * There is one note at a time.
 */
final class DebugNote extends GuiWindow {

    static final String WINDOW_NAME = "RPG debug note";

    /** A click goes through it, to the game. */
    private static final int FIXED =
            WindowFlags.NO_DECORATION
                    | WindowFlags.NO_INPUTS
                    | WindowFlags.NO_SAVED_SETTINGS
                    | WindowFlags.NO_FOCUS_ON_APPEARING
                    | WindowFlags.NO_DOCKING
                    | WindowFlags.ALWAYS_AUTO_RESIZE;

    private static final int GOOD = Color.rgba(150, 230, 150, 255);
    private static final int BAD = Color.rgba(255, 170, 90, 255);

    /** How long a note is shown that asks for nothing, in nanoseconds. */
    private static final long SHORT = TimeUnit.SECONDS.toNanos(4);

    /** How far it is from the right, and from the top, below the button for the menu. */
    private static final float EDGE = 12;

    private static final float TOP = 60;
    private static final float WIDTH = 480;

    /** What it says, or empty. */
    private List<String> lines = List.of();

    /** Whether it stays until there is another. */
    private boolean isKept;

    /** When it was first shown. */
    private long since;

    DebugNote() {
        super(WINDOW_NAME, FIXED);
        visible = true;
    }

    /**
     * Show another note instead of the one before.
     *
     * @param text Its lines.
     * @param isKept Whether it stays until there is another, since there is something to be done.
     */
    void show(@NonNull List<String> text, boolean isKept) {
        lines = List.copyOf(text);
        this.isKept = isKept;
        since = System.nanoTime();
    }

    /** Show nothing. */
    void clear() {
        lines = List.of();
    }

    @Override
    public void draw(final int width, final int height) {
        if (lines.isEmpty()) {
            return;
        }
        if (!isKept && System.nanoTime() - since > SHORT) {
            clear();
            return;
        }
        final Viewport screen = IkGui.getMainViewport();
        IkGui.setNextWindowPos(
                screen.position.x + screen.size.x - EDGE,
                screen.position.y + TOP,
                Condition.ALWAYS,
                1,
                0);
        if (IkGui.begin("##debug note", null, FIXED)) {
            IkGui.pushTextWrapPos(WIDTH);
            for (int i = 0; i < lines.size(); ++i) {
                IkGui.textColored(isKept ? BAD : GOOD, lines.get(i));
            }
            IkGui.popTextWrapPos();
        }
        IkGui.end();
    }
}
