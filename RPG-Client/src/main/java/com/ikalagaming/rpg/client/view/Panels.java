package com.ikalagaming.rpg.client.view;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.IkBoolean;
import com.ikalagaming.graphics.gui.data.Viewport;
import com.ikalagaming.graphics.gui.enums.Condition;
import com.ikalagaming.graphics.gui.flags.ChildFlags;
import com.ikalagaming.graphics.gui.flags.WindowFlags;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.client.ClientStrings;
import com.ikalagaming.rpg.client.Moment;
import com.ikalagaming.rpg.client.Task;
import com.ikalagaming.rpg.client.TextPlayer;
import com.ikalagaming.rpg.client.play.Belongings;
import com.ikalagaming.rpg.client.play.Goal;
import com.ikalagaming.rpg.client.play.Handling;
import com.ikalagaming.rpg.client.play.Page;
import com.ikalagaming.rpg.client.play.Pointing;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.language.GameCommand;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;
import org.joml.Vector2f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The windows about what the party has, what is in something, what is near and single things. */
final class Panels {

    /** How wide a bar in a window is. */
    static final float BAR = 200;

    /** How many items are in a row. */
    private static final int COLUMNS = 4;

    /** How many items are in a row of the pack in one's own window. */
    private static final int OWN_COLUMNS = 6;

    /** How high what is in one's own window is. */
    private static final float OWN_HEIGHT = 420;

    /** How wide the text about oneself in it is. */
    private static final float OWN_WIDTH = 220;

    /** How wide the texts about quests are. */
    private static final float QUESTS_WIDTH = 360;

    /** How far away something counts as near, in thousandths of a meter. */
    private static final long NEAR = 5000;

    /** How high the drawing of someone in their window is. */
    private static final float DRAWING = 220;

    static final int WINDOW =
            WindowFlags.ALWAYS_AUTO_RESIZE
                    | WindowFlags.NO_COLLAPSE
                    | WindowFlags.NO_NAV
                    | WindowFlags.NO_DOCKING
                    | WindowFlags.NO_SAVED_SETTINGS;

    private final LoadedPacks packs;
    private final TextPlayer player;
    private final Pointing pointing;
    private final Belongings belongings;
    private final Handling handling;
    private final ItemGrid grid;
    private final Carrying carrying;
    private final Shelves shelves;
    private final CharacterPages parts;
    private final PartyView party;
    private final TradeWindow trade;

    /** Whether there are windows about whoever is played. */
    private final IkBoolean isItemsOpen = new IkBoolean(false);

    private final IkBoolean isSheetOpen = new IkBoolean(false);
    private final IkBoolean isNearbyOpen = new IkBoolean(false);
    private final IkBoolean isQuestsOpen = new IkBoolean(false);

    /** What someone looks into, in the order it was opened. */
    private final List<Inside> containers = new ArrayList<>();

    /** The things with a window of their own, in the order they were opened. */
    private final List<ThingId> examined = new ArrayList<>();

    /** What to open the menu of once its owner is played, or null. */
    private ThingId menuNext;

    /** What someone looks into. */
    private record Inside(@NonNull ThingId who, @NonNull ThingId thing) {}

    private final ItemGrid.Clicks clicks =
            new ItemGrid.Clicks() {
                @Override
                public void press(@NonNull ThingId thing) {
                    carrying.press(thing);
                }

                @Override
                public void use(@NonNull ThingId thing) {
                    Panels.this.use(thing);
                }

                @Override
                public void menu(@NonNull ThingId thing) {
                    openMenu(thing);
                }
            };

    /**
     * The windows of a game.
     *
     * @param packs The packs.
     * @param player Whose game it is.
     * @param pointing What the mouse does on the map.
     * @param belongings The cards, the order and what is selected.
     * @param handling Moves things between windows.
     * @param pictures The pictures of items and characters.
     * @param grid Draws items.
     * @param carrying What the mouse carries.
     */
    Panels(
            @NonNull LoadedPacks packs,
            @NonNull TextPlayer player,
            @NonNull Pointing pointing,
            @NonNull Belongings belongings,
            @NonNull Handling handling,
            @NonNull Pictures pictures,
            @NonNull ItemGrid grid,
            @NonNull Carrying carrying) {
        this.packs = packs;
        this.player = player;
        this.pointing = pointing;
        this.belongings = belongings;
        this.handling = handling;
        this.grid = grid;
        this.carrying = carrying;
        shelves = new Shelves(belongings);
        parts =
                new CharacterPages(
                        packs, player, belongings, pictures, grid, carrying, shelves, clicks);
        party = new PartyView(player, parts, shelves, carrying);
        trade = new TradeWindow(player, parts, shelves, grid, carrying, this::show);
    }

    /** Open the window with what whoever is played has, or close it. */
    void toggleItems() {
        isItemsOpen.set(!isItemsOpen.get());
        party.setOpen(false);
        belongings.clear();
    }

    /** Open the window about whoever is played, or close it. */
    void toggleSheet() {
        isSheetOpen.set(!isSheetOpen.get());
        party.setOpen(false);
    }

    /** Open the windows of the whole party, or close them. */
    void toggleParty() {
        openParty(!party.isOpen());
    }

    /**
     * Open the windows of the whole party with a page for one of them. The others stay as they are.
     *
     * @param who The character.
     * @param page The page.
     */
    void showInParty(@NonNull ThingId who, @NonNull Page page) {
        party.show(who, page);
        openParty(true);
    }

    /** The party's windows have all that is in those of whoever is played. */
    private void openParty(boolean isOpen) {
        party.setOpen(isOpen);
        isItemsOpen.set(false);
        isSheetOpen.set(false);
        belongings.clear();
    }

    /** Open the window with what is near, or close it. */
    void toggleNearby() {
        isNearbyOpen.set(!isNearbyOpen.get());
    }

    /** Open the window with the quests, or close it. */
    void toggleQuests() {
        isQuestsOpen.set(!isQuestsOpen.get());
    }

    /**
     * Open a window about a thing, or close it.
     *
     * @param thing The thing.
     */
    void examine(@NonNull ThingId thing) {
        if (!examined.remove(thing)) {
            examined.add(thing);
        }
    }

    private void show(@NonNull ThingId thing) {
        if (!isExamined(thing)) {
            examine(thing);
        }
    }

    /**
     * Whether a thing has a window.
     *
     * @param thing The thing.
     * @return True if so.
     */
    boolean isExamined(@NonNull ThingId thing) {
        return examined.contains(thing);
    }

    /**
     * Show what is in something.
     *
     * @param who Whoever looks into it.
     * @param thing What they look into.
     */
    void open(@NonNull ThingId who, @NonNull ThingId thing) {
        containers.removeIf(inside -> inside.thing().equals(thing));
        containers.add(new Inside(who, thing));
    }

    /**
     * Close the window that was opened last.
     *
     * @return Whether there was one.
     */
    boolean close() {
        if (!examined.isEmpty()) {
            examined.removeLast();
        } else if (trade.close()) {
            return true;
        } else if (!containers.isEmpty()) {
            containers.removeLast();
        } else if (isQuestsOpen.get()) {
            isQuestsOpen.set(false);
        } else if (isNearbyOpen.get()) {
            isNearbyOpen.set(false);
        } else if (isSheetOpen.get()) {
            isSheetOpen.set(false);
        } else if (isItemsOpen.get()) {
            isItemsOpen.set(false);
        } else if (party.isOpen()) {
            party.setOpen(false);
        } else {
            return false;
        }
        return true;
    }

    /**
     * Draw them all.
     *
     * @param now What the player knows.
     * @param screen Where.
     */
    void draw(@NonNull Moment now, @NonNull Viewport screen) {
        shelves.refresh(now);
        if (menuNext != null && now.self().equals(now.world().carrier(menuNext).orElse(null))) {
            pointing.open(menuNext);
            menuNext = null;
        }
        final float left = screen.position.x + 100;
        final float top = screen.position.y + 84;
        party.draw(now, left, top);
        drawOwn(now, left, top);
        trade.draw(now, screen);
        if (isNearbyOpen.get()) {
            IkGui.setNextWindowPos(
                    screen.position.x + screen.size.x / 2,
                    screen.position.y + screen.size.y / 2,
                    Condition.APPEARING);
            if (IkGui.begin(title("TITLE_NEARBY", "nearby"), isNearbyOpen, WINDOW)) {
                carrying.cover();
                grid.draw(shelves.list("near", () -> near(now)), COLUMNS + 2, 0, clicks);
            }
            IkGui.end();
        }
        if (isQuestsOpen.get()) {
            IkGui.setNextWindowPos(
                    screen.position.x + screen.size.x / 2, top, Condition.APPEARING, 0.5f, 0);
            if (IkGui.begin(title("TITLE_QUESTS", "quests"), isQuestsOpen, WINDOW)) {
                carrying.cover();
                drawQuests(now);
            }
            IkGui.end();
        }
        containers.removeIf(inside -> !player.isNear(inside.who(), inside.thing()));
        for (Inside inside : List.copyOf(containers)) {
            drawInside(now, inside, screen);
        }
        examined.removeIf(thing -> !now.known().things().containsKey(thing));
        for (ThingId thing : List.copyOf(examined)) {
            drawOne(now, thing, screen);
        }
    }

    /**
     * What a window is called, and what it is known by whatever language that is in.
     *
     * @param key The key of its name.
     * @param id What it is known by.
     * @return Both.
     */
    static String title(@NonNull String key, @NonNull String id) {
        return ClientStrings.format(key) + "###" + id;
    }

    /** What is left to do, and then what is over. */
    private void drawQuests(@NonNull Moment now) {
        IkGui.dummy(QUESTS_WIDTH, 0);
        if (now.tasks().isEmpty()) {
            IkGui.textColored(Tints.FAINT, ClientStrings.format("QUESTS_NONE"));
            return;
        }
        IkGui.pushTextWrapPos(QUESTS_WIDTH);
        for (Task task : now.tasks()) {
            if (!task.isOver()) {
                IkGui.separatorText(titleOf(task));
                drawPast(task);
                IkGui.textUnformatted(task.text());
            }
        }
        if (now.tasks().stream().anyMatch(Task::isOver)
                && IkGui.collapsingHeader(ClientStrings.format("QUESTS_OVER"))) {
            for (Task task : now.tasks()) {
                if (task.isOver()) {
                    IkGui.separatorText(titleOf(task));
                    drawPast(task);
                    IkGui.textColored(Tints.FAINT, task.text());
                }
            }
        }
        IkGui.popTextWrapPos();
    }

    private static void drawPast(@NonNull Task task) {
        for (String text : task.before()) {
            IkGui.textColored(Tints.FAINT, text);
        }
    }

    private String titleOf(@NonNull Task task) {
        return task.of() == null
                ? task.title()
                : ClientStrings.format("QUEST_OF", task.title(), player.title(task.of()));
    }

    private List<ThingView> near(@NonNull Moment now) {
        return now.known().things().values().stream()
                .filter(ThingView::inSight)
                .filter(view -> view.holder() == null || view.relation() == Relation.ON)
                .filter(view -> now.world().distance(view.id()) <= NEAR)
                .filter(view -> packs.rules().isItem(packs.blueprint(view.blueprint())))
                .toList();
    }

    /** The windows about whoever is played, which go on to someone else when they are. */
    private void drawOwn(@NonNull Moment now, float left, float top) {
        final ThingView self = now.known().things().get(now.self());
        if (self == null) {
            return;
        }
        if (isItemsOpen.get()) {
            IkGui.setNextWindowPos(left, top, Condition.APPEARING);
            if (IkGui.begin(player.title(self.id()) + "###items", isItemsOpen, WINDOW)) {
                carrying.cover();
                drawItems(now, self);
            }
            IkGui.end();
        }
        if (isSheetOpen.get()) {
            IkGui.setNextWindowPos(left, top, Condition.APPEARING);
            if (IkGui.begin(title("TITLE_SHEET", "sheet"), isSheetOpen, WINDOW)) {
                carrying.cover();
                parts.drawing(self, Cards.WIDTH, DRAWING);
                parts.about(self, Cards.WIDTH);
            }
            IkGui.end();
        }
    }

    /** From the left: about them, what is in hand and worn, and what is in the pack. */
    private void drawItems(@NonNull Moment now, @NonNull ThingView self) {
        final float scroll = CharacterPages.SCROLL;
        if (IkGui.beginChild("##about", OWN_WIDTH + scroll, OWN_HEIGHT, ChildFlags.NONE)) {
            parts.about(self, OWN_WIDTH);
        }
        IkGui.endChild();
        IkGui.sameLine();
        if (IkGui.beginChild(
                "##equipment", ItemGrid.width(COLUMNS) + scroll, OWN_HEIGHT, ChildFlags.NONE)) {
            parts.equipment(now, self, DRAWING);
        }
        IkGui.endChild();
        IkGui.sameLine();
        IkGui.beginGroup();
        shelves.draw(BAR);
        parts.pack(now, self.id(), OWN_COLUMNS, OWN_HEIGHT - IkGui.getFrameHeightWithSpacing());
        IkGui.endGroup();
    }

    private void drawInside(@NonNull Moment now, @NonNull Inside inside, @NonNull Viewport screen) {
        final ThingId thing = inside.thing();
        final IkBoolean isOpen = new IkBoolean(true);
        IkGui.setNextWindowPos(
                screen.position.x + screen.size.x * 0.55f,
                screen.position.y + screen.size.y / 4,
                Condition.APPEARING);
        if (IkGui.begin(player.title(thing) + "###in " + thing, isOpen, WINDOW)) {
            carrying.cover();
            final Vector2f start = IkGui.getCursorScreenPos();
            final float left = start.x;
            final float top = start.y;
            final List<ThingId> things =
                    shelves.list("in " + thing, () -> now.known().on(thing, Relation.IN));
            if (things.isEmpty()) {
                IkGui.pushTextWrapPos(ItemGrid.width(COLUMNS));
                IkGui.textColored(Tints.FAINT, player.inside(thing));
                IkGui.popTextWrapPos();
            }
            grid.draw(things, COLUMNS, Math.max(0, COLUMNS * 2 - things.size()), clicks);
            final int rows = Math.max(2, (things.size() + COLUMNS - 1) / COLUMNS);
            carrying.accept(
                    left,
                    top,
                    left + ItemGrid.width(COLUMNS),
                    top + rows * ItemGrid.HIGH,
                    new Goal(Goal.Where.INSIDE, thing));
            if (!things.isEmpty() && IkGui.button(ClientStrings.format("TAKE_ALL"))) {
                takeAll(now, inside);
            }
        }
        IkGui.end();
        if (!isOpen.get()) {
            containers.remove(inside);
        }
    }

    private void takeAll(@NonNull Moment now, @NonNull Inside inside) {
        final ThingId who = now.world().carrier(inside.thing()).orElse(inside.who());
        handling.move(
                now,
                Handling.fitting(now, who, inside.thing()),
                new Goal(Goal.Where.PACK, who),
                false);
    }

    private void drawOne(@NonNull Moment now, @NonNull ThingId thing, @NonNull Viewport screen) {
        final ThingView view = now.known().things().get(thing);
        final IkBoolean isOpen = new IkBoolean(true);
        IkGui.setNextWindowPos(
                screen.position.x + screen.size.x / 2,
                screen.position.y + screen.size.y / 5,
                Condition.APPEARING,
                0.5f,
                0);
        if (IkGui.begin(ClientStrings.format("TITLE_THING") + "###" + thing, isOpen, WINDOW)) {
            carrying.cover();
            parts.drawing(view, Cards.WIDTH, DRAWING);
            parts.about(view, Cards.WIDTH);
        }
        IkGui.end();
        if (!isOpen.get()) {
            examined.remove(thing);
        }
    }

    /** Look into a container, or change whether something is in hand. */
    private void use(@NonNull ThingId thing) {
        final Moment now = pointing.getNow();
        final ThingView view = now.known().things().get(thing);
        if (view == null) {
            return;
        }
        final ThingId owner = now.world().carrier(thing).orElse(null);
        final ThingId who = owner == null ? now.self() : owner;
        if (!now.own().contains(who)) {
            return;
        }
        if (packs.blueprint(view.blueprint()).has(Relation.IN.getHolderTag())) {
            player.act(who, GameCommand.LOOK_IN.getId(), Map.of(Rules.PATIENT, thing), false);
            return;
        }
        final boolean isHeld = who.equals(view.holder()) && view.relation() == Relation.HELD_BY;
        final boolean isPacked =
                who.equals(view.holder()) && view.relation() == Relation.CARRIED_BY;
        handling.move(
                now,
                List.of(thing),
                new Goal(isHeld || !isPacked ? Goal.Where.PACK : Goal.Where.HANDS, who),
                false);
    }

    /** Open the menu of a thing. What another character has is for them to use. */
    private void openMenu(@NonNull ThingId thing) {
        final Moment now = pointing.getNow();
        final ThingId owner = now.world().carrier(thing).orElse(null);
        if (owner == null || owner.equals(now.self()) || !now.own().contains(owner)) {
            pointing.open(thing);
        } else {
            menuNext = thing;
            player.select(owner);
        }
    }
}
