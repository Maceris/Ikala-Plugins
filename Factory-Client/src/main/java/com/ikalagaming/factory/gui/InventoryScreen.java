package com.ikalagaming.factory.gui;

import com.ikalagaming.factory.client.ClientInventory;
import com.ikalagaming.factory.inventory.AmountText;
import com.ikalagaming.factory.inventory.CountText;
import com.ikalagaming.factory.inventory.Hotbars;
import com.ikalagaming.factory.inventory.MergedInventory;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.DrawList;
import com.ikalagaming.graphics.gui.data.IkString;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.gui.enums.MouseButton;
import com.ikalagaming.graphics.gui.flags.SliderFlags;
import com.ikalagaming.graphics.ui.Align;
import com.ikalagaming.graphics.ui.Anchors;
import com.ikalagaming.graphics.ui.Column;
import com.ikalagaming.graphics.ui.Immediate;
import com.ikalagaming.graphics.ui.Label;
import com.ikalagaming.graphics.ui.Layer;
import com.ikalagaming.graphics.ui.Length;
import com.ikalagaming.graphics.ui.Row;
import com.ikalagaming.graphics.ui.Sizing;
import com.ikalagaming.graphics.ui.Surface;
import com.ikalagaming.graphics.ui.TextInput;
import com.ikalagaming.graphics.ui.UiFrame;

import lombok.NonNull;
import org.joml.Vector2f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Function;
import java.util.function.ToLongFunction;

/**
 * The inventory screen. Along the top, the search line, then a toolbar to sort, group, save the
 * search and make pinned lists, with completions for the word being typed. Below, the sidebar of
 * filters, the inventory's grid with the recently acquired bar over it, the creative menu's grid in
 * creative mode, and the shown hotbar. See the Inventories design doc, "The Inventory Screen" and
 * "Creative Menu".
 *
 * <p>Clicking an entry takes it onto the cursor; right-clicking takes half; Shift-clicking opens
 * the item's menu, to take an exact amount or put it on pinned lists. Items held from the inventory
 * are still in it, so putting them back does nothing on the server. Clicking a hotbar slot while
 * holding an item points the slot at it; right-clicking a slot empties it; the number keys point a
 * slot of the shown hotbar at the item under the mouse. In the creative menu a click takes one, a
 * right-click 64; putting creative items into the inventory grid adds them, and putting the
 * inventory's items onto the creative grid destroys them. Main thread only, which is also the
 * thread the UI draws on.
 */
public final class InventoryScreen {

    /** The screen's surface. */
    public static final String SURFACE_ID = "factory/inventory";

    /** The search line's node ID. */
    static final String SEARCH_ID = "search";

    /** A slot's size in the grids, in pixels at the default font size. */
    private static final float SLOT_PER_FONT = 3.4f;

    /** Space between slots, in pixels. */
    private static final float GAP = 3;

    /** Space between a grid's border and its slots, in pixels. */
    private static final float INSET = 6;

    /** Room for the shown hotbar's number left of its slots, in pixels. */
    private static final float HOTBAR_NUMBER_WIDTH = 24;

    /** The sidebar's width, in pixels. */
    private static final float SIDEBAR_WIDTH = 190;

    /** The most completions shown at once. */
    private static final int COMPLETIONS = 8;

    /** The most the creative menu's amount slider reaches; the field takes any amount. */
    private static final float CREATIVE_SLIDER_MAX = 1_000_000;

    /** The amount the item menu starts with for an item nothing was typed for. */
    private static final String DEFAULT_AMOUNT = "64";

    /** The item menu's popup in the inventory grid. */
    private static final String MENU_INVENTORY = "item-menu-inventory";

    /** The item menu's popup in the creative grid. */
    private static final String MENU_CREATIVE = "item-menu-creative";

    /** The sidebar entry that filters nothing. */
    static final String ENTRY_ALL = "All";

    /** What the screen talks to: the inventory, the game mode and the server. */
    public interface Player {
        /**
         * The player's inventory.
         *
         * @return The inventory, or null while not playing.
         */
        ClientInventory inventory();

        /**
         * Whether the player is in creative mode.
         *
         * @return True in creative.
         */
        boolean creative();

        /**
         * Point a hotbar slot at an item, or empty it.
         *
         * @param slot The slot, numbered across every hotbar.
         * @param item The item, or blank.
         */
        void setHotbarSlot(int slot, @NonNull String item);

        /**
         * Take items from the creative menu, or destroy some in it.
         *
         * @param item The item.
         * @param count How many to take, or below zero, how many to destroy.
         */
        void creativeItems(@NonNull String item, long count);
    }

    /** Kinds of sidebar entry. */
    enum EntryKind {
        /** Everything. */
        ALL,
        /** A built-in category. */
        CATEGORY,
        /** A saved search. */
        SEARCH,
        /** A pinned list. */
        LIST
    }

    /**
     * A sidebar entry.
     *
     * @param kind What kind.
     * @param name Its name.
     */
    record Entry(@NonNull EntryKind kind, @NonNull String name) {}

    /**
     * A click in a grid.
     *
     * @param item The item clicked, or null for the space around them.
     * @param right Whether it was the right button.
     * @param shift Whether Shift was held.
     */
    private record GridClick(String item, boolean right, boolean shift) {}

    /** The graphics that own the surface. */
    private final GraphicsContext graphics;

    /** Items' icons, null for items without one. */
    private Function<String, TextureHandle> icons = item -> null;

    /** The player. */
    private final Player player;

    /** Every item, and what is known about each. */
    private final ItemCatalog catalog;

    /** The player's choices, kept across games. */
    private final InventorySettings settings;

    /** What clicks do, and the items on the cursor. */
    private final InventoryClicks clicks;

    /** The inventory grid's order, which only changes when asked. */
    private final StableOrder inventoryOrder = new StableOrder();

    /** Whether the screen is open. */
    private boolean open;

    /** Whether it was built showing the creative menu. */
    private boolean builtCreative;

    /** Whether it was built showing the recently acquired bar. */
    private boolean builtRecent;

    /** The search line, while open. */
    private TextInput search;

    /** The sidebar entry chosen. */
    private Entry entry = new Entry(EntryKind.ALL, ENTRY_ALL);

    /** The search text the lists were made for. */
    private String searchedFor;

    /** The search the lists were made for. */
    private ItemSearch query = ItemSearch.ALL;

    /** The sidebar entry the lists were made for. */
    private Entry filteredBy;

    /** A saved search entry's search, while one is chosen. */
    private ItemSearch entrySearch = ItemSearch.ALL;

    /**
     * The settings version the lists were made with, to see changes to sorts, lists or searches.
     */
    private long arrangedWith = -1;

    /** The inventory version the inventory list was made for. */
    private long listedVersion = -1;

    /** Work the inventory's order out again at the next frame. */
    private boolean rearrange = true;

    /** The creative menu's groups. */
    private List<InventorySort.Group> creativeGroups = List.of();

    /** Rows of the inventory grid, and what they were laid out for. */
    private final RowCache inventoryRows = new RowCache();

    /** Rows of the creative grid, and what they were laid out for. */
    private final RowCache creativeRows = new RowCache();

    /** How many inventory items each sidebar entry matches, with the search, by entry. */
    private Map<Entry, Integer> entryCounts = Map.of();

    /** Completions for the word being typed. */
    private List<ItemSearch.Completion> completions = List.of();

    /** Whether the mouse was over the inventory grid last frame. */
    private boolean overInventoryGrid;

    /** The item under the mouse in a grid this frame, or null. */
    private String hovered;

    /** The item the item menu is for, or null. */
    private String menuItem;

    /** Whether the item menu is for the creative menu's item. */
    private boolean menuCreative;

    /** Whether the item menu must be opened this frame. */
    private boolean openMenu;

    /** The amount typed in the item menu. */
    private final IkString amountText = new IkString(32);

    /** The item menu's slider. */
    private final float[] amountSlider = {1};

    /** The item whose slot checks want the place of, or null. */
    private String probe;

    /** Whether the probed slot is in the creative grid rather than the inventory's. */
    private boolean probeCreative;

    /** Where the probed slot's center was last drawn, in window points; NaN until it is. */
    private final Vector2f probed = new Vector2f(Float.NaN, Float.NaN);

    /** A grid's rows, kept while the groups and width they were made for stay the same. */
    private static final class RowCache {
        /** The rows. */
        GridRows rows;

        /** The groups they were made for. */
        List<InventorySort.Group> groups;

        /** The columns they were made for. */
        int columns = -1;

        /** The height they fill. */
        float fillTo = -1;

        /**
         * The rows for some groups, made again only if something changed.
         *
         * @param groups The groups.
         * @param columns Slots per row.
         * @param step A slot's size and gap.
         * @param header A header's height.
         * @param fill The height to fill.
         * @return The rows.
         */
        GridRows get(
                @NonNull List<InventorySort.Group> groups,
                int columns,
                float step,
                float header,
                float fill) {
            if (rows == null
                    || this.groups != groups
                    || this.columns != columns
                    || this.fillTo != fill) {
                rows = new GridRows(groups, columns, step, header, fill);
                this.groups = groups;
                this.columns = columns;
                this.fillTo = fill;
            }
            return rows;
        }
    }

    /**
     * An inventory screen.
     *
     * @param graphics The plugin's graphics.
     * @param player The player.
     * @param catalog Every item, for the creative menu, searching and tooltips.
     * @param settings The player's choices, kept across games.
     */
    public InventoryScreen(
            @NonNull GraphicsContext graphics,
            @NonNull Player player,
            @NonNull ItemCatalog catalog,
            @NonNull InventorySettings settings) {
        this.graphics = graphics;
        this.player = player;
        this.catalog = catalog;
        this.settings = settings;
        clicks = new InventoryClicks(player);
    }

    /**
     * Choose where items' icons come from.
     *
     * @param icons Items' icons, null for items without one. Render thread.
     */
    public void setIcons(@NonNull Function<String, TextureHandle> icons) {
        this.icons = icons;
    }

    /** Open the screen, empty-handed, with the search as it was. */
    public void open() {
        if (open || player.inventory() == null) {
            return;
        }
        open = true;
        clicks.drop();
        rearrange = true;
        show();
    }

    /** Close the screen; whatever is on the cursor goes back, and the choices are saved. */
    public void close() {
        if (!open) {
            return;
        }
        open = false;
        clicks.drop();
        hovered = null;
        menuItem = null;
        settings.save();
        if (!graphics.isClosed()) {
            graphics.ui().remove(SURFACE_ID);
        }
    }

    /**
     * Whether the screen is open.
     *
     * @return True if open.
     */
    public boolean isOpen() {
        return open;
    }

    /**
     * Whether a text field has the keyboard, so keys that would close the screen type instead.
     *
     * @return True while typing a search or an amount.
     */
    public boolean isTyping() {
        return open && IkGui.isAnyItemActive();
    }

    /**
     * Start looking for where an item's slot is drawn, for checks that point the mouse at it. The
     * slot must be in view. Main thread only.
     *
     * @param creative Whether to look in the creative grid rather than the inventory's.
     * @param item The item.
     */
    public void probe(boolean creative, @NonNull String item) {
        probe = item;
        probeCreative = creative;
        probed.set(Float.NaN, Float.NaN);
    }

    /**
     * Where the probed slot's center was last drawn, in window points.
     *
     * @return A copy; NaN until it is drawn.
     */
    public Vector2f probed() {
        return new Vector2f(probed);
    }

    /**
     * The items the inventory grid shows, in order, for checks.
     *
     * @return The keys, group by group.
     */
    public List<String> shownInventory() {
        final List<String> keys = new ArrayList<>();
        for (InventorySort.Group group : inventoryOrder.groups()) {
            keys.addAll(group.items());
        }
        return keys;
    }

    /**
     * The headers the inventory grid shows, for checks.
     *
     * @return The headers, in order, empty ones left out.
     */
    public List<String> shownHeaders() {
        final List<String> headers = new ArrayList<>();
        for (InventorySort.Group group : inventoryOrder.groups()) {
            if (!group.header().isEmpty()) {
                headers.add(group.header());
            }
        }
        return headers;
    }

    /**
     * The items on the cursor, for checks.
     *
     * @return Their key and count like {@code test:stone x5}, or empty.
     */
    public String heldText() {
        final InventoryClicks.Held onCursor = clicks.held();
        return onCursor == null ? "" : onCursor.item() + " x" + onCursor.count();
    }

    /**
     * Keep the screen in step each frame: rebuild it when creative mode starts or ends.
     *
     * @param slotPressed The slot of the shown hotbar whose number key was pressed, or -1.
     */
    public void update(int slotPressed) {
        if (!open) {
            return;
        }
        if (player.inventory() == null) {
            close();
            return;
        }
        if (player.creative() != builtCreative || settings.isShowRecent() != builtRecent) {
            clicks.dropCreative();
            show();
        }
        if (slotPressed >= 0 && hovered != null) {
            final ClientInventory inventory = player.inventory();
            player.setHotbarSlot(inventory.getShownBar() * Hotbars.SLOTS + slotPressed, hovered);
        }
    }

    /** Build and show the surface. */
    private void show() {
        builtCreative = player.creative();
        builtRecent = settings.isShowRecent();
        final String text = search == null ? "" : search.text();
        search = new TextInput(SEARCH_ID, text).submitOnEnterOnly(true);
        final float row = IkGui.getFrameHeight() + 8;
        final Column inventoryColumn =
                new Column("inventory")
                        .gap(4)
                        .width(Sizing.grow())
                        .height(Sizing.grow())
                        .add(new Label("inventory-title", "Inventory"));
        if (builtRecent) {
            inventoryColumn.add(
                    new Immediate("recent", this::drawRecent)
                            .height(Sizing.fixed(slotSize() + 2 * INSET)));
        }
        inventoryColumn.add(new Immediate("inventory-grid", this::drawInventory));
        final Row grids = new Row("grids").gap(8).width(Sizing.grow()).height(Sizing.grow());
        grids.add(
                new Immediate("sidebar", this::drawSidebar)
                        .width(Sizing.fixed(SIDEBAR_WIDTH))
                        .height(Sizing.grow()),
                inventoryColumn);
        if (builtCreative) {
            grids.add(
                    new Column("creative")
                            .gap(4)
                            .width(Sizing.grow())
                            .height(Sizing.grow())
                            .add(
                                    new Label("creative-title", "Creative"),
                                    new Immediate("creative-grid", this::drawCreative)));
        }
        final Immediate hotbar =
                new Immediate("hotbar", this::drawHotbar)
                        .height(Sizing.fixed(HotbarHud.SLOT + 2 * INSET));
        final Column content =
                new Column("content")
                        .gap(6)
                        .align(Align.STRETCH)
                        .width(Sizing.grow())
                        .height(Sizing.grow())
                        .add(new Row("top").gap(6).add(new Label("search-label", "Search"), search))
                        .add(new Immediate("toolbar", this::drawToolbar).height(Sizing.fixed(row)))
                        .add(grids, hotbar);
        final Surface surface =
                graphics.ui()
                        .surface(SURFACE_ID)
                        .anchors(Anchors.center())
                        // As large as wanted, but never past the window's edges
                        .width(Sizing.grow(1, Length.ZERO, Length.u(builtCreative ? 1300 : 800)))
                        .height(Sizing.grow(1, Length.ZERO, Length.u(640)))
                        .layer(Layer.NORMAL)
                        // E and the number keys still work while the screen has focus; only the
                        // text fields take the keyboard, while typing
                        .keepsKeyboard(false)
                        .content(content);
        graphics.ui().show(surface);
    }

    /**
     * A slot's size in the grids.
     *
     * @return The size, in pixels.
     */
    private static float slotSize() {
        return IkGui.getFontSize() * SLOT_PER_FONT;
    }

    /**
     * Work out the lists again if the search, the filter, the sort or the inventory changed.
     *
     * @param inventory The inventory.
     */
    private void refreshLists(@NonNull ClientInventory inventory) {
        final String text = search == null ? "" : search.text();
        final boolean searchChanged = !text.equals(searchedFor);
        final boolean entryChanged = !entry.equals(filteredBy);
        final long with = settings.getVersion();
        final boolean sortChanged = with != arrangedWith;
        final boolean versionChanged = inventory.getVersion() != listedVersion;
        if (!searchChanged && !entryChanged && !sortChanged && !versionChanged && !rearrange) {
            return;
        }
        if (searchChanged) {
            query = ItemSearch.parse(text);
            completions = ItemSearch.completions(text, catalog, COMPLETIONS);
        }
        if (entryChanged || sortChanged) {
            entrySearch =
                    entry.kind() == EntryKind.SEARCH
                            ? ItemSearch.parse(settings.searches().getOrDefault(entry.name(), ""))
                            : ItemSearch.ALL;
        }
        final Map<String, Long> held = inventory.entries();
        final ToLongFunction<String> counts = key -> held.getOrDefault(key, 0L);
        final List<String> matching = new ArrayList<>();
        for (String key : query.filter(held.keySet(), catalog, counts)) {
            if (inEntry(entry, key, counts.applyAsLong(key))) {
                matching.add(key);
            }
        }
        final boolean arrangeAll = searchChanged || entryChanged || sortChanged || rearrange;
        if (arrangeAll) {
            inventoryOrder.arrange(arrange(matching, counts));
            final List<String> creative = new ArrayList<>();
            for (String key : query.filter(catalog.keys(), catalog, counts)) {
                if (inEntry(entry, key, counts.applyAsLong(key))) {
                    creative.add(key);
                }
            }
            creativeGroups = List.copyOf(arrange(creative, counts));
            rearrange = false;
        } else {
            inventoryOrder.update(matching, System.currentTimeMillis());
        }
        entryCounts = countEntries(held, counts);
        searchedFor = text;
        filteredBy = entry;
        arrangedWith = with;
        listedVersion = inventory.getVersion();
    }

    /**
     * Sort and group items as chosen.
     *
     * @param items The items.
     * @param counts How many of each the player holds.
     * @return The groups.
     */
    private List<InventorySort.Group> arrange(
            @NonNull List<String> items, @NonNull ToLongFunction<String> counts) {
        return InventorySort.arrange(
                items,
                settings.getOrder(),
                settings.isDescending(),
                settings.getGrouping(),
                catalog,
                counts,
                InventoryCategories.BUILT_IN);
    }

    /**
     * Whether an item is in a sidebar entry.
     *
     * @param in The entry.
     * @param key The item.
     * @param count How many the player holds.
     * @return True if the entry takes it in.
     */
    private boolean inEntry(@NonNull Entry in, @NonNull String key, long count) {
        return switch (in.kind()) {
            case ALL -> true;
            case CATEGORY -> {
                for (InventoryCategories.Category category : InventoryCategories.BUILT_IN) {
                    if (category.name().equals(in.name())) {
                        yield category.search().matches(catalog.info(key), count);
                    }
                }
                yield false;
            }
            case SEARCH ->
                    in.equals(entry)
                            ? entrySearch.matches(catalog.info(key), count)
                            : ItemSearch.parse(settings.searches().getOrDefault(in.name(), ""))
                                    .matches(catalog.info(key), count);
            case LIST -> settings.listHas(in.name(), key);
        };
    }

    /**
     * How many held items that match the search each sidebar entry takes in.
     *
     * @param held What the player holds.
     * @param counts How many of each.
     * @return The counts, by entry.
     */
    private Map<Entry, Integer> countEntries(
            @NonNull Map<String, Long> held, @NonNull ToLongFunction<String> counts) {
        final List<Entry> entries = entries();
        final java.util.HashMap<Entry, Integer> found = new java.util.HashMap<>();
        final List<String> searched = query.filter(held.keySet(), catalog, counts);
        for (Entry each : entries) {
            int count = 0;
            for (String key : searched) {
                if (inEntry(each, key, counts.applyAsLong(key))) {
                    ++count;
                }
            }
            found.put(each, count);
        }
        return found;
    }

    /**
     * Every sidebar entry, in order.
     *
     * @return The entries.
     */
    private List<Entry> entries() {
        final List<Entry> all = new ArrayList<>();
        all.add(new Entry(EntryKind.ALL, ENTRY_ALL));
        for (InventoryCategories.Category category : InventoryCategories.BUILT_IN) {
            all.add(new Entry(EntryKind.CATEGORY, category.name()));
        }
        for (String name : settings.searches().keySet()) {
            all.add(new Entry(EntryKind.SEARCH, name));
        }
        for (String name : settings.lists().keySet()) {
            all.add(new Entry(EntryKind.LIST, name));
        }
        return all;
    }

    /**
     * Draw the toolbar: sort, direction, grouping, the recent bar, saving the search, a new list,
     * and completions for the word being typed.
     *
     * @param frame The frame.
     */
    private void drawToolbar(@NonNull UiFrame frame) {
        // Drawn first each frame: the grids below say what is under the mouse
        hovered = null;
        IkGui.setNextItemWidth(110);
        if (IkGui.beginCombo("Sort", label(settings.getOrder().name()))) {
            for (InventorySort.Order order : InventorySort.Order.values()) {
                if (IkGui.selectable(label(order.name()), order == settings.getOrder())) {
                    frame.fire(() -> settings.setOrder(order));
                }
            }
            IkGui.endCombo();
        }
        IkGui.sameLine();
        if (IkGui.checkbox("Descending", settings.isDescending())) {
            frame.fire(() -> settings.setDescending(!settings.isDescending()));
        }
        IkGui.sameLine();
        IkGui.setNextItemWidth(110);
        if (IkGui.beginCombo("Group", label(settings.getGrouping().name()))) {
            for (InventorySort.Grouping grouping : InventorySort.Grouping.values()) {
                if (IkGui.selectable(label(grouping.name()), grouping == settings.getGrouping())) {
                    frame.fire(() -> settings.setGrouping(grouping));
                }
            }
            IkGui.endCombo();
        }
        IkGui.sameLine();
        if (IkGui.checkbox("Recent", settings.isShowRecent())) {
            frame.fire(() -> settings.setShowRecent(!settings.isShowRecent()));
        }
        IkGui.sameLine();
        final String text = search == null ? "" : search.text().strip();
        if (IkGui.button("Save search") && !text.isEmpty()) {
            frame.fire(
                    () -> {
                        settings.saveSearch(text, text);
                        entry = new Entry(EntryKind.SEARCH, text);
                    });
        }
        IkGui.sameLine();
        if (IkGui.button("New list")) {
            frame.fire(
                    () -> {
                        final String name = newListName();
                        settings.addList(name);
                    });
        }
        for (ItemSearch.Completion completion : completions) {
            IkGui.sameLine();
            if (IkGui.smallButton(completion.label())) {
                final String completed = completion.text();
                frame.fire(
                        () -> {
                            if (search != null) {
                                search.text(completed);
                                search.focus();
                            }
                        });
            }
        }
    }

    /**
     * A name for a new pinned list that no list has yet.
     *
     * @return Like {@code List 2}.
     */
    private String newListName() {
        final Set<String> taken = settings.lists().keySet();
        int number = taken.size() + 1;
        while (taken.contains("List " + number)) {
            ++number;
        }
        return "List " + number;
    }

    /**
     * An enum constant's name as shown: {@code NAME} as {@code Name}.
     *
     * @param constant The constant's name.
     * @return The label.
     */
    private static String label(@NonNull String constant) {
        return constant.charAt(0) + constant.substring(1).toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * Draw the sidebar: every entry with how many held items it matches with the search; saved
     * searches and pinned lists can be removed.
     *
     * @param frame The frame.
     */
    private void drawSidebar(@NonNull UiFrame frame) {
        final DrawList draw = IkGui.getWindowDrawList();
        final Vector2f origin = IkGui.getCursorScreenPos();
        ItemSlots.section(
                draw,
                origin.x,
                origin.y + IkGui.getScrollY(),
                origin.x + IkGui.getContentRegionAvailableX(),
                origin.y + IkGui.getScrollY() + IkGui.getContentRegionAvailableY());
        EntryKind last = null;
        for (Entry each : entries()) {
            if (last != null && each.kind() != last && each.kind() != EntryKind.CATEGORY) {
                IkGui.separator();
                IkGui.textDisabled(each.kind() == EntryKind.SEARCH ? "Saved searches" : "Lists");
            }
            last = each.kind();
            IkGui.pushID(each.kind().ordinal() + "/" + each.name());
            final int count = entryCounts.getOrDefault(each, 0);
            final boolean removable =
                    each.kind() == EntryKind.SEARCH || each.kind() == EntryKind.LIST;
            final float width = IkGui.getContentRegionAvailableX() - (removable ? 26 : 0);
            // The ID after ## stays the same as the count changes, so checks can click it
            final String label = each.name() + " (" + count + ")##entry-" + each.name();
            if (IkGui.selectable(label, each.equals(entry), 0, width, 0)) {
                frame.fire(() -> entry = each);
            }
            if (removable) {
                IkGui.sameLine();
                if (IkGui.smallButton("x")) {
                    frame.fire(() -> remove(each));
                }
            }
            IkGui.popID();
        }
    }

    /**
     * Remove a saved search or pinned list, and choose everything if it was chosen.
     *
     * @param gone The entry.
     */
    private void remove(@NonNull Entry gone) {
        if (gone.kind() == EntryKind.SEARCH) {
            settings.removeSearch(gone.name());
        } else if (gone.kind() == EntryKind.LIST) {
            settings.removeList(gone.name());
        }
        if (gone.equals(entry)) {
            entry = new Entry(EntryKind.ALL, ENTRY_ALL);
        }
    }

    /**
     * Draw the recently acquired bar: the last items picked up, newest first.
     *
     * @param frame The frame.
     */
    private void drawRecent(@NonNull UiFrame frame) {
        final ClientInventory inventory = player.inventory();
        if (inventory == null) {
            return;
        }
        final float size = slotSize();
        final Vector2f origin = IkGui.getCursorScreenPos();
        final float width = IkGui.getContentRegionAvailableX();
        final DrawList draw = IkGui.getWindowDrawList();
        ItemSlots.section(draw, origin.x, origin.y, origin.x + width, origin.y + size + 2 * INSET);
        final List<String> recent = inventory.recent();
        if (recent.isEmpty()) {
            ItemSlots.text(
                    draw,
                    IkGui.getFontSize(),
                    origin.x + INSET + 4,
                    origin.y + INSET + (size - IkGui.getFontSize()) / 2,
                    "Recently picked up items show here",
                    ItemSlots.FRAME);
            return;
        }
        final Vector2f mouse = IkGui.getMousePos();
        final boolean windowHovered = IkGui.isWindowHovered();
        for (int i = 0; i < recent.size(); ++i) {
            final float x = origin.x + INSET + i * (size + GAP);
            final float y = origin.y + INSET;
            if (x + size > origin.x + width - INSET) {
                break;
            }
            final String item = recent.get(i);
            final boolean over = windowHovered && inside(mouse, x, y, size);
            ItemSlots.draw(
                    icons,
                    draw,
                    x,
                    y,
                    size,
                    item,
                    inventory.count(item),
                    over ? ItemSlots.HOVERED : ItemSlots.FRAME);
            if (over) {
                hovered = item;
                tooltip(item, inventory.count(item), false);
                if (IkGui.isMouseClicked(MouseButton.LEFT)) {
                    frame.fire(() -> clicks.inventory(item, false));
                } else if (IkGui.isMouseClicked(MouseButton.RIGHT)) {
                    frame.fire(() -> clicks.inventory(item, true));
                }
            }
        }
    }

    /**
     * Draw the inventory's grid, and its item menu.
     *
     * @param frame The frame.
     */
    private void drawInventory(@NonNull UiFrame frame) {
        final ClientInventory inventory = player.inventory();
        if (inventory == null) {
            return;
        }
        refreshLists(inventory);
        final boolean over = IkGui.isWindowHovered();
        if (overInventoryGrid && !over) {
            // The mouse left the grid: now the order can change without moving things under it
            rearrange = true;
        }
        overInventoryGrid = over;
        final GridClick click =
                drawGrid(inventoryOrder.groups(), inventoryRows, inventory, false, frame);
        if (click != null) {
            if (click.shift() && click.item() != null) {
                openMenu(click.item(), false);
            } else {
                frame.fire(() -> clicks.inventory(click.item(), click.right()));
            }
        }
        drawMenu(false, MENU_INVENTORY, frame);
        drawHeld();
    }

    /**
     * Draw the creative menu's grid, and its item menu.
     *
     * @param frame The frame.
     */
    private void drawCreative(@NonNull UiFrame frame) {
        final ClientInventory inventory = player.inventory();
        if (inventory == null) {
            return;
        }
        refreshLists(inventory);
        final GridClick click = drawGrid(creativeGroups, creativeRows, inventory, true, frame);
        if (click != null) {
            if (click.shift() && click.item() != null) {
                openMenu(click.item(), true);
            } else {
                frame.fire(() -> clicks.creative(click.item(), click.right()));
            }
        }
        drawMenu(true, MENU_CREATIVE, frame);
    }

    /**
     * Open the item menu for an item.
     *
     * @param item The item.
     * @param creative Whether it was clicked in the creative menu.
     */
    private void openMenu(@NonNull String item, boolean creative) {
        menuItem = item;
        menuCreative = creative;
        openMenu = true;
        final String remembered = settings.amount(item);
        amountText.set(remembered.isEmpty() ? DEFAULT_AMOUNT : remembered, true);
        syncSlider(available(item, creative));
    }

    /**
     * How many of an item the item menu can take.
     *
     * @param item The item.
     * @param creative Whether from the creative menu, which has any amount.
     * @return The most.
     */
    private long available(@NonNull String item, boolean creative) {
        if (creative) {
            return MergedInventory.MAX_COUNT;
        }
        final ClientInventory inventory = player.inventory();
        return inventory == null ? 0 : inventory.count(item);
    }

    /**
     * Move the slider to the typed amount, if it is one.
     *
     * @param available How many there are.
     */
    private void syncSlider(long available) {
        final OptionalLong amount = AmountText.take(amountText.get(), available);
        if (amount.isPresent()) {
            amountSlider[0] = (float) Math.min(amount.getAsLong(), sliderMax(available));
        }
    }

    /**
     * The slider's top.
     *
     * @param available How many there are.
     * @return The most the slider reaches.
     */
    private static float sliderMax(long available) {
        return (float) Math.max(1, Math.min(available, (long) CREATIVE_SLIDER_MAX));
    }

    /**
     * Draw the item menu, if it is open in this grid: the item, an exact amount to take by slider
     * or by typing, and the pinned lists it is on.
     *
     * @param creative Whether this is the creative grid.
     * @param id The popup's ID.
     * @param frame The frame.
     */
    private void drawMenu(boolean creative, @NonNull String id, @NonNull UiFrame frame) {
        if (menuItem == null || menuCreative != creative) {
            return;
        }
        if (openMenu) {
            IkGui.openPopup(id);
            openMenu = false;
        }
        if (!IkGui.beginPopup(id)) {
            return;
        }
        final String item = menuItem;
        final ClientInventory inventory = player.inventory();
        final long count = inventory == null ? 0 : inventory.count(item);
        final long available = available(item, creative);
        IkGui.text(catalog.info(item).name());
        IkGui.textDisabled(item + "  -  you have " + CountText.exact(count));
        IkGui.separator();
        if (available > 0) {
            IkGui.setNextItemWidth(260);
            if (IkGui.sliderFloat(
                    "##amount-slider",
                    amountSlider,
                    1,
                    sliderMax(available),
                    "%.0f",
                    SliderFlags.LOGARITHMIC)) {
                amountText.set(Long.toString((long) amountSlider[0]), true);
            }
            IkGui.setNextItemWidth(160);
            if (IkGui.inputText("##amount", amountText)) {
                syncSlider(available);
            }
            final OptionalLong amount = AmountText.take(amountText.get(), available);
            IkGui.sameLine();
            IkGui.textDisabled(
                    amount.isPresent()
                            ? "= " + CountText.exact(amount.getAsLong())
                            : "64, 1k, 1.5m, half or all");
            final boolean enter = IkGui.isKeyPressed(Key.ENTER);
            if ((IkGui.button("Take") || enter) && amount.isPresent()) {
                final long taking = amount.getAsLong();
                final String typed = amountText.get().strip();
                frame.fire(
                        () -> {
                            settings.rememberAmount(item, typed);
                            clicks.take(item, taking, creative);
                        });
                IkGui.closeCurrentPopup();
                menuItem = null;
            }
        } else {
            IkGui.textDisabled("None to take");
        }
        final Set<String> lists = settings.lists().keySet();
        if (!lists.isEmpty()) {
            IkGui.separator();
            for (String list : lists) {
                final boolean on = settings.listHas(list, item);
                if (IkGui.checkbox("On " + list, on)) {
                    frame.fire(() -> settings.setListed(list, item, !on));
                }
            }
        }
        IkGui.endPopup();
    }

    /**
     * Whether the mouse is in a square.
     *
     * @param mouse The mouse.
     * @param x The left.
     * @param y The top.
     * @param size The size.
     * @return True if inside.
     */
    private static boolean inside(@NonNull Vector2f mouse, float x, float y, float size) {
        return mouse.x >= x && mouse.x < x + size && mouse.y >= y && mouse.y < y + size;
    }

    /**
     * Show an item's tooltip: its name, how many the player holds, its key, mod, material and tags.
     *
     * @param item The item.
     * @param count How many the player holds.
     * @param creative Whether over the creative menu, which says how many the player has.
     */
    private void tooltip(@NonNull String item, long count, boolean creative) {
        final ItemInfo info = catalog.info(item);
        final String held =
                creative ? "You have " + CountText.exact(count) : "x " + CountText.exact(count);
        IkGui.setTooltip(info.name() + "\n" + held + "\n" + info.tooltip());
    }

    /**
     * Draw a grid of groups, scrolling: each group's header, its slots, and empty slots filling the
     * view; and say what was clicked.
     *
     * @param groups The groups.
     * @param cache The grid's rows.
     * @param inventory The inventory, for counts.
     * @param creative Whether this is the creative grid.
     * @param frame The frame.
     * @return The click, or null.
     */
    private GridClick drawGrid(
            @NonNull List<InventorySort.Group> groups,
            @NonNull RowCache cache,
            @NonNull ClientInventory inventory,
            boolean creative,
            @NonNull UiFrame frame) {
        final float size = slotSize();
        final float step = size + GAP;
        final float headerHeight = IkGui.getFontSize() + 8;
        final Vector2f content = IkGui.getCursorScreenPos();
        final float width = IkGui.getContentRegionAvailableX();
        final float viewHeight = IkGui.getContentRegionAvailableY();
        final int columns = Math.max(1, (int) ((width - 2 * INSET + GAP) / step));
        final GridRows rows =
                cache.get(groups, columns, step, headerHeight, viewHeight - 2 * INSET);
        // Room for every row, so the child window scrolls; only the rows in view are drawn
        IkGui.dummy(width, Math.max(rows.height() + 2 * INSET, 1));
        final float scroll = IkGui.getScrollY();
        final DrawList draw = IkGui.getWindowDrawList();
        // The section's panel stays put while its slots scroll
        final float top = content.y + scroll;
        ItemSlots.section(draw, content.x, top, content.x + width, top + viewHeight);
        final float originX = content.x + (width - (columns * step - GAP)) / 2;
        final float originY = content.y + INSET;
        final Vector2f mouse = IkGui.getMousePos();
        final boolean windowHovered = IkGui.isWindowHovered();
        final long now = System.currentTimeMillis();
        final boolean shift =
                IkGui.getIO().keyShift
                        || IkGui.isKeyDown(Key.LEFT_SHIFT)
                        || IkGui.isKeyDown(Key.RIGHT_SHIFT);
        GridClick clicked = null;
        final int end = rows.endInView(scroll - INSET, viewHeight);
        for (int r = rows.firstInView(scroll - INSET); r < end; ++r) {
            final GridRows.Row row = rows.rows().get(r);
            final float y = originY + row.top();
            if (row.header() != null) {
                ItemSlots.text(
                        draw,
                        IkGui.getFontSize(),
                        originX,
                        y + (headerHeight - IkGui.getFontSize()) / 2,
                        row.header(),
                        ItemSlots.SELECTED);
                continue;
            }
            final List<String> items =
                    row.group() >= 0 && row.group() < groups.size()
                            ? groups.get(row.group()).items()
                            : List.of();
            for (int column = 0; column < columns; ++column) {
                final int index = row.first() + column;
                final float x = originX + column * step;
                if (index >= row.end()) {
                    ItemSlots.draw(icons, draw, x, y, size, Hotbars.EMPTY, -1, ItemSlots.FRAME);
                    continue;
                }
                final String item = items.get(index);
                if (creative == probeCreative && item.equals(probe)) {
                    final Vector2f window = IkGui.getMainViewport().position;
                    probed.set(x + size / 2 - window.x, y + size / 2 - window.y);
                }
                final boolean over = windowHovered && inside(mouse, x, y, size);
                final boolean fresh = !creative && inventoryOrder.highlighted(item, now);
                ItemSlots.draw(
                        icons,
                        draw,
                        x,
                        y,
                        size,
                        item,
                        creative ? -1 : inventory.count(item),
                        over ? ItemSlots.HOVERED : fresh ? ItemSlots.ARRIVED : ItemSlots.FRAME);
                if (over) {
                    hovered = item;
                    tooltip(item, inventory.count(item), creative);
                    if (IkGui.isMouseClicked(MouseButton.LEFT)) {
                        clicked = new GridClick(item, false, shift);
                    } else if (IkGui.isMouseClicked(MouseButton.RIGHT)) {
                        clicked = new GridClick(item, true, shift);
                    }
                }
            }
        }
        if (clicked == null
                && windowHovered
                && (IkGui.isMouseClicked(MouseButton.LEFT)
                        || IkGui.isMouseClicked(MouseButton.RIGHT))) {
            clicked = new GridClick(null, false, false);
        }
        return clicked;
    }

    /**
     * Draw the shown hotbar, and point slots at the held item when clicked.
     *
     * @param frame The frame.
     */
    private void drawHotbar(@NonNull UiFrame frame) {
        final ClientInventory inventory = player.inventory();
        if (inventory == null) {
            return;
        }
        final float size = IkGui.getContentRegionAvailableY() - 2 * INSET;
        final float step = size + GAP;
        final Vector2f origin = IkGui.getCursorScreenPos();
        final float slotsWidth = Hotbars.SLOTS * step - GAP;
        final float left =
                origin.x + Math.max(0, (IkGui.getContentRegionAvailableX() - slotsWidth) / 2);
        final Vector2f mouse = IkGui.getMousePos();
        final boolean windowHovered = IkGui.isWindowHovered();
        final DrawList draw = IkGui.getWindowDrawList();
        // The panel takes in the hotbar's number to the left of the slots
        ItemSlots.section(
                draw,
                left - HOTBAR_NUMBER_WIDTH - INSET,
                origin.y,
                left + slotsWidth + INSET,
                origin.y + size + 2 * INSET);
        ItemSlots.text(
                draw,
                IkGui.getFontSize(),
                left - HOTBAR_NUMBER_WIDTH + 4,
                origin.y + INSET + (size - IkGui.getFontSize()) / 2,
                Integer.toString(inventory.getShownBar() + 1),
                ItemSlots.SELECTED);
        for (int i = 0; i < Hotbars.SLOTS; ++i) {
            final float x = left + i * step;
            final float y = origin.y + INSET;
            final boolean over = windowHovered && inside(mouse, x, y, size);
            final String item = inventory.shownItem(i);
            ItemSlots.draw(
                    icons,
                    draw,
                    x,
                    y,
                    size,
                    item,
                    item.isEmpty() ? -1 : inventory.count(item),
                    over ? ItemSlots.HOVERED : ItemSlots.FRAME);
            if (!over) {
                continue;
            }
            final int slot = inventory.getShownBar() * Hotbars.SLOTS + i;
            if (!item.isEmpty()) {
                tooltip(item, inventory.count(item), false);
            }
            if (IkGui.isMouseClicked(MouseButton.LEFT)) {
                frame.fire(() -> clicks.hotbar(slot, false));
            } else if (IkGui.isMouseClicked(MouseButton.RIGHT)) {
                frame.fire(() -> clicks.hotbar(slot, true));
            }
        }
    }

    /** Draw the items on the cursor, over everything. */
    private void drawHeld() {
        final InventoryClicks.Held onCursor = clicks.held();
        if (onCursor == null) {
            return;
        }
        final float size = slotSize();
        final Vector2f mouse = IkGui.getMousePos();
        ItemSlots.draw(
                icons,
                IkGui.getForegroundDrawList(),
                mouse.x - size / 2,
                mouse.y - size / 2,
                size,
                onCursor.item(),
                onCursor.count(),
                ItemSlots.SELECTED);
    }
}
