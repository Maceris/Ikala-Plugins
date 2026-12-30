package com.ikalagaming.rpg.client.view;

import com.ikalagaming.graphics.TextureHandle;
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
import com.ikalagaming.rpg.client.play.Companions;
import com.ikalagaming.rpg.client.play.Goal;
import com.ikalagaming.rpg.client.play.Page;
import com.ikalagaming.rpg.client.play.Pointing;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.joml.Vector2f;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** Draws the party at the left edge, those who stay together next to each other. */
@RequiredArgsConstructor
final class Portraits {

    private static final float WIDTH = 68;
    private static final float HEIGHT = 84;
    private static final float BAR = 5;

    /** How far apart those of one group are, in pixels. */
    private static final float CLOSE = 3;

    /** And the groups. */
    private static final float APART = 16;

    /** How far from the top they begin, below the clock. */
    private static final float TOP = 84;

    /** How far they are from the edge. */
    private static final float SIDE = 12;

    /** How big a name is written, as a part of other text. */
    private static final float SMALL = 0.75f;

    private static final String MENU = "##portrait";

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
    private final Companions together;
    private final Pictures pictures;
    private final Carrying carrying;

    /** Moves the camera to a thing. */
    private final Consumer<ThingId> show;

    /** Opens the windows about someone. */
    private final Panels panels;

    /** Who is dragged or may be, or null. */
    private ThingId pressed;

    /** Whose menu is open, or null. */
    private ThingId menuFor;

    /**
     * Draw them.
     *
     * @param now What the player knows.
     * @param screen Where.
     */
    void draw(@NonNull Moment now, @NonNull Viewport screen) {
        final List<List<ThingId>> groups = new ArrayList<>();
        for (Set<ThingId> group : together.groups()) {
            groups.add(List.copyOf(group));
        }
        now.situation().party().stream()
                .map(ToClient.Member::who)
                .filter(who -> !now.own().contains(who))
                .forEach(who -> groups.add(List.of(who)));
        final int count = groups.stream().mapToInt(List::size).sum();
        final float left = screen.position.x + SIDE;
        final float top = screen.position.y + TOP;
        IkGui.setNextWindowPos(left - CLOSE, top - CLOSE, Condition.ALWAYS);
        IkGui.setNextWindowSize(
                WIDTH + 2 * CLOSE,
                count * (HEIGHT + CLOSE) + (groups.size() - 1) * APART + 2 * CLOSE,
                Condition.ALWAYS);
        ThingId over = null;
        if (IkGui.begin("##portraits", null, WINDOW)) {
            carrying.cover();
            float y = top;
            for (List<ThingId> group : groups) {
                for (ThingId who : group) {
                    IkGui.setCursorScreenPos(left, y);
                    if (drawOne(now, who, left, y)) {
                        over = who;
                    }
                    y += HEIGHT + CLOSE;
                }
                y += APART;
            }
            drawMenu(now);
        }
        IkGui.end();
        drag(over);
    }

    /** Draw someone, and tell whether the mouse is over them. */
    private boolean drawOne(@NonNull Moment now, @NonNull ThingId who, float x, float y) {
        final ThingView view = now.known().things().get(who);
        final boolean isOwn = now.own().contains(who);
        IkGui.pushID(who.toString());
        IkGui.invisibleButton("##portrait", WIDTH, HEIGHT);
        final boolean isOver =
                IkGui.isMouseHoveringRect(x, y, x + WIDTH, y + HEIGHT) && !IkGui.isPopupOpen(MENU);
        if (IkGui.isItemHovered()) {
            click(now, who, isOwn, view);
        }
        IkGui.popID();
        carrying.accept(x, y, x + WIDTH, y + HEIGHT, new Goal(Goal.Where.CREATURE, who));

        final DrawList on = IkGui.getWindowDrawList();
        head(on, view, player.title(who), isOwn, x, y, WIDTH, HEIGHT);
        if (who.equals(now.self()) || who.equals(pressed)) {
            on.addRect(
                    x - 1,
                    y - 1,
                    x + WIDTH + 1,
                    y + HEIGHT + 1,
                    who.equals(now.self()) ? Tints.ASKING : Tints.PLAIN,
                    4);
        }
        return isOver;
    }

    /**
     * Draw someone's picture with their name and how well they are.
     *
     * @param on What to draw on.
     * @param view What the player sees of them, or null if they don't.
     * @param name What they are called.
     * @param isOwn Whether the player plays them.
     * @param x The left edge.
     * @param y The top.
     * @param wide How wide it is, in pixels.
     * @param high How high.
     */
    void head(
            @NonNull DrawList on,
            ThingView view,
            @NonNull String name,
            boolean isOwn,
            float x,
            float y,
            float wide,
            float high) {
        on.addRectFilled(x, y, x + wide, y + high, Tints.PAPER, 4);
        final TextureHandle drawing = view == null ? null : pictures.drawing(view);
        if (drawing != null) {
            Pictures.head(on, drawing, x, y, wide, high - BAR);
        }
        final int size = Math.round(IkGui.getFontSize() * SMALL);
        final float text = y + high - BAR - size - 2;
        on.addRectFilled(x, text, x + wide, y + high, Tints.SHADE);
        on.pushClipRect(x, y, x + wide, y + high, true);
        on.addText(size, x + 3, text, isOwn ? Tints.PLAIN : Tints.OWN, name);
        on.popClipRect();
        if (view != null) {
            final Health health = Health.of(packs, view);
            if (health.most() > 0) {
                on.addRectFilled(
                        x,
                        y + high - BAR,
                        x + wide * health.left() / health.most(),
                        y + high,
                        health.left() * 2 > health.most() ? Tints.GOOD : Tints.BAD);
            }
        }
    }

    private void click(@NonNull Moment now, @NonNull ThingId who, boolean isOwn, ThingView view) {
        if (view != null && IkGui.beginTooltip()) {
            IkGui.textUnformatted(player.title(who));
            Health.of(packs, view).draw(Panels.BAR);
            player.remarks(who).forEach(remark -> IkGui.textColored(Tints.FAINT, remark));
            final ToClient.Member member = now.member(who);
            if (member != null && !isOwn) {
                IkGui.textColored(Tints.OWN, ClientStrings.format("PLAYED_BY", member.player()));
            }
            IkGui.endTooltip();
        }
        if (view != null
                && pointing.getAim() != null
                && !carrying.isDragging()
                && IkGui.isMouseClicked(MouseButton.LEFT)) {
            // As good as clicking them on the map, such as for giving them something
            pointing.hover(who, null, false);
            pointing.click(GameKeys.isAfterwards());
        } else if (IkGui.isMouseDoubleClicked(MouseButton.LEFT)) {
            show.accept(who);
        } else if (isOwn && IkGui.isMouseClicked(MouseButton.LEFT)) {
            pressed = who;
        } else if (IkGui.isMouseClicked(MouseButton.RIGHT)) {
            menuFor = who;
            IkGui.openPopup(MENU);
        }
    }

    /** Letting go of someone on themselves selects them, and anywhere else changes the groups. */
    private void drag(ThingId over) {
        if (pressed == null) {
            return;
        }
        if (IkGui.isMouseReleased(MouseButton.LEFT)) {
            if (pressed.equals(over)) {
                player.select(pressed);
            } else if (over != null) {
                together.join(pressed, over);
            } else {
                together.split(pressed);
            }
            pressed = null;
        } else if (!IkGui.isMouseDown(MouseButton.LEFT)) {
            pressed = null;
        } else if (!pressed.equals(over)) {
            final Vector2f mouse = IkGui.getIO().mousePosition;
            IkGui.getForegroundDrawList()
                    .addText(
                            IkGui.getFontSize(),
                            mouse.x + SIDE,
                            mouse.y,
                            Tints.PLAIN,
                            over == null
                                    ? ClientStrings.format("GROUP_SPLIT", player.title(pressed))
                                    : ClientStrings.format(
                                            "GROUP_JOIN",
                                            player.title(pressed),
                                            player.title(over)));
        }
    }

    private void drawMenu(@NonNull Moment now) {
        if (!IkGui.beginPopup(MENU)) {
            return;
        }
        if (menuFor == null || now.member(menuFor) == null) {
            IkGui.closeCurrentPopup();
            IkGui.endPopup();
            return;
        }
        IkGui.separatorText(player.title(menuFor));
        if (IkGui.menuItem(ClientStrings.format("PAGE_ITEMS"))) {
            panels.showInParty(menuFor, Page.ITEMS);
        }
        if (IkGui.menuItem(ClientStrings.format("PAGE_SHEET"))) {
            panels.showInParty(menuFor, Page.SHEET);
        }
        if (now.own().contains(menuFor) && now.own().size() > 1) {
            IkGui.separator();
            if (IkGui.menuItem(
                    ClientStrings.format("STAY_BEHIND"),
                    null,
                    false,
                    together.groupOf(menuFor).size() > 1)) {
                together.split(menuFor);
            }
            if (IkGui.menuItem(ClientStrings.format("JOIN_ALL"))) {
                together.joinAll();
            }
            if (IkGui.menuItem(ClientStrings.format("SPLIT_ALL"))) {
                together.splitAll();
            }
        }
        IkGui.endPopup();
    }
}
