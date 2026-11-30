package com.ikalagaming.graphics.gui.enums;

import lombok.NonNull;

/**
 * Types of colors that are stored at the time of begin() into Docked Windows. Currently stored in
 * an array.
 */
public enum WindowDockStyleColor {
    TEXT,
    TAB_HOVERED,
    TAB,
    TAB_SELECTED,
    TAB_SELECTED_OVERLINE,
    TAB_DIMMED,
    TAB_DIMMED_SELECTED,
    TAB_DIMMED_SELECTED_OVERLINE,
    UNSAVED_MARKER;

    /** Every element, in order, kept rather than copied by {@code values()} each frame. */
    private static final WindowDockStyleColor[] ALL = values();

    /** The number of elements. */
    public static final int COUNT = ALL.length;

    /**
     * An element by its ordinal, without copying {@code values()}.
     *
     * @param ordinal The ordinal.
     * @return The element.
     */
    public static WindowDockStyleColor byOrdinal(int ordinal) {
        return ALL[ordinal];
    }

    public static ColorType mapToColor(@NonNull WindowDockStyleColor color) {
        return switch (color) {
            case TEXT -> ColorType.TEXT;
            case TAB_HOVERED -> ColorType.TAB_HOVERED;
            case TAB -> ColorType.TAB;
            case TAB_SELECTED -> ColorType.TAB_SELECTED;
            case TAB_SELECTED_OVERLINE -> ColorType.TAB_SELECTED_OVERLINE;
            case TAB_DIMMED -> ColorType.TAB_DIMMED;
            case TAB_DIMMED_SELECTED -> ColorType.TAB_DIMMED_SELECTED;
            case TAB_DIMMED_SELECTED_OVERLINE -> ColorType.TAB_DIMMED_SELECTED_OVERLINE;
            case UNSAVED_MARKER -> ColorType.UNSAVED_MARKER;
        };
    }
}
