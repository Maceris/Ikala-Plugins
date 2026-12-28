package com.ikalagaming.factory.registry;

import com.ikalagaming.content.MaterialRegistry;
import com.ikalagaming.content.Registry;
import com.ikalagaming.content.RegistryConstants;
import com.ikalagaming.content.TagRegistry;
import com.ikalagaming.factory.FactoryStrings;

import lombok.AccessLevel;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.List;

/**
 * A registry of namespaced things that have tags and may have a material, which must be registered
 * before them.
 *
 * @param <T> The type of definition.
 */
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
abstract class TaggedRegistry<T> extends Registry<T> {

    /** The tags. */
    protected final TagRegistry tagRegistry;

    /** The materials. */
    protected final MaterialRegistry materialRegistry;

    /** The key of the message for a malformed fully qualified name. */
    private final String nameInvalid;

    /** The key of the message for a name already in use. */
    private final String alreadyDefined;

    /** The key of the message for something registered. */
    private final String registered;

    /**
     * The parts of a definition that are checked.
     *
     * @param modName The mod it is from.
     * @param resourceName Its name in the mod.
     * @param material Its material's name, or null.
     * @param tags Its tags' names.
     */
    protected record Parts(
            @NonNull String modName,
            @NonNull String resourceName,
            String material,
            @NonNull List<String> tags) {}

    /**
     * The parts of a definition to check.
     *
     * @param definition The definition.
     * @return Its parts.
     */
    protected abstract Parts partsOf(@NonNull T definition);

    /**
     * Register a definition. The name must be valid and not currently in use, and the definition
     * must also be valid. Things like name formats, and whether tags/materials currently are
     * registered will be taken into account.
     *
     * @param name The {@link RegistryConstants#FULLY_QUALIFIED_NAME_FORMAT fully qualified} name.
     * @param definition The definition.
     * @return Whether we successfully registered it.
     */
    public boolean register(@NonNull String name, @NonNull T definition) {
        final String problem = problem(name, partsOf(definition));
        if (problem != null) {
            log.warn(problem);
            return false;
        }
        definitions.put(name, definition);
        log.debug(FactoryStrings.format(registered, name));
        return true;
    }

    /**
     * What keeps a definition from being registered.
     *
     * @param name The name to register it under.
     * @param parts Its parts.
     * @return The problem, or null if there is none.
     */
    private String problem(String name, Parts parts) {
        if (!name.matches(RegistryConstants.FULLY_QUALIFIED_NAME_FORMAT)) {
            return FactoryStrings.format(nameInvalid, name);
        }
        if (definitions.containsKey(name)) {
            return FactoryStrings.format(alreadyDefined, name);
        }
        if (!parts.modName().matches(RegistryConstants.MOD_NAME_FORMAT)) {
            return FactoryStrings.format("MOD_NAME_INVALID", parts.modName());
        }
        if (!parts.resourceName().matches(RegistryConstants.RESOURCE_NAME_FORMAT)) {
            return FactoryStrings.format("RESOURCE_NAME_INVALID", parts.resourceName());
        }
        if (parts.material() != null && !materialRegistry.containsKey(parts.material())) {
            return FactoryStrings.format("MAT_MISSING", parts.material());
        }
        for (String tag : parts.tags()) {
            if (!tagRegistry.containsKey(tag)) {
                return FactoryStrings.format("TAG_MISSING", tag);
            }
        }
        if (!name.equals(RegistryConstants.combineName(parts.modName(), parts.resourceName()))) {
            return FactoryStrings.format("DEFINITION_MISMATCHED_NAME", name);
        }
        return null;
    }
}
