package com.ikalagaming.factory.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Tests for the inventory screen's saved choices. */
class TestInventorySettings {

    /** Everything comes back as saved, through a file. */
    @Test
    void testRoundTrip(@TempDir Path folder) {
        final Path file = folder.resolve("settings").resolve(InventorySettings.FILE);
        final InventorySettings settings = new InventorySettings(file);
        settings.setOrder(InventorySort.Order.COUNT);
        settings.setDescending(true);
        settings.setGrouping(InventorySort.Grouping.MATERIAL);
        settings.setShowRecent(false);
        settings.saveSearch("Wood", "#wood -stairs");
        settings.addList("Build");
        settings.setListed("Build", "test:stone", true);
        settings.setListed("Missing", "test:stone", true);
        settings.rememberAmount("test:stone", "1.5k");
        settings.save();

        final InventorySettings read = InventorySettings.load(file);
        assertEquals(InventorySort.Order.COUNT, read.getOrder());
        assertTrue(read.isDescending());
        assertEquals(InventorySort.Grouping.MATERIAL, read.getGrouping());
        assertFalse(read.isShowRecent());
        assertEquals(Map.of("Wood", "#wood -stairs"), read.searches());
        assertEquals(List.of("Build"), List.copyOf(read.lists().keySet()));
        assertTrue(read.listHas("Build", "test:stone"));
        assertEquals("1.5k", read.amount("test:stone"));
        assertEquals("", read.amount("test:dirt"));
    }

    /** A missing file gives the defaults; changes bump the version. */
    @Test
    void testDefaults(@TempDir Path folder) {
        final InventorySettings settings = InventorySettings.load(folder.resolve("none.kvt"));
        assertEquals(InventorySort.Order.NAME, settings.getOrder());
        assertTrue(settings.isShowRecent());
        final long before = settings.getVersion();
        settings.addList("A");
        settings.removeList("A");
        assertEquals(before + 2, settings.getVersion());
    }

    /** Only so many amounts are remembered, the oldest forgotten first. */
    @Test
    void testAmountLimit() {
        final InventorySettings settings = new InventorySettings(null);
        for (int i = 0; i <= InventorySettings.MAX_AMOUNTS; ++i) {
            settings.rememberAmount("test:item_" + i, "1");
        }
        assertEquals(InventorySettings.MAX_AMOUNTS, settings.amountCount());
        assertEquals("", settings.amount("test:item_0"));
        assertEquals("1", settings.amount("test:item_1"));
    }
}
