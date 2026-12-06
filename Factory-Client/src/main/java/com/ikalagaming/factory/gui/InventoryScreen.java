package com.ikalagaming.factory.gui;

import com.ikalagaming.factory.client.ClientInventory;
import com.ikalagaming.factory.inventory.CountText;
import com.ikalagaming.factory.inventory.Hotbars;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.DrawList;
import com.ikalagaming.graphics.gui.enums.MouseButton;
import com.ikalagaming.graphics.ui.Align;
import com.ikalagaming.graphics.ui.Anchors;
import com.ikalagaming.graphics.ui.Column;
import com.ikalagaming.graphics.ui.Immediate;
import com.ikalagaming.graphics.ui.Label;
import com.ikalagaming.graphics.ui.Layer;
import com.ikalagaming.graphics.ui.Row;
import com.ikalagaming.graphics.ui.Sizing;
import com.ikalagaming.graphics.ui.Surface;
import com.ikalagaming.graphics.ui.TextInput;
import com.ikalagaming.graphics.ui.UiFrame;

import lombok.NonNull;
import org.joml.Vector2f;

import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * The inventory screen: a search line, the sorted grid of everything the player holds, the creative
 * menu's grid of every item while in creative mode, and the shown hotbar to point slots at items.
 * See the Inventories design doc, "The Inventory Screen" and "Creative Menu".
 *
 * <p>Clicking an entry takes it onto the cursor; right-clicking takes half. Items held from the
 * inventory are still in it, so putting them back does nothing on the server. Clicking a hotbar
 * slot while holding an item points the slot at it; right-clicking a slot empties it; the number
 * keys point a slot of the shown hotbar at the item under the mouse. In the creative menu a click
 * takes one, a right-click 64; putting creative items into the inventory grid adds them, and
 * putting the inventory's items onto the creative grid destroys them. Main thread only, which is
 * also the thread the UI draws on.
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

    /** The graphics that own the surface. */
    private final GraphicsContext graphics;

    /** The player. */
    private final Player player;

    /** Every item, for the creative menu, sorted. */
    private final List<String> allItems;

    /** Each item's tags, for searching. */
    private final Function<String, Set<String>> tagsOf;

    /** Whether the screen is open. */
    private boolean open;

    /** Whether it was built showing the creative menu. */
    private boolean builtCreative;

    /** The search line, while open. */
    private TextInput search;

    /** The search text the lists were made for. */
    private String searchedFor;

    /** The inventory version the inventory list was made for. */
    private long listedVersion = -1;

    /** The inventory's items that match the search, sorted. */
    private List<String> inventoryItems = List.of();

    /** Every item that matches the search, sorted. */
    private List<String> creativeItems = List.of();

    /** What clicks do, and the items on the cursor. */
    private final InventoryClicks clicks;

    /** The item under the mouse in a grid this frame, or null. */
    private String hovered;

    /** The item whose slot checks want the place of, or null. */
    private String probe;

    /** Whether the probed slot is in the creative grid rather than the inventory's. */
    private boolean probeCreative;

    /** Where the probed slot's center was last drawn, in window points; NaN until it is. */
    private final Vector2f probed = new Vector2f(Float.NaN, Float.NaN);

    /**
     * An inventory screen.
     *
     * @param graphics The plugin's graphics.
     * @param player The player.
     * @param allItems Every item's full name, for the creative menu.
     * @param tagsOf Each item's tags, for searching.
     */
    public InventoryScreen(
            @NonNull GraphicsContext graphics,
            @NonNull Player player,
            @NonNull List<String> allItems,
            @NonNull Function<String, Set<String>> tagsOf) {
        this.graphics = graphics;
        this.player = player;
        this.allItems = List.copyOf(allItems);
        this.tagsOf = tagsOf;
        clicks = new InventoryClicks(player);
    }

    /** Open the screen, empty-handed, with the search as it was. */
    public void open() {
        if (open || player.inventory() == null) {
            return;
        }
        open = true;
        clicks.drop();
        show();
    }

    /** Close the screen; whatever is on the cursor goes back. */
    public void close() {
        if (!open) {
            return;
        }
        open = false;
        clicks.drop();
        hovered = null;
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
     * Whether the search line has the keyboard, so keys that would close the screen type instead.
     *
     * @return True while typing a search.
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
        if (player.creative() != builtCreative) {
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
        final String text = search == null ? "" : search.text();
        search = new TextInput(SEARCH_ID, text).submitOnEnterOnly(true);
        final Row grids = new Row("grids").gap(8).width(Sizing.grow()).height(Sizing.grow());
        grids.add(
                new Column("inventory")
                        .gap(4)
                        .width(Sizing.grow())
                        .height(Sizing.grow())
                        .add(
                                new Label("inventory-title", "Inventory"),
                                new Immediate("inventory-grid", this::drawInventory)));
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
                        .add(grids, hotbar);
        final Surface surface =
                graphics.ui()
                        .surface(SURFACE_ID)
                        .anchors(Anchors.center())
                        .width(Sizing.fixed(builtCreative ? 1100 : 600))
                        .height(Sizing.fixed(560))
                        .layer(Layer.NORMAL)
                        // E and the number keys still work while the screen has focus; only the
                        // search line takes the keyboard, while typing
                        .keepsKeyboard(false)
                        .content(content);
        graphics.ui().show(surface);
    }

    /**
     * Work out the lists again if the search or the inventory changed.
     *
     * @param inventory The inventory.
     */
    private void refreshLists(@NonNull ClientInventory inventory) {
        final String text = search == null ? "" : search.text();
        final boolean searchChanged = !text.equals(searchedFor);
        if (searchChanged || inventory.getVersion() != listedVersion) {
            final ItemSearch query = ItemSearch.parse(text);
            inventoryItems = query.filter(inventory.entries().keySet(), tagsOf);
            listedVersion = inventory.getVersion();
            if (searchChanged) {
                creativeItems = query.filter(allItems, tagsOf);
            }
            searchedFor = text;
        }
    }

    /**
     * Draw the inventory's grid.
     *
     * @param frame The frame.
     */
    private void drawInventory(@NonNull UiFrame frame) {
        final ClientInventory inventory = player.inventory();
        if (inventory == null) {
            return;
        }
        refreshLists(inventory);
        hovered = null;
        final int clicked = drawGrid(inventoryItems, inventory, true, false, frame);
        if (clicked >= 0) {
            final String item = inventoryItems.get(clicked >> 1);
            final boolean right = (clicked & 1) != 0;
            frame.fire(() -> clicks.inventory(item, right));
        } else if (clicked == CLICKED_SPACE) {
            frame.fire(() -> clicks.inventory(null, false));
        }
        drawHeld();
    }

    /**
     * Draw the creative menu's grid.
     *
     * @param frame The frame.
     */
    private void drawCreative(@NonNull UiFrame frame) {
        final ClientInventory inventory = player.inventory();
        if (inventory == null) {
            return;
        }
        refreshLists(inventory);
        final int clicked = drawGrid(creativeItems, inventory, false, true, frame);
        if (clicked >= 0) {
            final String item = creativeItems.get(clicked >> 1);
            final boolean right = (clicked & 1) != 0;
            frame.fire(() -> clicks.creative(item, right));
        } else if (clicked == CLICKED_SPACE) {
            frame.fire(() -> clicks.creative(null, false));
        }
    }

    /** What {@link #drawGrid} returns when nothing was clicked. */
    private static final int CLICKED_NOTHING = -1;

    /** What {@link #drawGrid} returns when the space between or after slots was clicked. */
    private static final int CLICKED_SPACE = -2;

    /**
     * Draw a grid of items, scrolling, and say what was clicked.
     *
     * @param items The items, in order.
     * @param inventory The inventory, for counts.
     * @param counts Whether to show counts.
     * @param creative Whether this is the creative grid, for probes.
     * @param frame The frame.
     * @return The clicked item's index times two, plus one for a right-click; or {@link
     *     #CLICKED_NOTHING} or {@link #CLICKED_SPACE}.
     */
    private int drawGrid(
            @NonNull List<String> items,
            @NonNull ClientInventory inventory,
            boolean counts,
            boolean creative,
            @NonNull UiFrame frame) {
        final float size = IkGui.getFontSize() * SLOT_PER_FONT;
        final float step = size + GAP;
        final Vector2f content = IkGui.getCursorScreenPos();
        final float width = IkGui.getContentRegionAvailableX();
        final float viewHeight = IkGui.getContentRegionAvailableY();
        final int columns = Math.max(1, (int) ((width - 2 * INSET + GAP) / step));
        final int rows = (items.size() + columns - 1) / columns;
        // Room for every row, so the child window scrolls; only the rows in view are drawn
        IkGui.dummy(width, Math.max(rows * step + 2 * INSET, 1));
        final float scroll = IkGui.getScrollY();
        final DrawList draw = IkGui.getWindowDrawList();
        // The section's panel stays put while its slots scroll
        final float top = content.y + scroll;
        ItemSlots.section(draw, content.x, top, content.x + width, top + viewHeight);
        // Slots centered across the panel, empty ones filling the rest of the view
        final float originX = content.x + (width - (columns * step - GAP)) / 2;
        final float originY = content.y + INSET;
        final int firstRow = Math.max(0, (int) ((scroll - INSET) / step));
        final int lastRow = (int) ((scroll + viewHeight) / step);
        final Vector2f mouse = IkGui.getMousePos();
        final boolean windowHovered = IkGui.isWindowHovered();
        int clicked = CLICKED_NOTHING;
        for (int row = firstRow; row <= lastRow; ++row) {
            for (int column = 0; column < columns; ++column) {
                final int index = row * columns + column;
                final float x = originX + column * step;
                final float y = originY + row * step;
                if (index >= items.size()) {
                    if (y + size <= top + viewHeight - INSET) {
                        ItemSlots.draw(draw, x, y, size, Hotbars.EMPTY, -1, ItemSlots.FRAME);
                    }
                    continue;
                }
                final boolean over =
                        windowHovered
                                && mouse.x >= x
                                && mouse.x < x + size
                                && mouse.y >= y
                                && mouse.y < y + size;
                final String item = items.get(index);
                if (creative == probeCreative && item.equals(probe)) {
                    final Vector2f window = IkGui.getMainViewport().position;
                    probed.set(x + size / 2 - window.x, y + size / 2 - window.y);
                }
                ItemSlots.draw(
                        draw,
                        x,
                        y,
                        size,
                        item,
                        counts ? inventory.count(item) : -1,
                        over ? ItemSlots.HOVERED : ItemSlots.FRAME);
                if (over) {
                    hovered = item;
                    IkGui.setTooltip(
                            ItemSearch.displayName(item)
                                    + (counts ? " x" + CountText.exact(inventory.count(item)) : "")
                                    + "\n"
                                    + item);
                    if (IkGui.isMouseClicked(MouseButton.LEFT)) {
                        clicked = index * 2;
                    } else if (IkGui.isMouseClicked(MouseButton.RIGHT)) {
                        clicked = index * 2 + 1;
                    }
                }
            }
        }
        if (clicked == CLICKED_NOTHING
                && windowHovered
                && (IkGui.isMouseClicked(MouseButton.LEFT)
                        || IkGui.isMouseClicked(MouseButton.RIGHT))) {
            clicked = CLICKED_SPACE;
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
            final boolean over =
                    windowHovered
                            && mouse.x >= x
                            && mouse.x < x + size
                            && mouse.y >= y
                            && mouse.y < y + size;
            final String item = inventory.shownItem(i);
            ItemSlots.draw(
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
                IkGui.setTooltip(ItemSearch.displayName(item));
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
        final float size = IkGui.getFontSize() * SLOT_PER_FONT;
        final Vector2f mouse = IkGui.getMousePos();
        ItemSlots.draw(
                IkGui.getForegroundDrawList(),
                mouse.x - size / 2,
                mouse.y - size / 2,
                size,
                onCursor.item(),
                onCursor.count(),
                ItemSlots.SELECTED);
    }
}
