package com.ikalagaming.content;

import com.ikalagaming.util.SafeResourceLoader;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;

/** The materials things are made of, each with what it inherits from its parent. */
@Slf4j
@RequiredArgsConstructor
public class MaterialRegistry extends Registry<Material> {

    /**
     * Checks if the material has the given tag.
     *
     * @param material The material we are checking.
     * @param tag The name of the tag we are looking for.
     * @return True if the material has the tag, false if it does not or either tag or material
     *     don't exist.
     */
    public static boolean materialHasTag(@NonNull Material material, @NonNull String tag) {
        return Tag.containsTag(tag, material.tags());
    }

    private final TagRegistry tagRegistry;

    /**
     * Create a new material record without any tags or parent material.
     *
     * @param name The name of the material.
     * @return Whether we successfully created a material.
     */
    public boolean addMaterial(@NonNull String name) {
        return this.addMaterial(name, null, null);
    }

    /**
     * Create a new material record without any parent material.
     *
     * @param name The name of the material.
     * @param materialTags The names of all the tags that apply to this material. If any of these do
     *     not already exist, creating the material will fail.
     * @return Whether we successfully created a material.
     */
    public boolean addMaterial(@NonNull String name, @NonNull List<String> materialTags) {
        return this.addMaterial(name, materialTags, null);
    }

    /**
     * Create a new material record.
     *
     * @param name The name of the material.
     * @param materialTags The names of all the tags that apply to this material. If any of these do
     *     not already exist, creating the material will fail.
     * @param parentName The name of the parent material, which must already exist if not null.
     * @return Whether we successfully created a material.
     */
    public boolean addMaterial(@NonNull String name, List<String> materialTags, String parentName) {
        return addMaterial(name, materialTags, parentName, Map.of(), Map.of());
    }

    /**
     * Create a new material record, which has its parent's tags, properties and products too.
     *
     * @param name The name of the material.
     * @param materialTags The names of all the tags that apply to this material. If any of these do
     *     not already exist, creating the material will fail.
     * @param parentName The name of the parent material, which must already exist if not null.
     * @param properties Its own properties by name, in place of any its parent has.
     * @param products What it turns into by what happened, in place of any its parent has.
     * @return Whether we successfully created a material.
     */
    public boolean addMaterial(
            @NonNull String name,
            List<String> materialTags,
            String parentName,
            @NonNull Map<String, Double> properties,
            @NonNull Map<String, String> products) {
        if (containsKey(name)) {
            log.warn(
                    SafeResourceLoader.getStringFormatted(
                            "MAT_DUPLICATE", ContentStrings.bundle(), name));
            return false;
        }
        if (parentName != null && !containsKey(parentName)) {
            log.warn(
                    SafeResourceLoader.getStringFormatted(
                            "MAT_MISSING_PARENT", ContentStrings.bundle(), name, parentName));
            return false;
        }

        Material parent = null;
        if (parentName != null) {
            parent = findMaterial(parentName).orElse(null);
        }

        final SortedMap<String, Double> allProperties = new TreeMap<>();
        final SortedMap<String, String> allProducts = new TreeMap<>();
        final List<Tag> tags = new ArrayList<>();
        if (parent != null) {
            tags.addAll(parent.tags());
            allProperties.putAll(parent.properties());
            allProducts.putAll(parent.products());
        }
        allProperties.putAll(properties);
        allProducts.putAll(products);
        var result = new Material(name, tags, parent, allProperties, allProducts);

        if (materialTags != null) {
            for (String tagName : materialTags) {
                Optional<Tag> maybeTag = tagRegistry.findTag(tagName);
                if (maybeTag.isEmpty()) {
                    log.warn(
                            SafeResourceLoader.getStringFormatted(
                                    "TAG_MISSING", ContentStrings.bundle(), tagName));
                    return false;
                }

                result.tags().add(maybeTag.get());
            }
        }
        result.deduplicateTags();

        definitions.put(name, result);

        return true;
    }

    /**
     * Create a new material record without any tags.
     *
     * @param name The name of the material.
     * @param parentName The name of the parent material, which must already exist if not null.
     * @return Whether we successfully created a material.
     */
    public boolean addMaterial(@NonNull String name, @NonNull String parentName) {
        return this.addMaterial(name, null, parentName);
    }

    /**
     * Look through the list of materials and search for one with the given name.
     *
     * @param materialName The name of the material to look for.
     * @return The tag with the given name.
     * @throws NullPointerException If the material name is null.
     */
    public Optional<Material> findMaterial(@NonNull String materialName) {
        if (definitions.containsKey(materialName)) {
            return Optional.of(definitions.get(materialName));
        }
        log.error(
                SafeResourceLoader.getString("MAT_MISSING", ContentStrings.bundle()), materialName);
        return Optional.empty();
    }

    /**
     * Checks if the material has the given tag.
     *
     * @param materialName The material name we are checking against.
     * @param tag The name of the tag we are looking for.
     * @return True if the material has the tag, false if it does not or either tag or material
     *     don't exist.
     */
    public boolean materialHasTag(@NonNull String materialName, @NonNull String tag) {
        if (!tagRegistry.containsKey(tag) || !definitions.containsKey(materialName)) {
            return false;
        }

        return materialHasTag(definitions.get(materialName), tag);
    }
}
