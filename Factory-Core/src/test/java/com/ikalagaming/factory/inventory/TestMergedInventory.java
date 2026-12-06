package com.ikalagaming.factory.inventory;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Map;

/** Tests for {@link MergedInventory}, {@link Hotbars} and {@link CountText}. */
class TestMergedInventory {

    /** An item. */
    private static final String STONE = "test:stone";

    /** Another item. */
    private static final String DIRT = "test:dirt";

    /** Adding and taking change one count per item, and taking stops at what is held. */
    @Test
    void testAddAndTake() {
        final MergedInventory inventory = new MergedInventory();
        assertEquals(0, inventory.count(STONE));
        assertEquals(64, inventory.add(STONE, 64));
        assertEquals(10, inventory.add(STONE, 10));
        assertEquals(74, inventory.count(STONE));
        assertEquals(74, inventory.take(STONE, 100));
        assertEquals(0, inventory.count(STONE));
        assertEquals(0, inventory.size(), "An item taken to zero is gone");
        assertEquals(0, inventory.take(DIRT, 5));
    }

    /** Adding past the cap adds only what fits. */
    @Test
    void testCap() {
        final MergedInventory inventory = new MergedInventory();
        inventory.set(STONE, MergedInventory.MAX_COUNT - 3);
        assertEquals(3, inventory.add(STONE, Long.MAX_VALUE));
        assertEquals(MergedInventory.MAX_COUNT, inventory.count(STONE));
        assertEquals(0, inventory.add(STONE, 1));
        inventory.set(DIRT, Long.MAX_VALUE);
        assertEquals(MergedInventory.MAX_COUNT, inventory.count(DIRT));
    }

    /** Negative amounts are refused. */
    @Test
    void testNegative() {
        final MergedInventory inventory = new MergedInventory();
        assertThrows(IllegalArgumentException.class, () -> inventory.add(STONE, -1));
        assertThrows(IllegalArgumentException.class, () -> inventory.take(STONE, -1));
        assertThrows(IllegalArgumentException.class, () -> inventory.set(STONE, -1));
    }

    /** Changes are remembered until taken, and only real changes count. */
    @Test
    void testChanged() {
        final MergedInventory inventory = new MergedInventory();
        inventory.add(STONE, 1);
        inventory.add(DIRT, 2);
        assertEquals(List.of(DIRT, STONE), List.copyOf(inventory.takeChanged()));
        assertTrue(inventory.takeChanged().isEmpty());
        inventory.set(STONE, 1);
        inventory.take(DIRT, 0);
        assertTrue(inventory.takeChanged().isEmpty(), "Nothing really changed");
        inventory.clear();
        assertEquals(List.of(DIRT, STONE), List.copyOf(inventory.takeChanged()));
        assertEquals(Map.of(), inventory.entries());
    }

    /** Hotbar slots refer to items and empty out. */
    @Test
    void testHotbars() {
        final Hotbars hotbars = new Hotbars();
        assertEquals(Hotbars.EMPTY, hotbars.get(0));
        assertTrue(hotbars.set(12, STONE));
        assertFalse(hotbars.set(12, STONE));
        assertEquals(STONE, hotbars.get(12));
        assertEquals(Hotbars.TOTAL, hotbars.all().size());
        final Hotbars copy = new Hotbars();
        copy.setAll(hotbars.all());
        assertEquals(hotbars.all(), copy.all());
        copy.setAll(List.of(DIRT));
        assertEquals(DIRT, copy.get(0));
        assertEquals(Hotbars.EMPTY, copy.get(12), "Missing slots are emptied");
        assertFalse(Hotbars.isSlot(Hotbars.TOTAL));
        assertTrue(Hotbars.isSlot(0));
    }

    /**
     * Counts show exactly, then with three figures and a suffix, rounded down.
     *
     * @param count The count.
     * @param shown What shows.
     */
    @ParameterizedTest
    @CsvSource({
        "0, 0",
        "9999, 9999",
        "10000, 10.0K",
        "10299, 10.2K",
        "152999, 152K",
        "999999, 999K",
        "1000000, 1.00M",
        "1520000, 1.52M",
        "1009999, 1.00M",
        "2140000000, 2.14B",
        "3070000000000, 3.07T",
        "4110000000000000, 4.11Qa",
        "2305843009213693952, 2.30Qi",
        "9223372036854775807, 9.22Qi"
    })
    void testCountText(long count, String shown) {
        assertEquals(shown, CountText.of(count));
    }

    /** Exact counts have separators. */
    @Test
    void testExact() {
        assertEquals("2,305,843,009,213,693,952", CountText.exact(MergedInventory.MAX_COUNT));
    }
}
