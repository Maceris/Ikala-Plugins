package com.ikalagaming.factory.registry;

import com.ikalagaming.content.MaterialRegistry;
import com.ikalagaming.content.Tag;
import com.ikalagaming.content.TagRegistry;
import com.ikalagaming.factory.world.BlockDefinition;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;

/** Stores the definitions of blocks. */
public class BlockRegistry extends TaggedRegistry<BlockDefinition> {

    /**
     * An empty registry.
     *
     * @param tagRegistry The tags blocks may have.
     * @param materialRegistry The materials blocks may be of.
     */
    public BlockRegistry(
            @NonNull TagRegistry tagRegistry, @NonNull MaterialRegistry materialRegistry) {
        super(
                tagRegistry,
                materialRegistry,
                "FULL_BLOCK_NAME_INVALID",
                "BLOCK_ALREADY_DEFINED",
                "BLOCK_REGISTERED");
    }

    @Override
    protected Parts partsOf(@NonNull BlockDefinition definition) {
        return new Parts(
                definition.modName(),
                definition.blockName(),
                definition.material(),
                definition.tags());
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
}
