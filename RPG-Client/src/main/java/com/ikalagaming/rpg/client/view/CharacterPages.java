package com.ikalagaming.rpg.client.view;

import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.flags.ChildFlags;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.client.ClientStrings;
import com.ikalagaming.rpg.client.Moment;
import com.ikalagaming.rpg.client.TextPlayer;
import com.ikalagaming.rpg.client.play.Belongings;
import com.ikalagaming.rpg.client.play.Goal;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.language.KnownWorld;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.joml.Vector2f;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Draws the parts of windows about characters: what they have in hand and packed, and the rest. */
@RequiredArgsConstructor
final class CharacterPages {

    /** How far a bar for scrolling takes, in pixels. */
    static final float SCROLL = 16;

    /** How many items are in a row next to the drawing of someone. */
    private static final int COLUMNS = 4;

    private final LoadedPacks packs;
    private final TextPlayer player;
    private final Belongings belongings;
    private final Pictures pictures;
    private final ItemGrid grid;
    private final Carrying carrying;
    private final Shelves shelves;

    /** How much money everyone has, as it is written, for one version of what the player knows. */
    private final Map<ThingId, String> purses = new HashMap<>();

    private int version;

    /** What the mouse does with what belongs to the player. */
    private final ItemGrid.Clicks clicks;

    private ItemGrid.Clicks clicksOn(@NonNull Moment now, @NonNull ThingId who) {
        return now.own().contains(who) ? clicks : null;
    }

    /**
     * Draw a thing or someone.
     *
     * @param view The thing.
     * @param width How wide.
     * @param height How high.
     */
    void drawing(@NonNull ThingView view, float width, float height) {
        final TextureHandle drawing = pictures.drawing(view);
        if (drawing != null) {
            final Vector2f at = IkGui.getCursorScreenPos();
            Pictures.fit(IkGui.getWindowDrawList(), drawing, at.x, at.y, width, height);
            IkGui.dummy(width, height);
        }
    }

    /**
     * Draw everything there is to tell about a thing or someone.
     *
     * @param view The thing.
     * @param width How wide.
     */
    void about(@NonNull ThingView view, float width) {
        final var card = belongings.card(view.id());
        Cards.draw(card, pictures.get(card.picture()), null, true, width);
        Health.of(packs, view).draw(width);
        IkGui.pushTextWrapPos(IkGui.getCursorPosX() + width);
        player.remarks(view.id()).forEach(remark -> IkGui.textColored(Tints.FAINT, remark));
        IkGui.popTextWrapPos();
    }

    /**
     * Draw someone with what they hold and wear.
     *
     * @param now What the player knows.
     * @param view Who.
     * @param height How high the drawing of them is.
     */
    void equipment(@NonNull Moment now, @NonNull ThingView view, float height) {
        final ThingId who = view.id();
        final float width = ItemGrid.width(COLUMNS);
        drawing(view, width, height);
        IkGui.textColored(Tints.FAINT, ClientStrings.format("IN_HAND"));
        final Vector2f start = IkGui.getCursorScreenPos();
        carrying.accept(
                start.x,
                start.y,
                start.x + width,
                start.y + ItemGrid.SLOT,
                new Goal(Goal.Where.HANDS, who));
        final List<ThingId> held =
                shelves.list("held " + who, () -> now.known().on(who, Relation.HELD_BY));
        grid.draw(held, COLUMNS, now.world().freeHands(who), clicksOn(now, who));
        final List<ThingId> worn =
                shelves.list("worn " + who, () -> now.known().on(who, Relation.WORN_BY));
        if (!worn.isEmpty()) {
            IkGui.textColored(Tints.FAINT, ClientStrings.format("WORN"));
            grid.draw(worn, COLUMNS, 0, clicksOn(now, who));
        }
    }

    /**
     * Draw what someone has put away, and how much they carry.
     *
     * @param now What the player knows.
     * @param who Who.
     * @param columns How many items are in a row.
     * @param height How high it all is.
     */
    void pack(@NonNull Moment now, @NonNull ThingId who, int columns, float height) {
        final float width = ItemGrid.width(columns);
        IkGui.textColored(Tints.FAINT, ClientStrings.format("PACK"));
        final String money = money(now, who);
        if (!money.isEmpty()) {
            IkGui.sameLine((int) Math.max(0, width - IkGui.calcTextSize(money).x));
            IkGui.textUnformatted(money);
        }
        final KnownWorld.Load load = now.world().load(who);
        final float high =
                height
                        - IkGui.getTextLineHeightWithSpacing()
                        - (load.most() > 0 ? IkGui.getFrameHeightWithSpacing() : 0);
        final Vector2f start = IkGui.getCursorScreenPos();
        carrying.accept(
                start.x, start.y, start.x + width, start.y + high, new Goal(Goal.Where.PACK, who));
        if (IkGui.beginChild("##pack", width + SCROLL, high, ChildFlags.NONE)) {
            final List<ThingId> packed =
                    shelves.list("pack " + who, () -> now.known().on(who, Relation.CARRIED_BY));
            final int rows = Math.max(1, (int) ((high + ItemGrid.GAP) / ItemGrid.HIGH));
            grid.draw(
                    packed,
                    columns,
                    Math.max(0, rows * columns - packed.size()),
                    clicksOn(now, who));
        }
        IkGui.endChild();
        if (load.most() > 0) {
            IkGui.progressBar(
                    Math.min(1, (float) load.now() / load.most()),
                    width,
                    0,
                    ClientStrings.format("LOAD", kilograms(load.now()), kilograms(load.most())));
        }
    }

    private String money(@NonNull Moment now, @NonNull ThingId who) {
        if (version != now.version()) {
            version = now.version();
            purses.clear();
        }
        return purses.computeIfAbsent(who, player::money);
    }

    /**
     * Write a weight down.
     *
     * @param thousandths The weight, in thousandths of a kilogram.
     * @return It, in kilograms.
     */
    static String kilograms(long thousandths) {
        return BigDecimal.valueOf(thousandths, 3)
                .setScale(1, RoundingMode.HALF_UP)
                .stripTrailingZeros()
                .toPlainString();
    }
}
