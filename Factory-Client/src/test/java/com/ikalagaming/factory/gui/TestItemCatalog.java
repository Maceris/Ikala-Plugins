package com.ikalagaming.factory.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.item.ItemDefinition;
import com.ikalagaming.factory.registry.Registries;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

/** Tests for what the inventory screen knows about items. */
class TestItemCatalog {

    /** Tags come from the item, its material, and every parent of those. */
    @Test
    void testTags() {
        final Registries registries = new Registries();
        registries.getTagRegistry().addTag("flammable");
        registries.getTagRegistry().addTag("wood", "flammable");
        registries.getTagRegistry().addTag("solid");
        registries.getMaterialRegistry().addMaterial("oak", List.of("wood"));
        registries
                .getItemRegistry()
                .register(
                        "test:oak_planks",
                        new ItemDefinition("test", "oak_planks", "oak", List.of("solid")));
        final ItemCatalog catalog = ItemCatalog.of(registries);
        final ItemInfo planks = catalog.info("test:oak_planks");
        assertEquals("Oak Planks", planks.name());
        assertEquals("test", planks.mod());
        assertEquals("oak", planks.material());
        assertEquals(Set.of("solid", "wood", "flammable"), planks.tags());
        assertTrue(planks.tooltip().contains("Material: oak"));
        assertEquals(Set.of("oak"), catalog.materials());
        assertEquals(List.of("test:oak_planks"), catalog.keys());
    }

    /** Items nobody defines still have a name. */
    @Test
    void testUnknown() {
        final ItemInfo gone = new ItemCatalog(List.of()).info("gone:old_widget");
        assertEquals("Old Widget", gone.name());
        assertEquals("gone", gone.mod());
        assertEquals(Set.of(), gone.tags());
    }
}
