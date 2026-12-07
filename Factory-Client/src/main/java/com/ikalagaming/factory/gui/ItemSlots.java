package com.ikalagaming.factory.gui;

import com.ikalagaming.factory.inventory.CountText;
import com.ikalagaming.factory.inventory.Hotbars;
import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.DrawList;
import com.ikalagaming.graphics.gui.flags.DrawFlags;
import com.ikalagaming.graphics.gui.util.Color;

import lombok.NonNull;

import java.util.function.Function;

/**
 * Draws item slots: a frame, the item's icon and its count. Blocks with a look show a picture of
 * the block; other items show a square in a color picked from the item's name with its initials on
 * it, so every item is told apart. Render thread only.
 */
final class ItemSlots {

    /** A slot's backing. */
    static final int BACKING = Color.rgba(20, 20, 24, 170);

    /** A slot's frame. */
    static final int FRAME = Color.rgba(110, 110, 120, 220);

    /** The frame of a selected slot. */
    static final int SELECTED = Color.rgba(255, 255, 255, 255);

    /** The frame of a slot under the mouse. */
    static final int HOVERED = Color.rgba(255, 220, 120, 255);

    /** Text on icons and counts. */
    private static final int TEXT = Color.rgba(255, 255, 255, 255);

    /** The shadow under text. */
    private static final int SHADOW = Color.rgba(0, 0, 0, 200);

    /** A count of none, as on a hotbar slot whose item ran out. */
    private static final int EMPTY_COUNT = Color.rgba(255, 110, 110, 255);

    /** The frame of an item that arrived while the grid was open. */
    static final int ARRIVED = Color.rgba(120, 220, 140, 255);

    /** A section's panel behind its slots. */
    private static final int SECTION_BACKING = Color.rgba(10, 10, 14, 120);

    /** A section's border. */
    private static final int SECTION_BORDER = Color.rgba(150, 150, 165, 200);

    /** How far an icon sits in from a slot's edges, as a part of the slot's size. */
    private static final float ICON_INSET = 0.06f;

    /** How far a named square sits in from a slot's edges, as a part of the slot's size. */
    private static final float SQUARE_INSET = 0.15f;

    /** Not made. */
    private ItemSlots() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /**
     * Draw a section's panel: a dark backing with a border, for the slots to sit on.
     *
     * @param draw Where to draw.
     * @param left The left, in pixels.
     * @param top The top, in pixels.
     * @param right The right, in pixels.
     * @param bottom The bottom, in pixels.
     */
    static void section(@NonNull DrawList draw, float left, float top, float right, float bottom) {
        draw.addRectFilled(left, top, right, bottom, SECTION_BACKING, 4);
        draw.addRect(left, top, right, bottom, SECTION_BORDER, 4, DrawFlags.ROUND_CORNERS_ALL, 1);
    }

    /**
     * Draw one slot.
     *
     * @param icons Items' icons, null for items without one.
     * @param draw Where to draw.
     * @param x The slot's left, in pixels.
     * @param y The slot's top, in pixels.
     * @param size The slot's width and height, in pixels.
     * @param item The item's full name, or {@link Hotbars#EMPTY}.
     * @param count The count to show, or below zero for none.
     * @param frame The frame's color.
     */
    static void draw(
            @NonNull Function<String, TextureHandle> icons,
            @NonNull DrawList draw,
            float x,
            float y,
            float size,
            @NonNull String item,
            long count,
            int frame) {
        draw.addRectFilled(x, y, x + size, y + size, BACKING);
        draw.addRect(x, y, x + size, y + size, frame, 0, DrawFlags.ROUND_CORNERS_ALL, 2);
        if (item.isEmpty()) {
            return;
        }
        final int fontSize = IkGui.getFontSize();
        final TextureHandle icon = icons.apply(item);
        if (icon != null) {
            final float inset = size * ICON_INSET;
            draw.addImage(icon, x + inset, y + inset, x + size - inset, y + size - inset);
        } else {
            final float inset = size * SQUARE_INSET;
            draw.addRectFilled(
                    x + inset, y + inset, x + size - inset, y + size - inset, colorOf(item), 3);
            final String initials = initials(item);
            final float initialsWidth = IkGui.calcTextSize(initials).x;
            text(draw, fontSize, x + (size - initialsWidth) / 2, y + inset, initials, TEXT);
        }
        if (count >= 0) {
            final String shown = CountText.of(count);
            final float width = IkGui.calcTextSize(shown).x;
            text(
                    draw,
                    fontSize,
                    x + size - width - 3,
                    y + size - fontSize - 1,
                    shown,
                    count == 0 ? EMPTY_COUNT : TEXT);
        }
    }

    /**
     * Draw text with a shadow, so it reads on any icon.
     *
     * @param draw Where to draw.
     * @param fontSize The font size.
     * @param x The left.
     * @param y The top.
     * @param text The text.
     * @param color Its color.
     */
    static void text(
            @NonNull DrawList draw,
            int fontSize,
            float x,
            float y,
            @NonNull String text,
            int color) {
        draw.addText(fontSize, x + 1, y + 1, SHADOW, text, 0);
        draw.addText(fontSize, x, y, color, text, 0);
    }

    /**
     * An item's color, picked from its name so it is the same every time.
     *
     * @param item The item's full name.
     * @return The color, opaque and mid-bright.
     */
    static int colorOf(@NonNull String item) {
        final int hash = item.hashCode() * 0x9E3779B1;
        return Color.rgba(
                60 + (hash >>> 24 & 0x7F),
                60 + (hash >>> 16 & 0x7F),
                60 + (hash >>> 8 & 0x7F),
                255);
    }

    /**
     * An item's initials, from its name to show: up to two letters.
     *
     * @param item The item's full name.
     * @return Like {@code OP} for oak planks.
     */
    static String initials(@NonNull String item) {
        final StringBuilder letters = new StringBuilder();
        for (String word : ItemSearch.displayName(item).split(" ")) {
            if (!word.isEmpty() && letters.length() < 2) {
                letters.append(word.charAt(0));
            }
        }
        return letters.toString();
    }
}
