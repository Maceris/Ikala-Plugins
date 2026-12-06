package com.ikalagaming.factory.gui;

import com.ikalagaming.factory.item.ItemDefinition;
import com.ikalagaming.factory.registry.MaterialRegistry;
import com.ikalagaming.factory.registry.Registries;
import com.ikalagaming.factory.registry.TagRegistry;
import com.ikalagaming.factory.world.Material;
import com.ikalagaming.factory.world.Tag;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * Every item's {@link ItemInfo}, made once from the definitions, and the mods, materials and tags
 * they use, for completing searches. Items the definitions don't name, as from a removed mod, get
 * {@link ItemInfo#bare}.
 */
public final class ItemCatalog {

    /** Each item's info by key. */
    private final Map<String, ItemInfo> items;

    /** Every mod with items, lowercase and sorted. */
    private final SortedSet<String> mods = new TreeSet<>();

    /** Every material in use. */
    private final SortedSet<String> materials = new TreeSet<>();

    /** Every tag in use, parents included. */
    private final SortedSet<String> tags = new TreeSet<>();

    /** Infos made for keys the catalog didn't have, so each is made once. */
    private final Map<String, ItemInfo> bare = new HashMap<>();

    /**
     * A catalog of some items.
     *
     * @param infos The items.
     */
    public ItemCatalog(@NonNull Collection<ItemInfo> infos) {
        items = new HashMap<>();
        for (ItemInfo info : infos) {
            items.put(info.key(), info);
            mods.add(info.mod().toLowerCase(Locale.ROOT));
            if (!info.material().isEmpty()) {
                materials.add(info.material().toLowerCase(Locale.ROOT));
            }
            tags.addAll(info.tags());
        }
    }

    /**
     * A catalog of every item the definitions name.
     *
     * @param registries The definitions.
     * @return The catalog.
     */
    public static ItemCatalog of(@NonNull Registries registries) {
        final List<ItemInfo> infos = new ArrayList<>();
        for (String key : registries.getItemRegistry().getNames()) {
            registries
                    .getItemRegistry()
                    .find(key)
                    .ifPresent(
                            definition ->
                                    infos.add(
                                            info(
                                                    key,
                                                    definition,
                                                    registries.getTagRegistry(),
                                                    registries.getMaterialRegistry())));
        }
        return new ItemCatalog(infos);
    }

    /**
     * Make an item's info from its definition.
     *
     * @param key The item's key.
     * @param definition Its definition.
     * @param tagRegistry The tags, for parents.
     * @param materialRegistry The materials, for their tags.
     * @return The info.
     */
    static ItemInfo info(
            @NonNull String key,
            @NonNull ItemDefinition definition,
            @NonNull TagRegistry tagRegistry,
            @NonNull MaterialRegistry materialRegistry) {
        final Set<String> all = new TreeSet<>();
        for (String tag : definition.tags()) {
            addTag(tag, tagRegistry, all);
        }
        final String material = definition.material() == null ? "" : definition.material();
        if (!material.isEmpty() && materialRegistry.containsKey(material)) {
            for (Material at = materialRegistry.find(material).orElse(null);
                    at != null;
                    at = at.parent()) {
                for (Tag tag : at.tags()) {
                    for (Tag up = tag; up != null; up = up.parent()) {
                        all.add(up.name().toLowerCase(Locale.ROOT));
                    }
                }
            }
        }
        final String name = ItemSearch.displayName(key);
        final ItemInfo bare = ItemInfo.bare(key);
        final StringBuilder tooltip = new StringBuilder(key);
        tooltip.append("\nFrom ").append(bare.mod());
        if (!material.isEmpty()) {
            tooltip.append("\nMaterial: ").append(material);
        }
        if (!all.isEmpty()) {
            tooltip.append("\nTags: ").append(String.join(", ", all));
        }
        return new ItemInfo(key, name, bare.mod(), material, Set.copyOf(all), tooltip.toString());
    }

    /**
     * Add a tag and its parents.
     *
     * @param tag The tag's name.
     * @param tagRegistry The tags.
     * @param into Where to add them, lowercase.
     */
    private static void addTag(
            @NonNull String tag, @NonNull TagRegistry tagRegistry, @NonNull Set<String> into) {
        into.add(tag.toLowerCase(Locale.ROOT));
        if (!tagRegistry.containsKey(tag)) {
            return;
        }
        for (Tag up = tagRegistry.find(tag).orElse(null); up != null; up = up.parent()) {
            into.add(up.name().toLowerCase(Locale.ROOT));
        }
    }

    /**
     * An item's info.
     *
     * @param key The item's key.
     * @return Its info, or a bare one for an item the definitions don't name.
     */
    public ItemInfo info(@NonNull String key) {
        final ItemInfo known = items.get(key);
        return known != null ? known : bare.computeIfAbsent(key, ItemInfo::bare);
    }

    /**
     * Every item the catalog was made with.
     *
     * @return Their keys, sorted.
     */
    public List<String> keys() {
        return new ArrayList<>(new TreeSet<>(items.keySet()));
    }

    /**
     * Every mod with items.
     *
     * @return The mods, sorted.
     */
    public SortedSet<String> mods() {
        return mods;
    }

    /**
     * Every material items are made of.
     *
     * @return The materials, sorted.
     */
    public SortedSet<String> materials() {
        return materials;
    }

    /**
     * Every tag items have, parents included.
     *
     * @return The tags, sorted.
     */
    public SortedSet<String> tags() {
        return tags;
    }
}
