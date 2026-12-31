package com.ikalagaming.dialog.editor.window;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.enums.ColorType;
import com.ikalagaming.graphics.gui.util.Color;

import lombok.NonNull;

/** The colors things have in the window, and small helpers to write in them. */
final class Look {

    /** Whoever says something. */
    static final int SPEAKER = Color.rgba(255, 200, 110, 255);

    /** What a player can say. */
    static final int REPLY = Color.rgba(140, 200, 255, 255);

    /** What matters less. */
    static final int QUIET = Color.rgba(150, 150, 150, 255);

    /** What something needs. */
    static final int NEEDS = Color.rgba(200, 170, 230, 255);

    /** What comes of something. */
    static final int EFFECT = Color.rgba(150, 220, 150, 255);

    /** Where something leads. */
    static final int LINK = Color.rgba(110, 170, 250, 255);

    /** What is still to be done. */
    static final int TODO = Color.rgba(240, 220, 90, 255);

    /** What is wrong. */
    static final int WRONG = Color.rgba(255, 100, 100, 255);

    /**
     * Write something over as many lines as it takes.
     *
     * @param color The color.
     * @param text What.
     */
    static void wrapped(int color, @NonNull String text) {
        IkGui.pushStyleColor(ColorType.TEXT, color);
        IkGui.textWrapped(text);
        IkGui.popStyleColor();
    }

    /**
     * Write something next to what is there already, or below if it doesn't fit.
     *
     * @param color The color.
     * @param text What.
     */
    static void beside(int color, @NonNull String text) {
        IkGui.sameLine();
        if (IkGui.calcTextSize(text).x > IkGui.getContentRegionAvailableX()) {
            IkGui.newLine();
        }
        wrapped(color, text);
    }

    /**
     * The beginning of a text.
     *
     * @param text The text.
     * @param longest The most letters there are room for.
     * @return It, cut off if it is longer.
     */
    static String shortened(@NonNull String text, int longest) {
        return text.length() <= longest ? text : text.substring(0, longest - 3).strip() + "...";
    }

    private Look() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
