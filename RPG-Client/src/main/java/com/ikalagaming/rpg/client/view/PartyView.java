package com.ikalagaming.rpg.client.view;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.IkBoolean;
import com.ikalagaming.graphics.gui.enums.Condition;
import com.ikalagaming.graphics.gui.flags.ChildFlags;
import com.ikalagaming.graphics.gui.flags.WindowFlags;
import com.ikalagaming.rpg.client.ClientStrings;
import com.ikalagaming.rpg.client.Moment;
import com.ikalagaming.rpg.client.TextPlayer;
import com.ikalagaming.rpg.client.play.Goal;
import com.ikalagaming.rpg.client.play.Page;
import com.ikalagaming.rpg.client.play.Pages;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.joml.Vector2f;

/**
 * The whole party at once: a window for each character, showing whichever page was picked for them,
 * and a bar over them for what they have in common.
 */
@RequiredArgsConstructor
final class PartyView {

    /** How many items are in a row. */
    private static final int COLUMNS = 4;

    /** How wide what is in a window is, in pixels. */
    private static final float WIDTH = ItemGrid.width(COLUMNS);

    /** How high what is below the choice of the page is. */
    private static final float HEIGHT = 470;

    /** How high the drawing of someone is above what they have. */
    private static final float DRAWING = 130;

    /** And on their sheet. */
    private static final float DRAWING_ALONE = 200;

    /** How far apart the windows are. */
    private static final float APART = 6;

    private static final int WINDOW = Panels.WINDOW & ~WindowFlags.NO_COLLAPSE;

    private final TextPlayer player;
    private final CharacterPages parts;
    private final Shelves shelves;
    private final Carrying carrying;

    private final Pages pages = new Pages();
    private final IkBoolean isOpen = new IkBoolean(false);

    /**
     * Open it or close it.
     *
     * @param open Whether it should be open.
     */
    void setOpen(boolean open) {
        isOpen.set(open);
    }

    /**
     * Whether it is open.
     *
     * @return True if so.
     */
    boolean isOpen() {
        return isOpen.get();
    }

    /**
     * Have one character show a page.
     *
     * @param who The character.
     * @param page The page.
     */
    void show(@NonNull ThingId who, @NonNull Page page) {
        pages.show(who, page);
    }

    /**
     * Draw it, if it is open.
     *
     * @param now What the player knows.
     * @param left Where it begins.
     * @param top The same from the top.
     */
    void draw(@NonNull Moment now, float left, float top) {
        if (!isOpen.get()) {
            return;
        }
        IkGui.setNextWindowPos(left, top, Condition.APPEARING);
        if (IkGui.begin(Panels.title("TITLE_PARTY", "party"), isOpen, Panels.WINDOW)) {
            carrying.cover();
            for (Page page : Page.values()) {
                if (IkGui.button(nameOf(page))) {
                    pages.showAll(page);
                }
                IkGui.sameLine();
            }
            shelves.draw(Panels.BAR);
        }
        IkGui.end();
        final float below = 2 * IkGui.getFrameHeight() + 4 * APART;
        int count = 0;
        for (ToClient.Member member : now.situation().party()) {
            final ThingView view = now.known().things().get(member.who());
            if (view != null) {
                drawOne(now, view, left + count * windowWidth(), top + below);
                ++count;
            }
        }
    }

    private static float windowWidth() {
        return WIDTH
                + CharacterPages.SCROLL
                + 2 * IkGui.getStyle().variable.windowPadding.x
                + APART;
    }

    private void drawOne(@NonNull Moment now, @NonNull ThingView view, float left, float top) {
        final ThingId who = view.id();
        IkGui.setNextWindowPos(left, top, Condition.APPEARING);
        if (IkGui.begin(player.title(who) + "###party " + who, null, WINDOW)) {
            carrying.cover();
            // Dropping something anywhere on it hands it over, except where it means more
            final Vector2f at = IkGui.getWindowPos();
            final Vector2f size = IkGui.getWindowSize();
            carrying.accept(
                    at.x, at.y, at.x + size.x, at.y + size.y, new Goal(Goal.Where.CREATURE, who));
            drawChoice(who);
            if (IkGui.beginChild(
                    "##page", WIDTH + CharacterPages.SCROLL, HEIGHT, ChildFlags.NONE)) {
                drawPage(now, view);
            }
            IkGui.endChild();
        }
        IkGui.end();
    }

    /** The page is picked in each window by itself. */
    private void drawChoice(@NonNull ThingId who) {
        IkGui.setNextItemWidth(WIDTH);
        if (IkGui.beginCombo("##choice", nameOf(pages.of(who)))) {
            for (Page page : Page.values()) {
                if (IkGui.selectable(nameOf(page), page == pages.of(who))) {
                    pages.show(who, page);
                }
            }
            IkGui.endCombo();
        }
    }

    private void drawPage(@NonNull Moment now, @NonNull ThingView view) {
        switch (pages.of(view.id())) {
            case ITEMS -> {
                final float before = IkGui.getCursorPosY();
                parts.equipment(now, view, DRAWING);
                final float used = IkGui.getCursorPosY() - before;
                // Whoever wears a lot still sees two rows of what is in the pack, by scrolling
                parts.pack(now, view.id(), COLUMNS, Math.max(HEIGHT - used, 3 * ItemGrid.HIGH));
            }
            case SHEET -> {
                parts.drawing(view, WIDTH, DRAWING_ALONE);
                parts.about(view, WIDTH);
            }
        }
    }

    private static String nameOf(@NonNull Page page) {
        return ClientStrings.format("PAGE_" + page.name());
    }
}
