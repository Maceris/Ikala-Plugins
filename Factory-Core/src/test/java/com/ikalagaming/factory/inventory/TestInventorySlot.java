package com.ikalagaming.factory.inventory;

import static org.junit.jupiter.api.Assertions.*;

import com.ikalagaming.factory.item.Item;
import com.ikalagaming.factory.item.ItemStack;

import org.junit.jupiter.api.Test;

/**
 * Tests for inventory slots.
 *
 * @author Ches Burks
 */
class TestInventorySlot {
    private static final Item DIRT = new Item("lotomation:dirt");

    private static final Item GRASS = new Item("lotomation:grass");

    /**
     * Make a slot holding a stack.
     *
     * @param item The item.
     * @param count How many of it.
     * @return The slot.
     */
    private static InventorySlot slot(Item item, int count) {
        final InventorySlot slot = new InventorySlot();
        assertTrue(slot.setItemStack(new ItemStack(item, count)));
        return slot;
    }

    /**
     * Check that a slot holds a stack.
     *
     * @param item The item expected.
     * @param count How many of it are expected.
     * @param slot The slot.
     */
    private static void checkHolds(Item item, int count, InventorySlot slot) {
        assertFalse(slot.isEmpty());
        assertEquals(count, slot.getCount());
        assertEquals(item, slot.getItem());
        assertEquals(new ItemStack(item, count), slot.getItemStack());
    }

    /**
     * Check that a slot has nothing in it.
     *
     * @param slot The slot.
     */
    private static void checkEmpty(InventorySlot slot) {
        assertTrue(slot.isEmpty());
        assertEquals(0, slot.getCount());
        assertNull(slot.getItem());
        assertNull(slot.getItemStack());
    }

    @Test
    void testCombineCompleteTransfer() {
        InventorySlot source = slot(DIRT, 4);
        InventorySlot destination = slot(DIRT, 2);

        assertTrue(InventorySlot.combine(source, destination));

        checkEmpty(source);
        checkHolds(DIRT, 6, destination);
    }

    @Test
    void testCombineDifferentTypes() {
        InventorySlot source = slot(DIRT, 2);
        InventorySlot destination = slot(GRASS, 5);

        assertFalse(InventorySlot.combine(source, destination));

        checkHolds(DIRT, 2, source);
        checkHolds(GRASS, 5, destination);
    }

    @Test
    void testCombineEmptyDestination() {
        InventorySlot source = slot(DIRT, 1);
        InventorySlot destination = new InventorySlot();

        assertTrue(InventorySlot.combine(source, destination));

        checkEmpty(source);
        checkHolds(DIRT, 1, destination);
    }

    @Test
    void testCombineEmptySource() {
        InventorySlot source = new InventorySlot();
        InventorySlot destination = slot(DIRT, 1);

        assertTrue(InventorySlot.combine(source, destination));

        checkEmpty(source);
        checkHolds(DIRT, 1, destination);
    }

    @Test
    void testCombineFullDestination() {
        InventorySlot source = slot(DIRT, 2);
        InventorySlot destination = slot(DIRT, ItemStack.MAX_STACK_SIZE);

        assertFalse(InventorySlot.combine(source, destination));

        checkHolds(DIRT, 2, source);
        checkHolds(DIRT, ItemStack.MAX_STACK_SIZE, destination);
    }

    @Test
    void testCombinePartialTransfer() {
        InventorySlot source = slot(DIRT, 5);
        InventorySlot destination = slot(DIRT, ItemStack.MAX_STACK_SIZE - 2);

        assertFalse(InventorySlot.combine(source, destination));

        checkHolds(DIRT, 3, source);
        checkHolds(DIRT, ItemStack.MAX_STACK_SIZE, destination);
    }

    @Test
    void testCombineSameObject() {
        InventorySlot slot = slot(DIRT, 1);

        assertFalse(InventorySlot.combine(slot, slot));

        checkHolds(DIRT, 1, slot);
    }

    /** What a slot reports follows what is put in it and cleared from it. */
    @Test
    void testSetAndClear() {
        InventorySlot slot = new InventorySlot();
        checkEmpty(slot);

        ItemStack stack = new ItemStack(DIRT, 4);
        assertTrue(slot.setItemStack(stack));
        checkHolds(DIRT, 4, slot);
        assertSame(stack, slot.getItemStack());

        slot.clear();
        checkEmpty(slot);

        assertTrue(slot.setItemStack(new ItemStack(GRASS, 1)));
        checkHolds(GRASS, 1, slot);
    }

    @Test
    void testSwapContents() {
        InventorySlot first = slot(DIRT, 1);
        InventorySlot second = slot(GRASS, 1);

        InventorySlot.swapContents(first, second);
        checkHolds(GRASS, 1, first);
        checkHolds(DIRT, 1, second);

        InventorySlot empty = new InventorySlot();
        InventorySlot.swapContents(first, empty);
        checkEmpty(first);
        checkHolds(GRASS, 1, empty);
    }
}
