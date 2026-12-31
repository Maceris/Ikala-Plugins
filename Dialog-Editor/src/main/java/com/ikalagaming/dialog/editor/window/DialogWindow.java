package com.ikalagaming.dialog.editor.window;

import com.ikalagaming.dialog.editor.Choice;
import com.ikalagaming.dialog.editor.EditorGame;
import com.ikalagaming.dialog.editor.Problem;
import com.ikalagaming.dialog.editor.edit.Editor;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.component.GuiWindow;
import com.ikalagaming.graphics.gui.enums.Condition;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.gui.flags.ChildFlags;
import com.ikalagaming.graphics.gui.flags.KeyModFlags;
import com.ikalagaming.graphics.gui.flags.WindowFlags;
import com.ikalagaming.graphics.gui.util.KeyChord;

import lombok.NonNull;

import java.util.List;

/**
 * The window conversations are written in: all of them on the left, one as a script in the middle,
 * what is selected of it on the right, and below that, playing it. Whatever is changed is in the
 * files at once. Render thread only.
 *
 * @param <T> What conditions are.
 * @param <E> What effects are.
 */
public final class DialogWindow<T, E> extends GuiWindow {

    /** The window's name. */
    public static final String WINDOW_NAME = "Conversations";

    /** The label of the button to take back a change. */
    static final String UNDO = "Undo";

    /** The name of the part with all conversations. */
    static final String TALKS = "talks";

    /** The name of the part with the script. */
    static final String SCRIPT = "script";

    /** The name of the part with what is selected. */
    static final String LINE = "line";

    /** The name of the part below the others. */
    static final String BELOW = "below";

    /** How wide the list of conversations is at first. */
    private static final float TALKS_WIDTH = 190;

    /** How much of the rest the script gets at first. */
    private static final float SCRIPT_PART = 0.58f;

    /** How much of the window is above playing at first. */
    private static final float UPPER_PART = 0.62f;

    private final Desk<T, E> desk;
    private final Boxes boxes;
    private final TalksPane talks;
    private final ScriptPane<T, E> script;
    private final LinePane<T, E> line;
    private final PlayPane play;
    private final Pickers pickers;

    /**
     * Show the conversations of a game.
     *
     * @param game The game.
     * @param dialog The ID of the conversation to show first, or null for any.
     */
    public DialogWindow(@NonNull EditorGame<T, E> game, String dialog) {
        super(WINDOW_NAME, WindowFlags.NONE);
        desk = new Desk<>(new Editor<>(game), dialog);
        boxes = new Boxes(desk);
        talks = new TalksPane(desk, boxes);
        script = new ScriptPane<>(desk, boxes);
        line = new LinePane<>(desk, boxes, script);
        play = new PlayPane(desk);
        pickers = new Pickers(desk);
    }

    @Override
    public void draw(final int width, final int height) {
        setNextWindowPosInMainWindow(0, 0, Condition.FIRST_USE_EVER);
        IkGui.setNextWindowSize(width, height, Condition.FIRST_USE_EVER);
        if (IkGui.begin(title, null, windowFlags)) {
            drawTop();
            final float high = IkGui.getContentRegionAvailableY() * UPPER_PART;
            if (IkGui.beginChild("upper", 0, high, ChildFlags.RESIZE_Y)) {
                drawUpper();
            }
            IkGui.endChild();
            if (IkGui.beginChild(BELOW, 0, 0)) {
                drawBelow();
            }
            IkGui.endChild();
            boxes.draw();
        }
        IkGui.end();
        desk.update();
    }

    private void drawTop() {
        final Editor<T, E> editor = desk.getEditor();
        step(UNDO, editor.lastChange(), KeyChord.of(KeyModFlags.CTRL, Key.Z), desk::undo);
        IkGui.sameLine();
        step("Redo", editor.lastUndone(), KeyChord.of(KeyModFlags.CTRL, Key.Y), desk::redo);
        IkGui.sameLine();
        final List<Choice> languages = desk.project().languages().stream().map(Choice::of).toList();
        final String picked = pickers.choice("Language", desk.getLanguage(), languages, 90);
        if (picked != null) {
            desk.write(picked);
        }
        if (desk.getRefusedAt() == null) {
            // Undo has no box to show it at
            for (String one : editor.getRefusals()) {
                Look.beside(Look.WRONG, one);
            }
        } else {
            Look.beside(Look.WRONG, "The last change isn't possible, so it isn't in the files");
        }
    }

    private static void step(String label, String what, int keys, Runnable how) {
        IkGui.beginDisabled(what == null);
        final boolean isPressed = IkGui.button(label);
        IkGui.setItemTooltip(what == null ? label : label + ": " + what);
        IkGui.endDisabled();
        if (what != null && (isPressed || IkGui.shortcut(keys))) {
            how.run();
        }
    }

    private void drawUpper() {
        if (IkGui.beginChild(TALKS, TALKS_WIDTH, 0, ChildFlags.BORDERS | ChildFlags.RESIZE_X)) {
            talks.draw();
        }
        IkGui.endChild();
        IkGui.sameLine();
        final float wide = IkGui.getContentRegionAvailableX() * SCRIPT_PART;
        if (IkGui.beginChild(SCRIPT, wide, 0, ChildFlags.BORDERS | ChildFlags.RESIZE_X)) {
            script.draw();
        }
        IkGui.endChild();
        IkGui.sameLine();
        if (IkGui.beginChild(LINE, 0, 0, ChildFlags.BORDERS)) {
            line.draw();
        }
        IkGui.endChild();
    }

    private void drawBelow() {
        if (!IkGui.beginTabBar("##tabs")) {
            return;
        }
        if (IkGui.beginTabItem("Play")) {
            play.draw();
            IkGui.endTabItem();
        }
        final List<Problem> problems = desk.getEditor().getProblems();
        if (IkGui.beginTabItem("Problems " + problems.size() + "###problems")) {
            drawProblems(problems);
            IkGui.endTabItem();
        }
        IkGui.endTabBar();
    }

    private void drawProblems(List<Problem> problems) {
        if (problems.isEmpty()) {
            IkGui.text("Nothing is wrong.");
        }
        int number = 0;
        for (Problem one : problems) {
            IkGui.pushID(number);
            ++number;
            Look.wrapped(
                    one.isError() ? Look.WRONG : Look.TODO,
                    one.file() + "  " + one.field() + ": " + one.message());
            if (IkGui.isItemClicked()) {
                talks.goTo(one);
            }
            IkGui.popID();
        }
    }
}
