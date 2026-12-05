package com.ikalagaming.factory.registry;

import com.ikalagaming.factory.world.BlockDefinition;

import java.util.List;

/**
 * Tests for the block registry.
 *
 * @author Ches Burks
 */
class TestBlockRegistry extends RegistryContract<BlockDefinition> {
    private BlockRegistry blockRegistry;

    @Override
    protected void createRegistry(TagRegistry tags, MaterialRegistry materials) {
        blockRegistry = new BlockRegistry(tags, materials);
    }

    @Override
    protected BlockDefinition definition(
            String modName, String name, String material, List<String> tags) {
        return new BlockDefinition(modName, name, material, tags);
    }

    @Override
    protected boolean register(String fullName, BlockDefinition definition) {
        return blockRegistry.register(fullName, definition);
    }

    @Override
    protected Registry<BlockDefinition> registry() {
        return blockRegistry;
    }
}
