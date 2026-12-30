package com.ikalagaming.rpg.client.view;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.enums.ColorType;
import com.ikalagaming.graphics.gui.util.Color;

/**
 * How easy it is to read what is written.
 *
 * @param percent How big letters are, compared to the usual size.
 * @param isDark Whether nothing shows through what is behind them.
 */
public record Reading(int percent, boolean isDark) {

    /** As it is unless the player picks something else. */
    public static final Reading USUAL = new Reading(100, false);

    /** What is behind letters if nothing shows through. */
    private static final int BEHIND = Color.rgba(18, 18, 22, 255);

    /**
     * How much bigger than usual something has to be for the letters in it.
     *
     * @return How many times as big.
     */
    public float scale() {
        return percent / 100f;
    }

    /** Write that big until {@link #popSize}. */
    public void pushSize() {
        IkGui.pushFontSize(Math.round(IkGui.getFontSize() * scale()));
    }

    /** Write as big as before. */
    public void popSize() {
        IkGui.popFont();
    }

    /** Have it that dark behind letters until {@link #popColors}. */
    public void pushColors() {
        if (isDark) {
            IkGui.pushStyleColor(ColorType.WINDOW_BACKGROUND, BEHIND);
            IkGui.pushStyleColor(ColorType.WINDOW_BACKGROUND_SECONDARY, BEHIND);
            IkGui.pushStyleColor(ColorType.POPUP_BACKGROUND, BEHIND);
        }
    }

    /** Have it as before. */
    public void popColors() {
        if (isDark) {
            IkGui.popStyleColor(3);
        }
    }
}
