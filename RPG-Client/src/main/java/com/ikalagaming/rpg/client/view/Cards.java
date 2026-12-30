package com.ikalagaming.rpg.client.view;

import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.enums.ColorType;
import com.ikalagaming.rpg.client.ClientStrings;
import com.ikalagaming.rpg.client.play.Belongings;
import com.ikalagaming.rpg.language.ItemCard;
import com.ikalagaming.rpg.rules.Info;

import lombok.NonNull;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;

/** Draws everything there is to know about a thing into the window that is open. */
final class Cards {

    /** How wide the lines on a card are at most, in pixels. */
    static final float WIDTH = 340;

    /** How big a picture on a card is, in pixels. */
    private static final float PICTURE = 72;

    /**
     * Draw a card.
     *
     * @param card The card.
     * @param picture The picture of the thing, or null.
     * @param worn What the player has in hand instead, to compare it with, or null.
     * @param isWhole Whether the mouse can get to it, so that words are explained only then.
     * @param width How wide its lines are at most, in pixels.
     */
    static void draw(
            @NonNull ItemCard card,
            TextureHandle picture,
            ItemCard worn,
            boolean isWhole,
            float width) {
        final Map<String, Long> more = worn == null ? Map.of() : Belongings.compare(card, worn);
        IkGui.beginGroup();
        IkGui.pushTextWrapPos(IkGui.getCursorPosX() + width - (picture == null ? 0 : PICTURE));
        IkGui.textUnformatted(card.title());
        for (ItemCard.Entry entry : card.at(Info.Place.SUBTITLE)) {
            IkGui.textColored(Tints.FAINT, line(entry));
        }
        for (ItemCard.Entry entry : card.at(Info.Place.MAIN)) {
            IkGui.textColored(Tints.ASKING, line(entry));
            final long by = more.getOrDefault(entry.fact().id(), 0L);
            if (by != 0) {
                IkGui.textColored(
                        by > 0 ? Tints.GOOD : Tints.BAD,
                        ClientStrings.format(
                                by > 0 ? "CARD_BETTER" : "CARD_WORSE",
                                BigDecimal.valueOf(Math.abs(by), 3)
                                        .setScale(1, RoundingMode.HALF_UP)
                                        .toPlainString(),
                                worn.title()));
            }
        }
        IkGui.popTextWrapPos();
        IkGui.endGroup();
        if (picture != null) {
            IkGui.sameLine(width - PICTURE + IkGui.getStyle().variable.windowPadding.x, 0);
            final float left = IkGui.getCursorScreenPos().x;
            final float top = IkGui.getCursorScreenPos().y;
            Pictures.fit(IkGui.getWindowDrawList(), picture, left, top, PICTURE, PICTURE);
            IkGui.dummy(PICTURE, PICTURE);
        }
        IkGui.pushTextWrapPos(IkGui.getCursorPosX() + width);
        traits(card.at(Info.Place.TRAITS), isWhole);
        for (ItemCard.Text text : card.texts()) {
            IkGui.pushStyleColor(
                    ColorType.TEXT, text.style() == Info.Style.FLAVOR ? Tints.OWN : Tints.PLAIN);
            IkGui.textUnformatted(text.text());
            IkGui.popStyleColor();
        }
        final List<ItemCard.Entry> type = card.at(Info.Place.TYPE);
        final List<ItemCard.Entry> footer = card.at(Info.Place.FOOTER);
        if (!type.isEmpty() || !footer.isEmpty()) {
            IkGui.separator();
        }
        type.forEach(entry -> IkGui.textColored(Tints.FAINT, line(entry)));
        footer.forEach(entry -> IkGui.textColored(Tints.FAINT, line(entry)));
        IkGui.popTextWrapPos();
    }

    /**
     * What is special about it: only the words, if one can point at them to have them explained.
     */
    private static void traits(@NonNull List<ItemCard.Entry> traits, boolean isWhole) {
        for (ItemCard.Entry entry : traits) {
            if (isWhole && entry.name() != null && entry.fact().tag() != null) {
                IkGui.textColored(Tints.GOOD, entry.name());
                IkGui.setItemTooltip(entry.text());
            } else {
                IkGui.textColored(Tints.GOOD, line(entry));
            }
        }
    }

    private static String line(@NonNull ItemCard.Entry entry) {
        return entry.name() == null
                ? entry.text()
                : ClientStrings.format("CARD_LINE", entry.name(), entry.text());
    }

    private Cards() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
