package com.ikalagaming.rpg.client.view;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.DrawList;
import com.ikalagaming.graphics.gui.data.Viewport;
import com.ikalagaming.graphics.gui.enums.ColorType;
import com.ikalagaming.graphics.gui.enums.Condition;
import com.ikalagaming.graphics.gui.enums.MouseButton;
import com.ikalagaming.graphics.gui.flags.WindowFlags;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.client.ClientStrings;
import com.ikalagaming.rpg.client.Moment;
import com.ikalagaming.rpg.client.TextPlayer;
import com.ikalagaming.rpg.client.play.Hotbar;
import com.ikalagaming.rpg.client.play.Pointing;
import com.ikalagaming.rpg.client.play.Preview;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.TurnRules;
import com.ikalagaming.rpg.language.GameCommand;
import com.ikalagaming.rpg.language.Narration;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.List;
import java.util.function.Consumer;

/**
 * Draws what whoever is played has at hand at the bottom: how well they are, what is in their
 * hands, what they can do and use, and what is left of their turn.
 */
@RequiredArgsConstructor
final class BarView {

    /** How far it is from the edge, in pixels. */
    private static final float EDGE = 12;

    private static final float PADDING = 6;
    private static final float HEAD_WIDTH = 68;
    private static final float HEAD_HEIGHT = 84;
    private static final float BUTTONS = 116;

    /** The smallest a place gets, however little room there is. */
    private static final float LEAST_SLOT = 30;

    /** How many things are held at most as far as the bar has room. */
    private static final int HANDS = 2;

    private static final float MOVE_WIDTH = 150;

    /** How big the key of a place is written, as a part of other text. */
    private static final float SMALL = 0.7f;

    private static final float WRAP = 320;
    private static final String CONFIRM = "##end_all";

    private static final int WINDOW =
            WindowFlags.NO_TITLE_BAR
                    | WindowFlags.NO_RESIZE
                    | WindowFlags.NO_MOVE
                    | WindowFlags.NO_SCROLLBAR
                    | WindowFlags.NO_SAVED_SETTINGS
                    | WindowFlags.NO_DOCKING
                    | WindowFlags.NO_FOCUS_ON_APPEARING
                    | WindowFlags.NO_BRING_TO_FRONT_ON_FOCUS
                    | WindowFlags.NO_NAV;

    private final LoadedPacks packs;
    private final TextPlayer player;
    private final Pointing pointing;
    private final Hotbar bar;
    private final Portraits portraits;
    private final ItemGrid grid;
    private final Carrying carrying;

    /** Moves the camera to a thing. */
    private final Consumer<ThingId> show;

    /** The place that was pressed and may be dragged, or -1. */
    private int pressed = -1;

    /** The place the mouse is over, or -1. */
    private int over = -1;

    /** How much of the actions what the mouse is over takes. */
    private int cost;

    /** What is to be seen of whoever is played, and when that was. */
    private String remarks = "";

    private int remarksVersion = -1;

    /**
     * Do what is in a place.
     *
     * @param place Which, from 0.
     * @param then Whether to do it after what the character does already.
     */
    void use(int place, boolean then) {
        final Hotbar.Slot slot = bar.shown().get(place);
        if (slot == null) {
            return;
        }
        if (slot.action() != null) {
            pointing.begin(slot.action(), then);
        } else {
            pointing.use(slot.item(), then);
        }
    }

    /**
     * Draw it.
     *
     * @param now What the player knows.
     * @param screen Where.
     * @param room How much of the width it may take from the left, in pixels.
     * @return How far its top is from that of the screen.
     */
    float draw(@NonNull Moment now, @NonNull Viewport screen, float room) {
        final float sides = HEAD_WIDTH + BUTTONS + 6 * PADDING + ItemGrid.GAP;
        final float slot =
                Math.clamp(
                        (float)
                                Math.floor(
                                        (room - 2 * EDGE - sides) / (Hotbar.COLUMNS + 1)
                                                - ItemGrid.GAP),
                        LEAST_SLOT,
                        ItemGrid.SLOT);
        final float head = IkGui.getFrameHeight() + PADDING;
        final float step = slot + ItemGrid.GAP;
        final float wide = sides + (Hotbar.COLUMNS + 1) * step;
        final float high =
                2 * PADDING + Math.max(HEAD_HEIGHT, head + bar.getRows() * step - ItemGrid.GAP);
        // In the middle, or as close to it as there is room
        final float left =
                screen.position.x
                        + Math.max(EDGE, Math.min((screen.size.x - wide) / 2, room - EDGE - wide));
        final float top = screen.position.y + screen.size.y - EDGE - high;
        IkGui.setNextWindowPos(left, top, Condition.ALWAYS);
        IkGui.setNextWindowSize(wide, high, Condition.ALWAYS);
        over = -1;
        if (IkGui.begin("##bar", null, WINDOW)) {
            carrying.cover();
            final float y = top + PADDING;
            float x = left + PADDING;
            drawHead(now, x, y);
            x += HEAD_WIDTH + PADDING;
            drawHands(now, x, y, slot);
            x += step + PADDING;
            drawSlots(now, x, y + head, slot);
            drawTurn(now, x, y);
            drawControls(x + Hotbar.COLUMNS * step - ItemGrid.GAP, y);
            drawButtons(now, x + Hotbar.COLUMNS * step + PADDING, y);
        }
        IkGui.end();
        drag();
        drawRemarks(now, left, top);
        return top - screen.position.y;
    }

    private void drawHead(@NonNull Moment now, float x, float y) {
        final ThingId who = now.self();
        IkGui.setCursorScreenPos(x, y);
        IkGui.invisibleButton("##self", HEAD_WIDTH, HEAD_HEIGHT);
        if (IkGui.isItemHovered()) {
            if (IkGui.isMouseDoubleClicked(MouseButton.LEFT)) {
                show.accept(who);
            }
            if (IkGui.beginTooltip()) {
                IkGui.textUnformatted(player.title(who));
                Health.of(packs, now.who()).draw(Panels.BAR);
                IkGui.textColored(Tints.FAINT, ClientStrings.format("BAR_SELF"));
                IkGui.endTooltip();
            }
        }
        portraits.head(
                IkGui.getWindowDrawList(),
                now.who(),
                player.title(who),
                true,
                x,
                y,
                HEAD_WIDTH,
                HEAD_HEIGHT);
    }

    private void drawHands(@NonNull Moment now, float x, float y, float slot) {
        final List<ThingView> held = now.known().on(now.self(), Relation.HELD_BY);
        final DrawList on = IkGui.getWindowDrawList();
        for (int i = 0; i < HANDS; ++i) {
            final float at = y + i * (slot + ItemGrid.GAP);
            IkGui.setCursorScreenPos(x, at);
            IkGui.pushID(i);
            IkGui.invisibleButton("##hand", slot, slot);
            final boolean isHovered = IkGui.isItemHovered();
            IkGui.popID();
            on.addRect(x, at, x + slot, at + slot, Tints.EDGE, 4);
            if (i >= held.size()) {
                if (isHovered) {
                    IkGui.setTooltip(ClientStrings.format("IN_HAND"));
                }
                continue;
            }
            final ThingId thing = held.get(i).id();
            grid.item(on, thing, x, at, slot);
            if (isHovered) {
                point(thing);
            }
        }
    }

    /** The mouse is over an item. */
    private void point(@NonNull ThingId thing) {
        grid.hover(thing);
        if (IkGui.isMouseClicked(MouseButton.RIGHT)) {
            pointing.open(thing);
        }
    }

    private void drawSlots(@NonNull Moment now, float left, float top, float slot) {
        final List<Hotbar.Slot> shown = bar.shown();
        final ToClient.Member member = now.member(now.self());
        final boolean isTurn = member.mode() == ToClient.Mode.TURN;
        final DrawList on = IkGui.getWindowDrawList();
        final int size = Math.round(IkGui.getFontSize() * SMALL);
        int wanted = 0;
        for (int i = 0; i < shown.size(); ++i) {
            final float x = left + i % Hotbar.COLUMNS * (slot + ItemGrid.GAP);
            final float y = top + i / Hotbar.COLUMNS * (slot + ItemGrid.GAP);
            final Hotbar.Slot what = shown.get(i);
            IkGui.setCursorScreenPos(x, y);
            IkGui.pushID(i);
            IkGui.invisibleButton("##slot", slot, slot);
            IkGui.popID();
            // While one is dragged, the others don't count as hovered
            final boolean isOver = IkGui.isMouseHoveringRect(x, y, x + slot, y + slot);
            if (isOver && (IkGui.isItemHovered() || pressed >= 0)) {
                over = i;
            }
            on.addRect(x, y, x + slot, y + slot, Tints.EDGE, 4);
            if (what != null && !(i == pressed && isMoved())) {
                draw(on, what, x, y, slot);
                final int takes = bar.cost(what);
                if (isTurn && takes > member.actionsLeft()) {
                    on.addRectFilled(x, y, x + slot, y + slot, Tints.SHADE, 4);
                }
                if (isAimed(what)) {
                    on.addRect(x, y, x + slot, y + slot, Tints.ASKING, 4);
                }
                if (IkGui.isItemHovered()) {
                    wanted = takes;
                    on.addRect(x, y, x + slot, y + slot, Tints.PLAIN, 4);
                    tell(what, takes);
                }
            }
            if (i < Hotbar.COLUMNS) {
                final String key = GameKeys.slot(i);
                on.addText(
                        size,
                        x + slot - 3 - DrawList.calcTextWidth(size, key),
                        y + slot - size - 1,
                        Tints.ASKING,
                        key);
            }
            if (IkGui.isItemHovered() && what != null && IkGui.isMouseClicked(MouseButton.LEFT)) {
                pressed = i;
            }
        }
        cost = wanted;
    }

    private void draw(
            @NonNull DrawList on, @NonNull Hotbar.Slot what, float x, float y, float slot) {
        if (what.item() != null) {
            grid.item(on, what.item(), x, y, slot);
        } else {
            on.addRectFilled(x, y, x + slot, y + slot, Tints.SLOT, 4);
            ItemGrid.words(on, player.label(what.action()).name(), x, y, slot);
        }
    }

    /** Whether something waits for a target. */
    private boolean isAimed(@NonNull Hotbar.Slot what) {
        return pointing.getAim() != null
                && (what.item() == null
                        ? pointing.getAim().choice().action().equals(what.action())
                        : what.item().equals(pointing.getAim().instrument()));
    }

    private void tell(@NonNull Hotbar.Slot what, int takes) {
        if (what.item() != null) {
            point(what.item());
            return;
        }
        if (IkGui.beginTooltip()) {
            final Narration.Label label = player.label(what.action());
            IkGui.pushTextWrapPos(WRAP);
            IkGui.textUnformatted(label.name());
            IkGui.textColored(Tints.FAINT, label.text());
            if (takes > 0) {
                IkGui.textColored(Tints.FAINT, ClientStrings.format("BAR_COST", takes));
            }
            IkGui.popTextWrapPos();
            IkGui.endTooltip();
        }
    }

    private boolean isMoved() {
        return bar.canArrange() && IkGui.isMouseDragging(MouseButton.LEFT);
    }

    /** A click uses what is in a place, and dragging moves it, or takes it out. */
    private void drag() {
        if (pressed < 0) {
            return;
        }
        final Hotbar.Slot what = bar.shown().get(pressed);
        if (what == null) {
            pressed = -1;
        } else if (IkGui.isMouseReleased(MouseButton.LEFT)) {
            if (over == pressed) {
                use(pressed, GameKeys.isAfterwards());
            } else if (over >= 0) {
                bar.swap(pressed, over);
            } else {
                bar.remove(pressed);
            }
            pressed = -1;
        } else if (!IkGui.isMouseDown(MouseButton.LEFT)) {
            pressed = -1;
        } else if (isMoved()) {
            final float half = ItemGrid.SLOT / 2;
            draw(
                    IkGui.getForegroundDrawList(),
                    what,
                    IkGui.getIO().mousePosition.x - half,
                    IkGui.getIO().mousePosition.y - half,
                    ItemGrid.SLOT);
        }
    }

    /** What is left of the turn, with what the mouse is over taken off in another color. */
    private void drawTurn(@NonNull Moment now, float x, float y) {
        final ToClient.Member member = now.member(now.self());
        if (member.mode() != ToClient.Mode.TURN) {
            return;
        }
        final TurnRules rules = packs.definitions().turns();
        final Preview preview = pointing.preview();
        final long effort =
                preview == null || preview.left() == Preview.NO_TURNS || !preview.isWay()
                        ? 0
                        : preview.effort();
        final DrawList on = IkGui.getWindowDrawList();
        final float high = IkGui.getFrameHeight();
        final float part = MOVE_WIDTH / Math.max(1, Math.max(rules.move(), member.moveLeft()));
        final float left = x + member.moveLeft() * part;
        on.addRectFilled(x, y, x + MOVE_WIDTH, y + high, Tints.SLOT, 3);
        on.addRectFilled(x, y, left, y + high, Tints.MOVE, 3);
        if (effort > 0) {
            final float after = x + Math.max(0, member.moveLeft() - effort) * part;
            on.addRectFilled(
                    after, y, left, y + high, effort > member.moveLeft() ? Tints.BAD : Tints.USED);
        }
        on.addText(
                IkGui.getFontSize(),
                x + 4,
                y + (high - IkGui.getFontSize()) / 2,
                Tints.PLAIN,
                ClientStrings.format("BAR_MOVE", GameWindow.meters(member.moveLeft())));
        final float radius = high / 3;
        float at = x + MOVE_WIDTH + PADDING + radius;
        final int takes = preview == null || cost > 0 ? cost : takes(preview);
        for (int i = 0; i < Math.max(rules.actions(), member.actionsLeft()); ++i) {
            if (i >= member.actionsLeft()) {
                on.addCircle(at, y + high / 2, radius, Tints.EDGE);
            } else {
                on.addCircleFilled(
                        at,
                        y + high / 2,
                        radius,
                        i >= member.actionsLeft() - takes ? Tints.ASKING : Tints.GOOD);
            }
            at += 2 * radius + 4;
        }
        IkGui.setCursorScreenPos(x + MOVE_WIDTH + PADDING, y);
        IkGui.invisibleButton("##actions", Math.max(1, at - x - MOVE_WIDTH - PADDING), high);
        IkGui.setItemTooltip(ClientStrings.format("BAR_ACTIONS", member.actionsLeft()));
    }

    private int takes(@NonNull Preview preview) {
        return preview.choice() == null
                        || !packs.rules().actions().containsKey(preview.choice().action())
                ? 0
                : packs.rules().actions().get(preview.choice().action()).cost();
    }

    /** What is shown of it, and how. */
    private void drawControls(float right, float y) {
        final Hotbar.Part[] parts = Hotbar.Part.values();
        final float space = IkGui.getStyle().variable.itemSpacing.x;
        final String[] texts = {
            ClientStrings.format("BAR_ALL"),
            ClientStrings.format("BAR_DO"),
            ClientStrings.format("BAR_USE"),
            "-",
            "+",
            ClientStrings.format(bar.isLocked() ? "BAR_LOCKED" : "BAR_OPEN"),
            ClientStrings.format("BAR_RESTORE")
        };
        final int count = bar.canRestore() ? texts.length : texts.length - 1;
        final float padding = 2 * IkGui.getStyle().variable.framePadding.x;
        float wide = -space;
        for (int i = 0; i < count; ++i) {
            wide += IkGui.calcTextSize(texts[i]).x + padding + space;
        }
        IkGui.setCursorScreenPos(right - wide, y);
        for (int i = 0; i < count; ++i) {
            if (i > 0) {
                IkGui.sameLine();
            }
            final boolean isOn = i < parts.length && bar.getPart() == parts[i];
            if (isOn) {
                IkGui.pushStyleColor(ColorType.TEXT, Tints.ASKING);
            }
            final boolean isClicked = IkGui.smallButton(texts[i] + "##control" + i);
            if (isOn) {
                IkGui.popStyleColor();
            }
            if (isClicked) {
                control(i);
            }
            if (i == parts.length || i == parts.length + 1) {
                IkGui.setItemTooltip(ClientStrings.format("BAR_ROWS"));
            } else if (i == parts.length + 2) {
                IkGui.setItemTooltip(ClientStrings.format("BAR_LOCK_HINT"));
            }
        }
    }

    private void control(int which) {
        final Hotbar.Part[] parts = Hotbar.Part.values();
        if (which < parts.length) {
            bar.setPart(parts[which]);
            return;
        }
        switch (which - parts.length) {
            case 0 -> bar.addRows(-1);
            case 1 -> bar.addRows(1);
            case 2 -> bar.setLocked(!bar.isLocked());
            default -> bar.restore();
        }
    }

    private void drawButtons(@NonNull Moment now, float x, float y) {
        final ToClient.Member member = now.member(now.self());
        IkGui.setCursorScreenPos(x, y);
        IkGui.beginGroup();
        if (member.mode() == ToClient.Mode.REAL_TIME) {
            button("TAKE_TURNS", GameCommand.TAKE_TURNS);
        } else {
            final boolean isTurn = member.mode() == ToClient.Mode.TURN;
            IkGui.beginDisabled(!isTurn);
            if (!isTurn) {
                IkGui.button(ClientStrings.format("WAITING"), BUTTONS, 0);
            } else if (member.ended()) {
                button("KEEP_TURN", GameCommand.KEEP_TURN);
            } else {
                button("END_TURN", GameCommand.END_TURN);
            }
            if (now.nextInTurn(now.self()) != null
                    && IkGui.button(ClientStrings.format("END_ALL"), BUTTONS, 0)) {
                if (idle(now) == null) {
                    player.command(GameCommand.END_TURNS);
                } else {
                    IkGui.openPopup(CONFIRM);
                }
            }
            IkGui.endDisabled();
            button("LEAVE_TURNS", GameCommand.LEAVE_TURNS);
        }
        final boolean isPaused = now.situation().paused();
        button(isPaused ? "GO_ON" : "PAUSE", isPaused ? GameCommand.CARRY_ON : GameCommand.PAUSE);
        IkGui.endGroup();
        if (IkGui.beginPopup(CONFIRM)) {
            final ThingId idle = idle(now);
            if (idle == null) {
                IkGui.closeCurrentPopup();
            } else {
                IkGui.textUnformatted(ClientStrings.format("END_ALL_IDLE", player.title(idle)));
                if (IkGui.button(ClientStrings.format("END_ALL_ANYWAY"))) {
                    player.command(GameCommand.END_TURNS);
                    IkGui.closeCurrentPopup();
                }
            }
            IkGui.endPopup();
        }
    }

    private void button(@NonNull String text, @NonNull GameCommand command) {
        if (IkGui.button(ClientStrings.format(text), BUTTONS, 0)) {
            player.command(command);
        }
    }

    /** Someone the player plays in this turn who hasn't done anything in it, or null. */
    private ThingId idle(@NonNull Moment now) {
        final int number = now.member(now.self()).encounter();
        for (ThingId who : now.own()) {
            final ToClient.Member member = now.member(who);
            if (member != null
                    && member.encounter() == number
                    && !member.ended()
                    && !hasBegun(packs, member)) {
                return who;
            }
        }
        return null;
    }

    /**
     * Whether someone has used any of their turn.
     *
     * @param packs The packs.
     * @param member Who.
     * @return True if so.
     */
    static boolean hasBegun(@NonNull LoadedPacks packs, @NonNull ToClient.Member member) {
        final TurnRules rules = packs.definitions().turns();
        return member.moveLeft() < rules.move() || member.actionsLeft() < rules.actions();
    }

    /** What is to be seen of whoever is played, over the bar. */
    private void drawRemarks(@NonNull Moment now, float left, float top) {
        if (remarksVersion != now.version()) {
            remarksVersion = now.version();
            remarks = String.join("  ", player.remarks(now.self()));
        }
        if (!remarks.isEmpty()) {
            final int size = IkGui.getFontSize();
            final float y = top - size - 4;
            final DrawList on = IkGui.getBackgroundDrawList();
            on.addRectFilled(
                    left,
                    y - 2,
                    left + 8 + DrawList.calcTextWidth(size, remarks),
                    y + size + 2,
                    Tints.SHADE,
                    4);
            on.addText(size, left + 4, y, Tints.PLAIN, remarks);
        }
    }
}
