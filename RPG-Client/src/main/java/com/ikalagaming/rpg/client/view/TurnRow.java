package com.ikalagaming.rpg.client.view;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.DrawList;
import com.ikalagaming.graphics.gui.data.Viewport;
import com.ikalagaming.graphics.gui.enums.Condition;
import com.ikalagaming.graphics.gui.enums.MouseButton;
import com.ikalagaming.graphics.gui.flags.WindowFlags;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.client.ClientStrings;
import com.ikalagaming.rpg.client.Moment;
import com.ikalagaming.rpg.client.TextPlayer;
import com.ikalagaming.rpg.client.play.Pointing;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.state.ThingId;

import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.List;
import java.util.function.Consumer;

/** Draws who takes turns with whoever is played along the top, and whose turn it is. */
@RequiredArgsConstructor
final class TurnRow {

    private static final float EDGE = 12;
    private static final float WIDTH = 54;
    private static final float HEIGHT = 66;
    private static final float GAP = 3;
    private static final float APART = 14;
    private static final float SMALL = 0.75f;

    /** How wide the frame around the screen is. */
    private static final float FRAME = 5;

    private static final int WINDOW =
            WindowFlags.NO_TITLE_BAR
                    | WindowFlags.NO_RESIZE
                    | WindowFlags.NO_MOVE
                    | WindowFlags.NO_SCROLLBAR
                    | WindowFlags.NO_SAVED_SETTINGS
                    | WindowFlags.NO_DOCKING
                    | WindowFlags.NO_BACKGROUND
                    | WindowFlags.NO_FOCUS_ON_APPEARING
                    | WindowFlags.NO_BRING_TO_FRONT_ON_FOCUS
                    | WindowFlags.NO_NAV;

    private final LoadedPacks packs;
    private final TextPlayer player;
    private final Pointing pointing;
    private final Portraits portraits;
    private final Carrying carrying;

    /** Moves the camera to a thing. */
    private final Consumer<ThingId> show;

    /** Whoever the mouse is over there, or null. */
    @Getter private ThingId hovered;

    /**
     * Draw it if whoever is played takes turns.
     *
     * @param now What the player knows.
     * @param screen Where.
     * @return How much room it takes at the top, in pixels.
     */
    float draw(@NonNull Moment now, @NonNull Viewport screen) {
        hovered = null;
        final int number = now.member(now.self()).encounter();
        if (number == 0) {
            return 0;
        }
        final List<ToClient.Member> all =
                now.situation().party().stream()
                        .filter(member -> member.encounter() == number)
                        .toList();
        final boolean isWorld = now.member(now.self()).mode() == ToClient.Mode.WORLD_TURN;
        final float party = all.size() * (WIDTH + GAP) - GAP;
        final float wide = party + APART + WIDTH;
        final float left = screen.position.x + (screen.size.x - wide) / 2;
        final float top = screen.position.y + EDGE;
        IkGui.setNextWindowPos(left - GAP, top - GAP, Condition.ALWAYS);
        IkGui.setNextWindowSize(wide + 2 * GAP, HEIGHT + 2 * GAP, Condition.ALWAYS);
        if (IkGui.begin("##turns", null, WINDOW)) {
            carrying.cover();
            final DrawList on = IkGui.getWindowDrawList();
            float x = left;
            for (ToClient.Member member : all) {
                drawOne(on, now, member, x, top);
                x += WIDTH + GAP;
            }
            // They share the turn
            on.addRect(
                    left - 2,
                    top - 2,
                    left + party + 2,
                    top + HEIGHT + 2,
                    isWorld ? Tints.EDGE : Tints.OWN,
                    4);
            drawWorld(on, left + party + APART, top, isWorld);
        }
        IkGui.end();
        return HEIGHT + EDGE;
    }

    private void drawOne(
            @NonNull DrawList on,
            @NonNull Moment now,
            @NonNull ToClient.Member member,
            float x,
            float y) {
        final ThingId who = member.who();
        final ThingView view = now.known().things().get(who);
        final boolean isOwn = now.own().contains(who);
        final boolean isOut = member.ended() || member.mode() != ToClient.Mode.TURN;
        final String state = ClientStrings.format(state(member));
        IkGui.setCursorScreenPos(x, y);
        IkGui.pushID(who.toString());
        IkGui.invisibleButton("##member", WIDTH, HEIGHT);
        IkGui.popID();
        portraits.head(on, view, player.title(who), isOwn, x, y, WIDTH, HEIGHT);
        if (isOut) {
            on.addRectFilled(x, y, x + WIDTH, y + HEIGHT, Tints.SHADE, 4);
        }
        if (isOut || BarView.hasBegun(packs, member) || member.rolling()) {
            final int size = Math.round(IkGui.getFontSize() * SMALL);
            on.addRectFilled(x, y, x + WIDTH, y + size + 4, Tints.SHADE, 4);
            on.addText(size, x + 3, y + 2, isOut ? Tints.PLAIN : Tints.ASKING, state);
        }
        if (who.equals(now.self())) {
            on.addRect(x, y, x + WIDTH, y + HEIGHT, Tints.ASKING, 4);
        }
        if (IkGui.isItemHovered()) {
            hovered = who;
            click(who, view, isOwn);
            if (view != null && IkGui.beginTooltip()) {
                IkGui.textUnformatted(player.title(who));
                Health.of(packs, view).draw(Panels.BAR);
                IkGui.textColored(Tints.FAINT, state);
                if (!isOwn) {
                    IkGui.textColored(
                            Tints.OWN, ClientStrings.format("PLAYED_BY", member.player()));
                }
                IkGui.endTooltip();
            }
        }
    }

    private void click(@NonNull ThingId who, ThingView view, boolean isOwn) {
        if (view != null
                && pointing.getAim() != null
                && !carrying.isDragging()
                && IkGui.isMouseClicked(MouseButton.LEFT)) {
            // As good as clicking them on the map
            pointing.hover(who, null, false);
            pointing.click(GameKeys.isAfterwards());
        } else if (IkGui.isMouseDoubleClicked(MouseButton.LEFT)) {
            show.accept(who);
        } else if (isOwn && IkGui.isMouseClicked(MouseButton.LEFT)) {
            player.select(who);
        }
    }

    private String state(@NonNull ToClient.Member member) {
        if (member.mode() == ToClient.Mode.JOINING) {
            return "TURN_JOINING";
        }
        if (member.ended() || member.mode() == ToClient.Mode.WORLD_TURN) {
            return "TURN_DONE";
        }
        if (member.rolling()) {
            return "TURN_ROLLING";
        }
        return BarView.hasBegun(packs, member) ? "TURN_BEGUN" : "TURN_NEW";
    }

    private static void drawWorld(@NonNull DrawList on, float x, float y, boolean isNow) {
        on.addRectFilled(x, y, x + WIDTH, y + HEIGHT, isNow ? Tints.PAPER : Tints.SHADE, 4);
        final String name = ClientStrings.format("THE_WORLD");
        final int size = Math.round(IkGui.getFontSize() * SMALL);
        on.addText(
                size,
                x + (WIDTH - DrawList.calcTextWidth(size, name)) / 2,
                y + (HEIGHT - size) / 2,
                isNow ? Tints.INK : Tints.FAINT,
                name);
        on.addRect(x - 2, y - 2, x + WIDTH + 2, y + HEIGHT + 2, isNow ? Tints.BAD : Tints.EDGE, 4);
    }

    /**
     * Draw a frame around the screen that tells whose time it is.
     *
     * @param now What the player knows.
     * @param screen Where.
     */
    static void drawFrame(@NonNull Moment now, @NonNull Viewport screen) {
        final ToClient.Mode mode = now.member(now.self()).mode();
        final int color;
        if (now.situation().paused()) {
            color = Tints.ASKING;
        } else if (mode == ToClient.Mode.REAL_TIME) {
            return;
        } else {
            color = mode == ToClient.Mode.TURN ? Tints.OWN : Tints.BAD;
        }
        final float half = FRAME / 2;
        IkGui.getBackgroundDrawList()
                .addRect(
                        screen.position.x + half,
                        screen.position.y + half,
                        screen.position.x + screen.size.x - half,
                        screen.position.y + screen.size.y - half,
                        color,
                        0,
                        0,
                        FRAME);
    }
}
