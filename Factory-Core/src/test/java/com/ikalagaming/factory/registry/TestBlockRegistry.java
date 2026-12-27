package com.ikalagaming.factory.registry;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.content.MaterialRegistry;
import com.ikalagaming.content.Registry;
import com.ikalagaming.content.RegistryConstants;
import com.ikalagaming.content.TagRegistry;
import com.ikalagaming.factory.world.BlockDefinition;

import org.junit.jupiter.api.Test;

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

    /** A block has its own tags, its material's tags, and every parent of those. */
    @Test
    void testBlockHasTag() {
        assertTrue(tagRegistry.addTag("hot"));
        assertTrue(tagRegistry.addTag("burning", "hot"));
        assertTrue(tagRegistry.addTag("solid"));
        assertTrue(tagRegistry.addTag("powder", "solid"));
        assertTrue(tagRegistry.addTag("unrelated"));
        assertTrue(materialRegistry.addMaterial("ash", List.of("powder")));

        var fire = new BlockDefinition(MOD_NAME, "fire", null, List.of("burning"));
        var ashPile = new BlockDefinition(MOD_NAME, "ash_pile", "ash", List.of());
        var log = new BlockDefinition(MOD_NAME, "log", MATERIAL, List.of());
        assertTrue(blockRegistry.register(RegistryConstants.combineName(MOD_NAME, "fire"), fire));
        assertTrue(
                blockRegistry.register(
                        RegistryConstants.combineName(MOD_NAME, "ash_pile"), ashPile));

        // Own tag and its parent
        assertTrue(blockRegistry.blockHasTag(fire, "burning"));
        assertTrue(blockRegistry.blockHasTag(fire, "hot"));
        assertFalse(blockRegistry.blockHasTag(fire, "solid"));

        // Material tag and its parent
        assertTrue(blockRegistry.blockHasTag(ashPile, "powder"));
        assertTrue(blockRegistry.blockHasTag(ashPile, "solid"));
        assertTrue(blockRegistry.blockHasTag(log, TAG));
        assertFalse(blockRegistry.blockHasTag(ashPile, "unrelated"));

        // Unknown tags, materials, and blocks are simply not matched
        assertFalse(blockRegistry.blockHasTag(fire, "not_a_tag"));
        assertFalse(
                blockRegistry.blockHasTag(
                        new BlockDefinition(MOD_NAME, "odd", "not_a_material", List.of()),
                        "solid"));

        // By name
        assertTrue(
                blockRegistry.blockHasTag(RegistryConstants.combineName(MOD_NAME, "fire"), "hot"));
        assertTrue(
                blockRegistry.blockHasTag(
                        RegistryConstants.combineName(MOD_NAME, "ash_pile"), "solid"));
        assertFalse(
                blockRegistry.blockHasTag(
                        RegistryConstants.combineName(MOD_NAME, "missing"), "hot"));
    }
}
