package com.ikalagaming.factory.registry;

import com.ikalagaming.factory.FactoryStrings;
import com.ikalagaming.factory.world.Tag;
import com.ikalagaming.util.SafeResourceLoader;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.util.*;

@Slf4j
public class TagRegistry extends Registry<Tag> {

    /**
     * Add a tag to the list of tags. If the tag already exists, this will fail.
     *
     * @param tag The name of the tag.
     * @return Whether we successfully added the tag.
     */
    public boolean addTag(@NonNull String tag) {
        return this.addTag(tag, null);
    }

    /**
     * Add a tag to the list of tags. If the tag already exists, or the parent does not, this will
     * fail.
     *
     * @param tag The name of the tag.
     * @param parentName The name of the parent tag, or null if there is no parent tag.
     * @return Whether we successfully added the tag.
     */
    public boolean addTag(@NonNull String tag, String parentName) {
        if (containsKey(tag)) {
            log.warn(
                    SafeResourceLoader.getStringFormatted(
                            "TAG_DUPLICATE", FactoryStrings.bundle(), tag));
            return false;
        }
        if (parentName != null && !containsKey(parentName)) {
            log.warn(
                    SafeResourceLoader.getStringFormatted(
                            "TAG_MISSING_PARENT", FactoryStrings.bundle(), tag, parentName));
            return false;
        }

        Tag parent = null;

        if (parentName != null) {
            parent = findTag(parentName).orElse(null);
        }

        definitions.put(tag, new Tag(tag, parent));

        return true;
    }

    /**
     * Declare a tag, as a plugin's tag file does: tags are a shared vocabulary, so a tag that
     * exists stays as it is. A missing parent is declared too, at the top.
     *
     * @param tag The name of the tag.
     * @param parentName The tag it is nested under, or null to say nothing about its parent.
     * @return Whether the tag is new.
     */
    public boolean declareTag(@NonNull String tag, String parentName) {
        if (containsKey(tag)) {
            final Tag existing = definitions.get(tag);
            if (parentName != null
                    && (existing.parent() == null
                            || !parentName.equals(existing.parent().name()))) {
                log.warn(
                        SafeResourceLoader.getStringFormatted(
                                "TAG_PARENT_CONFLICT",
                                FactoryStrings.bundle(),
                                tag,
                                existing.parent() == null ? "nothing" : existing.parent().name(),
                                parentName));
            }
            return false;
        }
        if (parentName != null && !containsKey(parentName)) {
            declareTag(parentName, null);
        }
        return addTag(tag, parentName);
    }

    /**
     * Look through the list of tags and search for one with the given name.
     *
     * @param tagName The name of the tag to look for.
     * @return The tag with the given name.
     * @throws NullPointerException If the tag name is null.
     */
    public Optional<Tag> findTag(@NonNull String tagName) {
        if (containsKey(tagName)) {
            return Optional.of(definitions.get(tagName));
        }
        log.error(SafeResourceLoader.getString("TAG_MISSING", FactoryStrings.bundle()), tagName);
        return Optional.empty();
    }
}
