package com.ikalagaming.factory.registry;

import com.ikalagaming.content.MaterialRegistry;
import com.ikalagaming.content.Registry;
import com.ikalagaming.content.TagRegistry;
import com.ikalagaming.content.kvt.NodeType;
import com.ikalagaming.factory.item.ItemDefinition;

import java.util.List;

/**
 * Tests for the item registry.
 *
 * @author Ches Burks
 */
class TestItemRegistry extends RegistryContract<ItemDefinition> {
    /** An attribute every item here has. */
    private static final ItemDefinition.Attribute CHARGE =
            new ItemDefinition.Attribute("charge", NodeType.LONG);

    private ItemRegistry itemRegistry;

    @Override
    protected void createRegistry(TagRegistry tags, MaterialRegistry materials) {
        itemRegistry = new ItemRegistry(tags, materials);
    }

    @Override
    protected ItemDefinition definition(
            String modName, String name, String material, List<String> tags) {
        return new ItemDefinition(modName, name, material, tags, List.of(CHARGE));
    }

    @Override
    protected boolean register(String fullName, ItemDefinition definition) {
        return itemRegistry.register(fullName, definition);
    }

    @Override
    protected Registry<ItemDefinition> registry() {
        return itemRegistry;
    }
}
