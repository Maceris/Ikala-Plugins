package com.ikalagaming.factory.gui;

import com.ikalagaming.content.kvt.KvtFiles;
import com.ikalagaming.content.kvt.Node;
import com.ikalagaming.content.kvt.NodeType;

import lombok.Getter;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The player's choices on the inventory screen, kept on their computer across games: the sort,
 * grouping, whether recently acquired items show, saved searches, pinned lists, and the last amount
 * typed for each item. Main thread only.
 */
@Slf4j
public final class InventorySettings {

    /** The file's name in the settings folder. */
    public static final String FILE = "inventory.kvt";

    /** The format version key. */
    static final String KEY_VERSION = "version";

    /** The sort order key. */
    static final String KEY_ORDER = "order";

    /** The descending key. */
    static final String KEY_DESCENDING = "descending";

    /** The grouping key. */
    static final String KEY_GROUPING = "grouping";

    /** The recently acquired key. */
    static final String KEY_RECENT = "recent";

    /** Saved searches' names. */
    static final String KEY_SEARCH_NAMES = "searchNames";

    /** Saved searches' text. */
    static final String KEY_SEARCH_TEXTS = "searchTexts";

    /** Pinned lists. */
    static final String KEY_LISTS = "lists";

    /** A pinned list's name. */
    static final String KEY_NAME = "name";

    /** A pinned list's items. */
    static final String KEY_ITEMS = "items";

    /** Items with a remembered amount. */
    static final String KEY_AMOUNT_ITEMS = "amountItems";

    /** The remembered amounts, as typed. */
    static final String KEY_AMOUNTS = "amounts";

    /** The format's version. */
    static final int VERSION = 1;

    /** The most amounts remembered; the oldest go first. */
    static final int MAX_AMOUNTS = 500;

    /** Where they are kept, or null to keep them in memory. */
    private final Path file;

    /**
     * What the grids sort by.
     *
     * @param order The order.
     * @return The order.
     */
    @Getter @NonNull private InventorySort.Order order = InventorySort.Order.NAME;

    /**
     * Whether the sort goes from most to least.
     *
     * @param descending True for descending.
     * @return True for descending.
     */
    @Getter private boolean descending;

    /**
     * What the grids group by.
     *
     * @param grouping The grouping.
     * @return The grouping.
     */
    @Getter @NonNull private InventorySort.Grouping grouping = InventorySort.Grouping.NONE;

    /**
     * Whether the recently acquired bar shows.
     *
     * @param showRecent True to show it.
     * @return True if it shows.
     */
    @Getter private boolean showRecent = true;

    /**
     * Goes up by one on every change, so views know when to sort again.
     *
     * @return The version.
     */
    @Getter private long version;

    /** Saved searches by name, in the order saved. */
    private final Map<String, String> searches = new LinkedHashMap<>();

    /** Pinned lists by name, in the order made. */
    private final Map<String, Set<String>> lists = new LinkedHashMap<>();

    /** The last amount typed for each item, oldest first. */
    private final LinkedHashMap<String, String> amounts = new LinkedHashMap<>();

    /**
     * Settings kept in a file.
     *
     * @param file The file, or null to keep them in memory only.
     */
    public InventorySettings(Path file) {
        this.file = file;
    }

    /**
     * Read the settings from their file, if it exists. Broken parts are left at their defaults.
     *
     * @param file The file, or null for defaults kept in memory.
     * @return The settings.
     */
    public static InventorySettings load(Path file) {
        final InventorySettings settings = new InventorySettings(file);
        if (file == null) {
            return settings;
        }
        KvtFiles.tryRead(file).ifPresent(settings::read);
        return settings;
    }

    /**
     * Fill in from a saved tree.
     *
     * @param node The tree.
     */
    void read(@NonNull Node node) {
        try {
            if (node.hasChild(KEY_ORDER)) {
                order = InventorySort.Order.valueOf(node.get(KEY_ORDER));
            }
            if (node.hasChild(KEY_GROUPING)) {
                grouping = InventorySort.Grouping.valueOf(node.get(KEY_GROUPING));
            }
        } catch (IllegalArgumentException e) {
            log.warn("Unknown inventory sort in {}", file);
        }
        if (node.hasChild(KEY_DESCENDING)) {
            descending = node.get(KEY_DESCENDING);
        }
        if (node.hasChild(KEY_RECENT)) {
            showRecent = node.get(KEY_RECENT);
        }
        pairs(node, KEY_SEARCH_NAMES, KEY_SEARCH_TEXTS, searches::put);
        pairs(node, KEY_AMOUNT_ITEMS, KEY_AMOUNTS, amounts::put);
        if (node.hasChild(KEY_LISTS)) {
            final List<Node> saved = node.get(KEY_LISTS);
            for (Node list : saved) {
                if (list.hasChild(KEY_NAME) && list.hasChild(KEY_ITEMS)) {
                    final List<String> items = list.get(KEY_ITEMS);
                    lists.put(list.get(KEY_NAME), new LinkedHashSet<>(items));
                }
            }
        }
    }

    /**
     * Read two lists of strings saved side by side.
     *
     * @param node The tree.
     * @param keysKey The first list's key.
     * @param valuesKey The second list's key.
     * @param into Takes each pair.
     */
    private static void pairs(
            @NonNull Node node,
            @NonNull String keysKey,
            @NonNull String valuesKey,
            @NonNull java.util.function.BiConsumer<String, String> into) {
        if (!node.hasChild(keysKey) || !node.hasChild(valuesKey)) {
            return;
        }
        final List<String> keys = node.get(keysKey);
        final List<String> values = node.get(valuesKey);
        for (int i = 0; i < Math.min(keys.size(), values.size()); ++i) {
            into.accept(keys.get(i), values.get(i));
        }
    }

    /**
     * The settings as a tree.
     *
     * @return The tree.
     */
    Node write() {
        final Node node = new Node();
        node.add(KEY_VERSION, VERSION);
        node.add(KEY_ORDER, order.name());
        node.add(KEY_DESCENDING, NodeType.BOOLEAN, descending);
        node.add(KEY_GROUPING, grouping.name());
        node.add(KEY_RECENT, NodeType.BOOLEAN, showRecent);
        node.add(KEY_SEARCH_NAMES, NodeType.STRING_ARRAY, List.copyOf(searches.keySet()));
        node.add(KEY_SEARCH_TEXTS, NodeType.STRING_ARRAY, List.copyOf(searches.values()));
        node.add(KEY_AMOUNT_ITEMS, NodeType.STRING_ARRAY, List.copyOf(amounts.keySet()));
        node.add(KEY_AMOUNTS, NodeType.STRING_ARRAY, List.copyOf(amounts.values()));
        final List<Node> saved = new ArrayList<>();
        lists.forEach(
                (name, items) -> {
                    final Node list = new Node();
                    list.add(KEY_NAME, name);
                    list.add(KEY_ITEMS, NodeType.STRING_ARRAY, List.copyOf(items));
                    saved.add(list);
                });
        node.add(KEY_LISTS, NodeType.NODE_ARRAY, saved);
        return node;
    }

    /** Write the settings to their file, if they have one. */
    public void save() {
        if (file == null) {
            return;
        }
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            KvtFiles.write(write(), file);
        } catch (IOException e) {
            log.warn("Could not save the inventory settings to {}", file, e);
        }
    }

    /**
     * Sort the grids by something else.
     *
     * @param order The order.
     */
    public void setOrder(@NonNull InventorySort.Order order) {
        this.order = order;
        ++version;
    }

    /**
     * Sort from most to least, or least to most.
     *
     * @param descending True for most to least.
     */
    public void setDescending(boolean descending) {
        this.descending = descending;
        ++version;
    }

    /**
     * Group the grids by something else.
     *
     * @param grouping The grouping.
     */
    public void setGrouping(@NonNull InventorySort.Grouping grouping) {
        this.grouping = grouping;
        ++version;
    }

    /**
     * Show or hide the recently acquired bar.
     *
     * @param showRecent True to show it.
     */
    public void setShowRecent(boolean showRecent) {
        this.showRecent = showRecent;
        ++version;
    }

    /**
     * Saved searches by name.
     *
     * @return A copy, in the order saved.
     */
    public Map<String, String> searches() {
        return new LinkedHashMap<>(searches);
    }

    /**
     * Save a search, or replace one with the same name.
     *
     * @param name The name.
     * @param text The search.
     */
    public void saveSearch(@NonNull String name, @NonNull String text) {
        searches.put(name, text);
        ++version;
    }

    /**
     * Forget a saved search.
     *
     * @param name Its name.
     */
    public void removeSearch(@NonNull String name) {
        searches.remove(name);
        ++version;
    }

    /**
     * Pinned lists by name.
     *
     * @return Copies, in the order made.
     */
    public Map<String, Set<String>> lists() {
        final Map<String, Set<String>> copy = new LinkedHashMap<>();
        lists.forEach((name, items) -> copy.put(name, new LinkedHashSet<>(items)));
        return copy;
    }

    /**
     * Make an empty pinned list, if there isn't one by that name.
     *
     * @param name The name.
     */
    public void addList(@NonNull String name) {
        lists.putIfAbsent(name, new LinkedHashSet<>());
        ++version;
    }

    /**
     * Forget a pinned list.
     *
     * @param name Its name.
     */
    public void removeList(@NonNull String name) {
        lists.remove(name);
        ++version;
    }

    /**
     * Whether a pinned list holds an item.
     *
     * @param name The list.
     * @param item The item.
     * @return True if it does.
     */
    public boolean listHas(@NonNull String name, @NonNull String item) {
        final Set<String> list = lists.get(name);
        return list != null && list.contains(item);
    }

    /**
     * Put an item on a pinned list or take it off.
     *
     * @param name The list; nothing happens if there is none.
     * @param item The item.
     * @param on True to put it on.
     */
    public void setListed(@NonNull String name, @NonNull String item, boolean on) {
        final Set<String> list = lists.get(name);
        if (list == null) {
            return;
        }
        if (on) {
            list.add(item);
        } else {
            list.remove(item);
        }
        ++version;
    }

    /**
     * The last amount typed for an item.
     *
     * @param item The item.
     * @return The amount as typed, or empty.
     */
    public String amount(@NonNull String item) {
        return amounts.getOrDefault(item, "");
    }

    /**
     * Remember the amount typed for an item, forgetting the oldest past {@link #MAX_AMOUNTS}.
     *
     * @param item The item.
     * @param text The amount as typed.
     */
    public void rememberAmount(@NonNull String item, @NonNull String text) {
        amounts.remove(item);
        amounts.put(item, text);
        while (amounts.size() > MAX_AMOUNTS) {
            amounts.remove(amounts.keySet().iterator().next());
        }
    }

    /**
     * How many amounts are remembered, for tests.
     *
     * @return The count.
     */
    int amountCount() {
        return amounts.size();
    }
}
