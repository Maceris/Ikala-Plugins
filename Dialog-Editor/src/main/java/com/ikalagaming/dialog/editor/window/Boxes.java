package com.ikalagaming.dialog.editor.window;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.IkGuiInternal;
import com.ikalagaming.graphics.gui.data.IkString;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.gui.flags.InputTextFlags;
import com.ikalagaming.graphics.gui.flags.WindowFlags;

import lombok.NonNull;

import java.util.HashMap;
import java.util.Map;

/**
 * Text boxes that show what files say, and tell what was typed once it is done. If the file changes
 * in the meantime, they ask which of the two to keep.
 */
final class Boxes {

    /** The most that can be typed at once. */
    private static final int LONGEST = 4000;

    private static final String ASK = "Changed by something else";

    /** One text box. */
    private static final class Box {
        private final IkString text = new IkString(LONGEST);

        /** What the file said when that was put into the box last. */
        private String shown;

        /** What the file said when somebody began to type. */
        private String before;

        private boolean isTyping;

        /** What to go on with after it was asked about, or null. */
        private String kept;
    }

    /**
     * What happened to a text box.
     *
     * @param text What was typed, or null if it isn't done, or the same as before.
     * @param isEnter Whether Enter was pressed.
     * @param isTab Whether Tab was pressed.
     * @param isLeft Whether it isn't typed into any more.
     */
    record Typed(String text, boolean isEnter, boolean isTab, boolean isLeft) {}

    private final Desk<?, ?> desk;
    private final Map<String, Box> all = new HashMap<>();

    /** The box that is asked about, or null. */
    private Box asked;

    /** What it is about, to go back there. */
    private Runnable goBack;

    /**
     * Make boxes.
     *
     * @param desk What they are about.
     */
    Boxes(@NonNull Desk<?, ?> desk) {
        this.desk = desk;
    }

    /**
     * Show a box with one line.
     *
     * @param id What it is for, which is also its label.
     * @param value What the file says.
     * @param hint What it shows while it is empty.
     * @param width How wide it is. Less than 0 leaves that much room beside it.
     * @return What was typed, or null if nothing.
     */
    String line(@NonNull String id, @NonNull String value, @NonNull String hint, float width) {
        final Box box = box(id, value);
        IkGui.setNextItemWidth(width);
        IkGui.inputTextWithHint(id, hint, box.text);
        return finish(id, box, value, false, false).text();
    }

    /**
     * Show a box that grows with what is in it.
     *
     * @param id What it is for, which is also its label.
     * @param value What the file says.
     * @return What happened to it.
     */
    Typed tall(@NonNull String id, @NonNull String value) {
        final Box box = box(id, value);
        final float width = IkGui.getContentRegionAvailableX();
        final float pad = IkGui.getFrameHeight() - IkGui.getTextLineHeight();
        // The box needs some room for its cursor, so text can break earlier in it
        final String text = box.text.isEmpty() ? " " : box.text.get();
        final float height = IkGui.calcTextSize(text, false, width - 2 * pad - 2).y + pad;
        final boolean isEnter =
                IkGui.inputTextMultiline(
                        id,
                        box.text,
                        width,
                        height + 1,
                        InputTextFlags.WORD_WRAP
                                | InputTextFlags.ENTER_RETURNS_TRUE
                                | InputTextFlags.CTRL_ENTER_FOR_NEW_LINE);
        IkGui.setItemKeyOwner(Key.TAB);
        final boolean isTab = IkGui.isItemActive() && IkGui.isKeyPressed(Key.TAB, false);
        if (isTab) {
            // Enter does that by itself. Another box with the same ID would go on with this text
            IkGuiInternal.clearActiveID();
        }
        return finish(id, box, value, isEnter, isTab);
    }

    private Box box(String id, String value) {
        final Box box = all.computeIfAbsent(id, key -> new Box());
        if (!box.isTyping
                && !id.equals(desk.getRefusedAt())
                && box != asked
                && !value.equals(box.shown)) {
            box.text.set(value, true);
            box.shown = value;
        }
        return box;
    }

    private Typed finish(String id, Box box, String value, boolean isEnter, boolean isTab) {
        if (IkGui.isItemActivated()) {
            box.before = value;
            box.isTyping = true;
        }
        if (box.kept != null) {
            final String kept = box.kept;
            box.kept = null;
            return new Typed(kept, false, false, true);
        }
        final boolean isLeft = isTab || isEnter || IkGui.isItemDeactivated();
        String out = null;
        if (isLeft && box.isTyping) {
            box.isTyping = false;
            out = box.text.get().replace('\n', ' ').strip();
            box.shown = out;
            if (out.equals(box.before)) {
                out = null;
                if (id.equals(desk.getRefusedAt())) {
                    desk.forgetRefusal();
                }
            } else if (!value.equals(box.before)) {
                ask(box);
                out = null;
            }
        }
        if (id.equals(desk.getRefusedAt())) {
            refusal();
        }
        return new Typed(out, isEnter, isTab, isLeft);
    }

    /** Say why the last change wasn't made. */
    void refusal() {
        desk.getEditor().getRefusals().forEach(one -> Look.wrapped(Look.WRONG, one));
        if (IkGui.smallButton("Put back what the file says")) {
            desk.forgetRefusal();
        }
    }

    /**
     * Say why something with an ID wasn't done, if it was the last.
     *
     * @param id The ID.
     */
    void refusal(@NonNull String id) {
        if (id.equals(desk.getRefusedAt())) {
            refusal();
        }
    }

    /**
     * What is in a box now, even while somebody types.
     *
     * @param id What it is for.
     * @return The text, or empty.
     */
    String peek(@NonNull String id) {
        return all.containsKey(id) ? all.get(id).text.get() : "";
    }

    /**
     * Empty a box.
     *
     * @param id What it is for.
     */
    void clear(@NonNull String id) {
        all.remove(id);
    }

    private void ask(Box box) {
        asked = box;
        final String dialog = desk.getDialog();
        final var entry = desk.getSelected();
        goBack = () -> desk.select(dialog, entry);
    }

    /** Ask which text to keep, if there are two. */
    void draw() {
        if (asked == null) {
            return;
        }
        if (!IkGui.isPopupOpen(ASK)) {
            IkGui.openPopup(ASK);
        }
        if (IkGui.beginPopupModal(ASK, WindowFlags.ALWAYS_AUTO_RESIZE)) {
            IkGui.text("This text was changed in the file while you typed. Which one stays?");
            IkGui.pushTextWrapPos(500);
            Look.wrapped(Look.REPLY, "Yours: " + asked.text.get());
            IkGui.popTextWrapPos();
            final boolean isMine = IkGui.button("Keep mine");
            IkGui.sameLine();
            final boolean isTheirs = IkGui.button("Take the one in the file");
            if (isMine || isTheirs) {
                if (isMine) {
                    asked.kept = asked.shown;
                    goBack.run();
                } else {
                    asked.shown = null;
                }
                asked = null;
                IkGui.closeCurrentPopup();
            }
            IkGui.endPopup();
        }
    }
}
