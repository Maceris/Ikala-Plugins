package com.ikalagaming.content;

import lombok.NonNull;

import java.util.*;

/**
 * The substance an object is primarily made of. These serve as groups of tags that can be applied
 * to all objects that share the material, and also as a name for the material.
 *
 * <p>Materials can also extend from a parent, automatically including all the tags of the parent.
 * When a child includes a more specific tag than the parent, only the most specific tag will be
 * preserved. Properties and products are inherited too, and a child's own replace its parent's of
 * the same name.
 *
 * @author Ches Burks
 * @param name The name of the material.
 * @param tags The tags that apply to this material.
 * @param parent The parent material, null if this is a root material.
 * @param properties Numbers that rules compare against, by name, like {@code ignite_point}, sorted
 *     by name. What they mean is up to the rules.
 * @param products What it turns into, by what happened to it, like {@code burnt}, sorted by name.
 *     What they name is up to the game.
 */
public record Material(
        @NonNull String name,
        @NonNull List<Tag> tags,
        Material parent,
        @NonNull SortedMap<String, Double> properties,
        @NonNull SortedMap<String, String> products) {

    /**
     * Create a new material record. This won't automatically de-deduplicate tags, or add anything
     * from the parent.
     *
     * @param name The name of the material.
     * @param tags The tags that apply to this material. The material keeps its own modifiable copy,
     *     so later changes to the given list don't change the material.
     * @param parent The parent material, null if this is a root material.
     * @param properties Its properties by name, which are copied.
     * @param products What it turns into by what happened, which is copied.
     * @see #deduplicateTags()
     */
    public Material(
            @NonNull String name,
            @NonNull List<Tag> tags,
            Material parent,
            @NonNull SortedMap<String, Double> properties,
            @NonNull SortedMap<String, String> products) {
        this.name = name;
        this.tags = new ArrayList<>(tags);
        this.parent = parent;
        this.properties = Collections.unmodifiableSortedMap(new TreeMap<>(properties));
        this.products = Collections.unmodifiableSortedMap(new TreeMap<>(products));
    }

    /**
     * Create a new material record without properties or products. This won't automatically
     * de-deduplicate tags.
     *
     * @param name The name of the material.
     * @param tags The tags that apply to this material. The material keeps its own modifiable copy,
     *     so later changes to the given list don't change the material.
     * @param parent The parent material, null if this is a root material.
     * @see #deduplicateTags()
     */
    public Material(@NonNull String name, @NonNull List<Tag> tags, Material parent) {
        this(name, tags, parent, Collections.emptySortedMap(), Collections.emptySortedMap());
    }

    /**
     * Create a new material record without a parent. This won't automatically de-deduplicate tags.
     *
     * @param name The name of the material.
     * @param tags The tags that apply to this material. The material keeps its own modifiable copy,
     *     so later changes to the given list don't change the material.
     * @see #deduplicateTags()
     */
    public Material(@NonNull String name, @NonNull List<Tag> tags) {
        this(name, tags, null);
    }

    /**
     * Create a new material record without any tags or a parent.
     *
     * @param name The name of the material.
     * @param parent The parent material.
     */
    public Material(@NonNull String name, Material parent) {
        this(name, new ArrayList<>(), parent);
    }

    /**
     * Create a new material record without any tags or a parent.
     *
     * @param name The name of the material.
     */
    public Material(@NonNull String name) {
        this(name, new ArrayList<>(), null);
    }

    /**
     * Remove any tags that are on the material which are the parent of another tag on the material.
     * Intended to be used while materials are being loaded, should not need to be called elsewhere.
     */
    public void deduplicateTags() {
        Set<Tag> toRemove = new HashSet<>();
        for (Tag tag : tags) {
            var parent = tag.parent();
            while (parent != null) {
                if (tags.contains(parent)) {
                    toRemove.add(parent);
                }
                parent = parent.parent();
            }
        }
        var deduplicated = tags.stream().distinct().filter(tag -> !toRemove.contains(tag)).toList();
        tags.clear();
        tags.addAll(deduplicated);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || this.getClass() != o.getClass()) {
            return false;
        }

        Material other = (Material) o;
        return name.equals(other.name());
    }

    @Override
    public int hashCode() {
        return Objects.hash(name);
    }

    @Override
    public String toString() {
        var result = new StringBuilder("Material[name=");

        result.append(name);
        result.append(", tags=");
        result.append(tags);
        if (parent != null) {
            result.append(", parent=");
            result.append(parent.name());
        }
        result.append(']');

        return result.toString();
    }
}
