package com.ikalagaming.rpg.client.view;

import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.DrawList;
import com.ikalagaming.graphics.gui.data.IkIO;
import com.ikalagaming.graphics.gui.enums.MouseButton;
import com.ikalagaming.rpg.client.ClientStrings;
import com.ikalagaming.rpg.client.Moment;
import com.ikalagaming.rpg.client.play.Belongings;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.language.ItemCard;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.state.ThingId;

import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.joml.Vector2f;

import java.util.List;

/** Draws items as rows of pictures that can be pointed at, clicked and dragged. */
@RequiredArgsConstructor
final class ItemGrid {

    /** How wide and high the place of an item is, in pixels. */
    static final float SLOT = 60;

    /** How far they are apart. */
    static final float GAP = 4;

    /** How much higher a row is than the one below it. */
    static final float HIGH = SLOT + GAP;

    /** How far what is in one is from its edge. */
    private static final float INSET = 3;

    private static final float ROUNDING = 4;

    /** How big the name of an item without a picture is written, as a part of other text. */
    private static final float SMALL = 0.8f;

    private final Belongings belongings;
    private final Pictures pictures;

    /** What the mouse does with a thing in a window. */
    interface Clicks {
        /**
         * It was pressed, and may be dragged.
         *
         * @param thing The thing.
         */
        void press(@NonNull ThingId thing);

        /**
         * It was clicked twice.
         *
         * @param thing The thing.
         */
        void use(@NonNull ThingId thing);

        /**
         * It was clicked with the right button.
         *
         * @param thing The thing.
         */
        void menu(@NonNull ThingId thing);
    }

    /**
     * The thing in a window under the mouse.
     *
     * @return It, or null.
     */
    @Getter private ThingId hovered;

    /** Forget what the mouse was over, before drawing everything again. */
    void begin() {
        hovered = null;
    }

    /**
     * How wide a row of items is.
     *
     * @param columns How many are in a row.
     * @return How wide, in pixels.
     */
    static float width(int columns) {
        return columns * SLOT + (columns - 1) * GAP;
    }

    /**
     * Draw items into the window that is open.
     *
     * @param things The things, in order.
     * @param columns How many are in a row.
     * @param empty How many empty places there are after them.
     * @param clicks Told what the player does with them, or null if they may only look.
     */
    void draw(@NonNull List<ThingId> things, int columns, int empty, Clicks clicks) {
        final Vector2f start = IkGui.getCursorScreenPos();
        final float left = start.x;
        final float top = start.y;
        final DrawList on = IkGui.getWindowDrawList();
        for (int i = 0; i < things.size() + empty; ++i) {
            final float x = left + i % columns * (SLOT + GAP);
            final float y = top + i / columns * (SLOT + GAP);
            IkGui.setCursorScreenPos(x, y);
            if (i >= things.size()) {
                // Something that can be pressed, or else dragging it moves the whole window
                IkGui.pushID(i);
                IkGui.invisibleButton("##empty", SLOT, SLOT);
                IkGui.popID();
                on.addRect(x, y, x + SLOT, y + SLOT, Tints.EDGE, ROUNDING);
                continue;
            }
            final ThingId thing = things.get(i);
            IkGui.pushID(thing.toString());
            IkGui.invisibleButton("##item", SLOT, SLOT);
            final boolean isHovered = IkGui.isItemHovered();
            if (isHovered) {
                hovered = thing;
                if (clicks != null) {
                    click(thing, things, clicks);
                }
            }
            item(on, thing, x, y);
            if (belongings.isSelected(thing) || isHovered) {
                on.addRect(
                        x,
                        y,
                        x + SLOT,
                        y + SLOT,
                        belongings.isSelected(thing) ? Tints.ASKING : Tints.PLAIN,
                        ROUNDING);
            }
            IkGui.popID();
        }
        if (things.isEmpty() && empty == 0) {
            IkGui.dummy(SLOT, SLOT);
        }
    }

    private void click(
            @NonNull ThingId thing, @NonNull List<ThingId> things, @NonNull Clicks clicks) {
        final IkIO io = IkGui.getIO();
        if (IkGui.isMouseDoubleClicked(MouseButton.LEFT) && !io.keyCtrl && !io.keyShift) {
            clicks.use(thing);
        } else if (IkGui.isMouseClicked(MouseButton.LEFT)) {
            if (io.keyCtrl || io.keyShift || !belongings.isSelected(thing)) {
                // Clicking one of several doesn't let go of the rest, as they may be dragged
                belongings.click(thing, things, io.keyCtrl, io.keyShift);
            }
            clicks.press(thing);
        } else if (IkGui.isMouseClicked(MouseButton.RIGHT)) {
            clicks.menu(thing);
        }
    }

    /**
     * Draw an item.
     *
     * @param on What to draw on.
     * @param thing The thing.
     * @param x Its left edge.
     * @param y Its top.
     */
    void item(@NonNull DrawList on, @NonNull ThingId thing, float x, float y) {
        final ItemCard card = belongings.card(thing);
        final TextureHandle picture = pictures.get(card.picture());
        on.addRectFilled(
                x, y, x + SLOT, y + SLOT, picture == null ? Tints.SLOT : Tints.PAPER, ROUNDING);
        if (picture != null) {
            Pictures.fit(on, picture, x + INSET, y + INSET, SLOT - 2 * INSET, SLOT - 2 * INSET);
            return;
        }
        final int size = Math.round(IkGui.getFontSize() * SMALL);
        on.pushClipRect(x, y, x + SLOT, y + SLOT, true);
        on.addText(size, x + INSET, y + INSET, Tints.PLAIN, card.title(), SLOT - 2 * INSET);
        on.popClipRect();
    }

    /**
     * Tell about the item under the mouse, next to it.
     *
     * @param now What the player knows.
     */
    void tell(@NonNull Moment now) {
        if (hovered == null || !now.known().things().containsKey(hovered)) {
            return;
        }
        final ItemCard card = belongings.card(hovered);
        IkGui.setNextWindowSize(0, 0);
        if (IkGui.beginTooltip()) {
            Cards.draw(card, pictures.get(card.picture()), inHand(now, card), false, Cards.WIDTH);
            IkGui.textColored(Tints.FAINT, ClientStrings.format("CARD_HINT", GameKeys.examining()));
            IkGui.endTooltip();
        }
    }

    /** What the character holds that a thing can be compared with, or null. */
    private ItemCard inHand(@NonNull Moment now, @NonNull ItemCard card) {
        return now.known().on(now.self(), Relation.HELD_BY).stream()
                .map(ThingView::id)
                .filter(held -> !held.equals(hovered))
                .map(belongings::card)
                .filter(held -> !Belongings.compare(card, held).isEmpty())
                .findFirst()
                .orElse(null);
    }
}
