package com.ikalagaming.factory.registry;

import com.ikalagaming.content.MaterialRegistry;
import com.ikalagaming.content.Registry;
import com.ikalagaming.content.RegistryConstants;
import com.ikalagaming.content.Tag;
import com.ikalagaming.content.TagRegistry;
import com.ikalagaming.factory.FactoryStrings;
import com.ikalagaming.factory.world.BlockDefinition;
import com.ikalagaming.util.SafeResourceLoader;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.List;

@Slf4j
@RequiredArgsConstructor
public class BlockRegistry extends Registry<BlockDefinition> {

    private final TagRegistry tagRegistry;
    private final MaterialRegistry materialRegistry;

    /**
     * Register a block. The name must be valid and not currently in use, and the definition must
     * also be valid. Things like name formats, and whether tags/materials currently are registered
     * will be taken into account.
     *
     * @param name The {@link RegistryConstants#FULLY_QUALIFIED_NAME_FORMAT fully qualified} name of
     *     the block.
     * @param definition The definition of the block.
     * @return Whether we successfully registered the block.
     */
    public boolean register(@NonNull String name, @NonNull BlockDefinition definition) {
        if (!name.matches(RegistryConstants.FULLY_QUALIFIED_NAME_FORMAT)) {
            log.warn(
                    SafeResourceLoader.getStringFormatted(
                            "FULL_BLOCK_NAME_INVALID", FactoryStrings.bundle(), name));
            return false;
        }
        if (definitions.containsKey(name)) {
            log.warn(
                    SafeResourceLoader.getStringFormatted(
                            "BLOCK_ALREADY_DEFINED", FactoryStrings.bundle(), name));
            return false;
        }

        if (!validate(definition)) {
            return false;
        }

        if (!name.equals(
                RegistryConstants.combineName(definition.modName(), definition.blockName()))) {
            log.warn(
                    SafeResourceLoader.getStringFormatted(
                            "DEFINITION_MISMATCHED_NAME", FactoryStrings.bundle(), name));
            return false;
        }

        definitions.put(name, definition);
        log.debug(
                SafeResourceLoader.getStringFormatted(
                        "BLOCK_REGISTERED", FactoryStrings.bundle(), name));
        return true;
    }

    /**
     * Checks whether a block has a tag, counting its own tags, its material's tags, and the parents
     * of all of those. So a block tagged {@code frozen} has {@code cold}, and a block made of wood
     * has {@code flammable}.
     *
     * @param definition The block definition.
     * @param tag The name of the tag we are looking for.
     * @return True if the block has the tag or a descendant of it, false otherwise.
     */
    public boolean blockHasTag(@NonNull BlockDefinition definition, @NonNull String tag) {
        List<Tag> ownTags = new ArrayList<>(definition.tags().size());
        for (String name : definition.tags()) {
            tagRegistry.find(name).ifPresent(ownTags::add);
        }
        if (Tag.containsTag(tag, ownTags)) {
            return true;
        }
        String material = definition.material();
        if (material == null) {
            return false;
        }
        return materialRegistry
                .find(material)
                .map(found -> MaterialRegistry.materialHasTag(found, tag))
                .orElse(false);
    }

    /**
     * Checks whether a registered block has a tag, counting its own tags, its material's tags, and
     * the parents of all of those.
     *
     * @param blockName The fully qualified name of the block.
     * @param tag The name of the tag we are looking for.
     * @return True if the block exists and has the tag, false otherwise.
     * @see #blockHasTag(BlockDefinition, String)
     */
    public boolean blockHasTag(@NonNull String blockName, @NonNull String tag) {
        return find(blockName).map(definition -> blockHasTag(definition, tag)).orElse(false);
    }

    /**
     * Validates if the definition is valid. Logs warnings if it is not.
     *
     * @param value The definition to check.
     * @return True if it is valid, false if it is not.
     */
    private boolean validate(@NonNull BlockDefinition value) {
        if (!value.modName().matches(RegistryConstants.MOD_NAME_FORMAT)) {
            log.warn(
                    SafeResourceLoader.getStringFormatted(
                            "MOD_NAME_INVALID", FactoryStrings.bundle(), value.modName()));
            return false;
        }
        if (!value.blockName().matches(RegistryConstants.RESOURCE_NAME_FORMAT)) {
            log.warn(
                    SafeResourceLoader.getStringFormatted(
                            "RESOURCE_NAME_INVALID", FactoryStrings.bundle(), value.blockName()));
            return false;
        }
        if (value.material() != null && !materialRegistry.containsKey(value.material())) {
            log.warn(
                    SafeResourceLoader.getStringFormatted(
                            "MAT_MISSING", FactoryStrings.bundle(), value.material()));
            return false;
        }
        for (String tag : value.tags()) {
            if (!tagRegistry.containsKey(tag)) {
                log.warn(
                        SafeResourceLoader.getStringFormatted(
                                "TAG_MISSING", FactoryStrings.bundle(), tag));
                return false;
            }
        }

        return true;
    }
}
