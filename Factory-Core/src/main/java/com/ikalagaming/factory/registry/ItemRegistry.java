package com.ikalagaming.factory.registry;

import com.ikalagaming.content.MaterialRegistry;
import com.ikalagaming.content.TagRegistry;
import com.ikalagaming.factory.item.ItemDefinition;

import lombok.NonNull;

/** Stores the definitions of items. */
public class ItemRegistry extends TaggedRegistry<ItemDefinition> {

    /**
     * An empty registry.
     *
     * @param tagRegistry The tags items may have.
     * @param materialRegistry The materials items may be of.
     */
    public ItemRegistry(
            @NonNull TagRegistry tagRegistry, @NonNull MaterialRegistry materialRegistry) {
        super(
                tagRegistry,
                materialRegistry,
                "FULL_ITEM_NAME_INVALID",
                "ITEM_ALREADY_DEFINED",
                "ITEM_REGISTERED");
    }

    @Override
    protected Parts partsOf(@NonNull ItemDefinition definition) {
        return new Parts(
                definition.modName(),
                definition.itemName(),
                definition.material(),
                definition.tags());
    }
}
