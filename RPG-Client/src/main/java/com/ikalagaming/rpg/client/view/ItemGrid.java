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

    /** How thick the frame of something picked is. */
    private static final int MARKED = 3;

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

    /** What the mouse does with a thing that is only to be picked, and not moved around. */
    interface Picks {
        /**
         * Whether it is picked.
         *
         * @param thing The thing.
         * @return True if so.
         */
        boolean isMarked(@NonNull ThingId thing);

        /**
         * What to tell about it besides its card.
         *
         * @param thing The thing.
         * @return A line.
         */
        String note(@NonNull ThingId thing);

        /**
         * It was clicked.
         *
         * @param thing The thing.
         */
        void pick(@NonNull ThingId thing);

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

    /** What to tell about the thing under the mouse besides its card, or null. */
    private String note;

    /**
     * The thing in a window under the mouse.
     *
     * @return It, or null.
     */
    @Getter private ThingId hovered;

    /**
     * Take in that the mouse is over a thing that is drawn elsewhere.
     *
     * @param thing The thing.
     */
    void hover(@NonNull ThingId thing) {
        hovered = thing;
    }

    /** Forget what the mouse was over, before drawing everything again. */
    void begin() {
        hovered = null;
        note = null;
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

    /**
     * Draw items to pick from into the window that is open.
     *
     * @param things The things, in order.
     * @param columns How many are in a row.
     * @param empty How many empty places there are after them.
     * @param picks Knows what is picked, and is told what else is.
     */
    void pick(@NonNull List<ThingId> things, int columns, int empty, @NonNull Picks picks) {
        final Vector2f start = IkGui.getCursorScreenPos();
        final float left = start.x;
        final float top = start.y;
        final DrawList on = IkGui.getWindowDrawList();
        for (int i = 0; i < things.size() + empty; ++i) {
            final float x = left + i % columns * HIGH;
            final float y = top + i / columns * HIGH;
            IkGui.setCursorScreenPos(x, y);
            IkGui.pushID(i);
            IkGui.invisibleButton("##pick", SLOT, SLOT);
            final boolean isHovered = IkGui.isItemHovered();
            IkGui.popID();
            if (i >= things.size()) {
                on.addRect(x, y, x + SLOT, y + SLOT, Tints.EDGE, ROUNDING);
                continue;
            }
            final ThingId thing = things.get(i);
            item(on, thing, x, y);
            final boolean isMarked = picks.isMarked(thing);
            if (isMarked || isHovered) {
                on.addRect(
                        x,
                        y,
                        x + SLOT,
                        y + SLOT,
                        isMarked ? Tints.ASKING : Tints.PLAIN,
                        ROUNDING,
                        isMarked ? MARKED : 1);
            }
            if (isHovered) {
                hovered = thing;
                note = picks.note(thing);
                if (IkGui.isMouseDoubleClicked(MouseButton.LEFT)) {
                    picks.use(thing);
                } else if (IkGui.isMouseClicked(MouseButton.LEFT)) {
                    picks.pick(thing);
                } else if (IkGui.isMouseClicked(MouseButton.RIGHT)) {
                    picks.menu(thing);
                }
            }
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
        item(on, thing, x, y, SLOT);
    }

    /**
     * Draw an item in another size.
     *
     * @param on What to draw on.
     * @param thing The thing.
     * @param x Its left edge.
     * @param y Its top.
     * @param wide How wide and high it is, in pixels.
     */
    void item(@NonNull DrawList on, @NonNull ThingId thing, float x, float y, float wide) {
        final ItemCard card = belongings.card(thing);
        final TextureHandle picture = pictures.get(card.picture());
        on.addRectFilled(
                x, y, x + wide, y + wide, picture == null ? Tints.SLOT : Tints.PAPER, ROUNDING);
        if (picture != null) {
            Pictures.fit(on, picture, x + INSET, y + INSET, wide - 2 * INSET, wide - 2 * INSET);
        } else {
            words(on, card.title(), x, y, wide);
        }
    }

    /**
     * Write what something is called where its picture would be.
     *
     * @param on What to draw on.
     * @param text What it is called.
     * @param x The left edge.
     * @param y The top.
     * @param wide How wide and high the place is, in pixels.
     */
    static void words(@NonNull DrawList on, @NonNull String text, float x, float y, float wide) {
        final int usual = Math.round(IkGui.getFontSize() * SMALL);
        // Words that don't fit would be broken anywhere
        float widest = 1;
        int start = 0;
        for (int i = 0; i <= text.length(); ++i) {
            if (i == text.length() || text.charAt(i) == ' ') {
                widest = Math.max(widest, DrawList.calcTextWidth(usual, text, start, i));
                start = i + 1;
            }
        }
        final int size = (int) (usual * Math.min(1, (wide - 2 * INSET - 1) / widest));
        on.pushClipRect(x, y, x + wide, y + wide, true);
        on.addText(size, x + INSET, y + INSET, Tints.PLAIN, text, wide - 2 * INSET);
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
            if (note != null) {
                IkGui.textColored(Tints.ASKING, note);
            }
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
