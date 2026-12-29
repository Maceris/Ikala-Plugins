package com.ikalagaming.factory.inventory;

import static org.junit.jupiter.api.Assertions.*;

import com.ikalagaming.factory.item.Item;
import com.ikalagaming.factory.item.ItemStack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Tests for the inventory class.
 *
 * @author Ches Burks
 */
class TestInventory {
    /** Numbers the items {@link #getUniqueItem()} makes, so no two share a name. */
    private static final AtomicInteger NEXT_ID = new AtomicInteger();

    private static Item getUniqueItem() {
        return Item.builder().name("lotomation:spare_part_" + NEXT_ID.getAndIncrement()).build();
    }

    /**
     * Check what is in every slot of an inventory.
     *
     * @param inventory The inventory to check.
     * @param expected What we expect in each slot, null for an empty one.
     */
    private static void checkStacks(Inventory inventory, ItemStack... expected) {
        assertEquals(expected.length, inventory.getSize());

        for (int i = 0; i < expected.length; ++i) {
            final ItemStack stack = expected[i];
            final String slot = "Slot " + i;
            assertEquals(stack == null, inventory.isEmpty(i), slot);
            assertEquals(stack != null, inventory.hasItem(i), slot);
            assertEquals(
                    Optional.ofNullable(stack).map(ItemStack::getItem), inventory.getItem(i), slot);
            assertEquals(stack == null ? 0 : stack.getCount(), inventory.getItemCount(i), slot);
        }
    }

    /** Items added one at a time stack with the same item, or take an empty slot. */
    @Test
    void testAddItem() {
        Inventory inventory = new Inventory(2);
        Item first = getUniqueItem();
        Item second = getUniqueItem();

        assertTrue(inventory.addItem(first));
        assertTrue(inventory.addItem(second));
        assertTrue(inventory.addItem(second));
        assertFalse(inventory.addItem(getUniqueItem()));

        checkStacks(inventory, new ItemStack(first), new ItemStack(second, 2));
    }

    /** What doesn't fit in the first stack goes in the next slot, until both are full. */
    @Test
    void testAddItemOverOneStack() {
        Item item = getUniqueItem();
        ItemStack full = new ItemStack(item, ItemStack.MAX_STACK_SIZE);

        Inventory inventory = new Inventory(2);
        assertTrue(inventory.addItem(item, 1));
        assertTrue(inventory.addItem(item, ItemStack.MAX_STACK_SIZE));
        checkStacks(inventory, full, new ItemStack(item, 1));

        inventory = new Inventory(2);
        assertTrue(inventory.addItem(item, ItemStack.MAX_STACK_SIZE + 1));
        checkStacks(inventory, full, new ItemStack(item, 1));
        assertTrue(inventory.addItem(item, ItemStack.MAX_STACK_SIZE - 1));
        checkStacks(inventory, full, full);
        assertFalse(inventory.addItem(item, 1));
        checkStacks(inventory, full, full);
    }

    /** A count is spread over every stack with room before it takes an empty slot. */
    @Test
    void testAddItemOverSeveralStacks() {
        Inventory inventory = new Inventory(5);
        Item item = getUniqueItem();
        Item other = getUniqueItem();
        ItemStack full = new ItemStack(item, ItemStack.MAX_STACK_SIZE);
        inventory.setItem(0, item, ItemStack.MAX_STACK_SIZE - 5);
        inventory.setItem(2, other, 1);
        inventory.setItem(3, item, ItemStack.MAX_STACK_SIZE - 3);

        assertTrue(inventory.addItem(item, 5 + 3 + ItemStack.MAX_STACK_SIZE + 7));

        checkStacks(inventory, full, full, new ItemStack(other), full, new ItemStack(item, 7));
    }

    /** When only some of a count fits, that much is added. */
    @Test
    void testAddItemPartly() {
        Inventory inventory = new Inventory(3);
        Item item = getUniqueItem();
        Item other = getUniqueItem();
        ItemStack full = new ItemStack(item, ItemStack.MAX_STACK_SIZE);
        inventory.setItem(0, item, ItemStack.MAX_STACK_SIZE - 5);
        inventory.setItem(1, other, 1);

        assertFalse(inventory.addItem(item, 5 + ItemStack.MAX_STACK_SIZE + 1));

        checkStacks(inventory, full, new ItemStack(other), full);
    }

    /** Adding none, or fewer, does nothing. */
    @Test
    void testAddItemWithoutAny() {
        Inventory inventory = new Inventory(2);
        Item item = getUniqueItem();

        assertFalse(inventory.addItem(item, -1));
        assertFalse(inventory.addItem(item, 0));

        checkStacks(inventory, null, null);
    }

    /** Test the stack comparisons. */
    @ParameterizedTest(name = "slots {0} and {1} of an empty inventory: {2}")
    @CsvSource({
        // Out of range defaults to false; really this watches for exceptions
        "-1, 0, false",
        "-1, -1, false",
        "-1, 5, false",
        "0, -1, false",
        "0, 5, false",
        "5, 5, false",
        // Empty slots are equal
        "0, 0, true",
        "0, 1, true"
    })
    void testIsSameTypeEmpty(int first, int second, boolean expected) {
        Inventory inventory = new Inventory(5);

        assertEquals(expected, inventory.isSameType(first, second));
    }

    /**
     * Slots 0 to 3 hold item 1, item 2 (written over item 1), item 2 again and item 3; slot 4 is
     * empty.
     */
    @ParameterizedTest(name = "slots {0} and {1}: {2}")
    @CsvSource({
        "0, 1, false",
        "1, 2, true",
        "2, 1, true",
        "1, 1, true",
        "1, 0, false",
        "0, 4, false",
        "1, 3, false",
        "4, 4, true"
    })
    void testIsSameType(int first, int second, boolean expected) {
        Inventory inventory = new Inventory(5);
        Item item1 = getUniqueItem();
        Item item2 = getUniqueItem();

        inventory.setItem(0, item1, 1);
        inventory.setItem(1, item1, 1);
        // overwrite slot 1 to be tricky
        inventory.setItem(1, item2, 1);
        inventory.setItem(2, item2, 3);
        inventory.setItem(3, getUniqueItem(), 3);

        assertEquals(expected, inventory.isSameType(first, second));
    }

    /** Test whether we can fit items when checking if we can add a single one. */
    @Test
    void testCanFitItem() {
        Inventory inventory = new Inventory(1);
        Item item1 = getUniqueItem();
        Item item2 = getUniqueItem();
        Item item3 = getUniqueItem();

        assertTrue(inventory.canFitItem(item1));
        inventory.addItem(item1);
        assertFalse(inventory.canFitItem(item2));
        inventory.clearSlot(0);
        assertTrue(inventory.canFitItem(item2));

        inventory = new Inventory(3);
        inventory.addItem(item1);
        assertTrue(inventory.canFitItem(item2));
        inventory.addItem(item2);
        assertTrue(inventory.canFitItem(item2));
        inventory.addItem(item3);
        inventory.addItem(item1);
        assertTrue(inventory.canFitItem(item2));
        assertTrue(inventory.canFitItem(item1));
        inventory.addItem(item2, ItemStack.MAX_STACK_SIZE - 1);
        assertFalse(inventory.canFitItem(item2));
        assertTrue(inventory.canFitItem(item3));
    }

    /** Test whether we can fit items when checking if we can add several. */
    @Test
    void testCanFitItemStack() {
        Inventory inventory = new Inventory(1);
        Item item1 = getUniqueItem();
        assertFalse(inventory.canFitItem(item1, -1));
        assertFalse(inventory.canFitItem(item1, 0));

        assertTrue(inventory.canFitItem(item1, 1));
        inventory.addItem(item1, ItemStack.MAX_STACK_SIZE);
        assertFalse(inventory.canFitItem(item1, 1));
        inventory.clearSlot(0);
        assertTrue(inventory.canFitItem(item1, 1));

        inventory = new Inventory(3);
        Item stackable = getUniqueItem();
        assertTrue(inventory.canFitItem(stackable, 1));
        assertTrue(inventory.canFitItem(stackable, ItemStack.MAX_STACK_SIZE + 1));
        assertTrue(inventory.canFitItem(stackable, ItemStack.MAX_STACK_SIZE));
        // Fill stack
        inventory.addItem(stackable, ItemStack.MAX_STACK_SIZE);

        Item stackable2 = getUniqueItem();
        inventory.addItem(stackable2, ItemStack.MAX_STACK_SIZE);
        // Exact fit
        assertTrue(inventory.canFitItem(stackable, ItemStack.MAX_STACK_SIZE));
        inventory.addItem(stackable);
        // barely can't fit
        assertFalse(inventory.canFitItem(stackable, ItemStack.MAX_STACK_SIZE + 1));
        assertTrue(inventory.canFitItem(stackable, ItemStack.MAX_STACK_SIZE - 1));
    }

    /** Test clearing out inventory slots. */
    @Test
    void testClearSlot() {
        Inventory inventory = new Inventory(2);

        // Try an already empty slot
        inventory.clearSlot(0);

        // Try some impossible ones
        inventory.clearSlot(-1);
        inventory.clearSlot(2);
        inventory.clearSlot(99);

        Item first = getUniqueItem();
        Item second = getUniqueItem();
        inventory.addItem(first);
        inventory.addItem(second);
        checkStacks(inventory, new ItemStack(first), new ItemStack(second));

        inventory.clearSlot(0);
        checkStacks(inventory, null, new ItemStack(second));

        inventory.clearSlot(1);
        checkStacks(inventory, null, null);
    }

    /**
     * Slots that don't exist, a slot with itself, and different items don't combine. Slots 0 to 2
     * hold different items, the rest are empty.
     */
    @ParameterizedTest(name = "slot {0} into {1}")
    @CsvSource({
        // Out of range
        "-1, 1",
        "-1, 6",
        "1, -1",
        "1, 6",
        "6, -1",
        "6, 1",
        // The same slot
        "1, 1",
        "2, 2",
        // Different items
        "1, 2",
        "2, 1"
    })
    void testCombineSlotsRefused(int source, int destination) {
        Inventory inventory = new Inventory(6);
        Item first = getUniqueItem();
        Item second = getUniqueItem();
        Item third = getUniqueItem();
        inventory.setItem(0, first, 1);
        inventory.setItem(1, second, 5);
        inventory.setItem(2, third, 11);

        assertFalse(inventory.combineSlots(source, destination));

        checkStacks(
                inventory,
                new ItemStack(first),
                new ItemStack(second, 5),
                new ItemStack(third, 11),
                null,
                null,
                null);
    }

    /** Slots of the same item add up in the destination and leave the source empty. */
    @Test
    void testCombineSlots() {
        Inventory inventory = new Inventory(5);
        Item first = getUniqueItem();
        Item second = getUniqueItem();
        inventory.setItem(0, first, 2);
        inventory.setItem(1, second, 2);
        inventory.setItem(2, first, 3);
        inventory.setItem(3, second, 9);
        inventory.setItem(4, first, 2);

        assertTrue(inventory.combineSlots(4, 2));
        checkStacks(
                inventory,
                new ItemStack(first, 2),
                new ItemStack(second, 2),
                new ItemStack(first, 5),
                new ItemStack(second, 9),
                null);

        assertTrue(inventory.combineSlots(2, 0));
        checkStacks(
                inventory,
                new ItemStack(first, 7),
                new ItemStack(second, 2),
                null,
                new ItemStack(second, 9),
                null);

        assertTrue(inventory.combineSlots(3, 1));
        checkStacks(
                inventory, new ItemStack(first, 7), new ItemStack(second, 11), null, null, null);
    }

    /** Combining into an empty slot moves the stack. */
    @Test
    void testCombineSlotsIntoEmpty() {
        Inventory inventory = new Inventory(4);
        Item first = getUniqueItem();
        Item second = getUniqueItem();
        inventory.setItem(0, first, 7);
        inventory.setItem(1, second, 11);

        assertTrue(inventory.combineSlots(0, 2));
        assertTrue(inventory.combineSlots(1, 3));

        checkStacks(inventory, null, null, new ItemStack(first, 7), new ItemStack(second, 11));
    }

    /** An inventory needs at least one slot. */
    @Test
    void testConstructor() {
        assertThrows(IllegalArgumentException.class, () -> new Inventory(-1));
        assertThrows(IllegalArgumentException.class, () -> new Inventory(0));
    }

    /** Tests fetching items from the inventory. */
    @Test
    void testGetItem() {
        Inventory inventory = new Inventory(5);
        Item first = getUniqueItem();
        Item second = getUniqueItem();
        Item third = getUniqueItem();
        Item fourth = getUniqueItem();
        Item fifth = getUniqueItem();

        // Mix up methods of adding and order, to make test more thorough
        inventory.setItem(0, first, 1);
        inventory.addItem(second);
        inventory.setItem(3, fourth, 2);
        inventory.setItem(2, third, 1);
        inventory.addItem(fifth);

        checkStacks(
                inventory,
                new ItemStack(first),
                new ItemStack(second),
                new ItemStack(third),
                new ItemStack(fourth, 2),
                new ItemStack(fifth));

        // Edge cases
        assertEquals(Optional.empty(), inventory.getItem(-1));
        assertEquals(Optional.empty(), inventory.getItem(5));
    }

    /** Check the item counts. */
    @Test
    void testGetItemCount() {
        Inventory inventory = new Inventory(5);

        // Edge cases
        assertEquals(0, inventory.getItemCount(-1));
        assertEquals(0, inventory.getItemCount(5));

        // Normal stacks
        Item stackable = getUniqueItem();
        inventory.setItem(0, stackable, ItemStack.MAX_STACK_SIZE);
        assertEquals(ItemStack.MAX_STACK_SIZE, inventory.getItemCount(0));
        inventory.setItem(1, stackable, 1);
        assertEquals(1, inventory.getItemCount(1));
        inventory.setItem(2, stackable, 5);
        assertEquals(5, inventory.getItemCount(2));

        Item unstackable = getUniqueItem();
        inventory.setItem(3, unstackable, 1);
        assertEquals(1, inventory.getItemCount(3));

        // Try force overwriting
        inventory.setItem(1, unstackable, 1);
        assertEquals(1, inventory.getItemCount(1));

        inventory.setItem(3, stackable, 4);
        assertEquals(4, inventory.getItemCount(3));
    }

    /** Test the get size method. */
    @Test
    void testGetSize() {
        Inventory inventory = new Inventory(1);
        assertEquals(1, inventory.getSize());

        inventory = new Inventory(999);
        assertEquals(999, inventory.getSize());
    }

    /** Tests logic for checking empty slots. */
    @Test
    void testHasEmptySlot() {
        Inventory inventory = new Inventory(2);
        // Add and remove some items and check it reports empty correctly
        assertTrue(inventory.hasEmptySlot());
        inventory.addItem(getUniqueItem());
        assertTrue(inventory.hasEmptySlot());
        inventory.addItem(getUniqueItem());
        assertFalse(inventory.hasEmptySlot());
        inventory.clearSlot(0);
        assertTrue(inventory.hasEmptySlot());
        inventory.addItem(getUniqueItem());
        assertFalse(inventory.hasEmptySlot());
        inventory.clearSlot(1);
        assertTrue(inventory.hasEmptySlot());
        // Fill it back up and delete invalid slots, leaving it still full
        inventory.addItem(getUniqueItem());
        inventory.clearSlot(-1);
        inventory.clearSlot(2);
        assertFalse(inventory.hasEmptySlot());
    }

    /** Check if slots report empty correctly, using both isEmpty and hasItem. */
    @Test
    void testIsEmpty() {
        Inventory inventory = new Inventory(2);
        Item first = getUniqueItem();
        Item second = getUniqueItem();
        checkStacks(inventory, null, null);

        // impossible slots
        for (int slot : new int[] {-1, 2, 99}) {
            assertTrue(inventory.isEmpty(slot));
            assertFalse(inventory.hasItem(slot));
        }

        inventory.addItem(first);
        checkStacks(inventory, new ItemStack(first), null);

        inventory.addItem(second);
        checkStacks(inventory, new ItemStack(first), new ItemStack(second));

        inventory.clearSlot(0);
        checkStacks(inventory, null, new ItemStack(second));
    }

    /** Test forcibly setting items. */
    @Test
    void testSetItem() {
        Inventory inventory = new Inventory(3);
        Item first = getUniqueItem();
        Item second = getUniqueItem();

        // Check edge cases for exceptions
        inventory.setItem(-1, first, 1);
        inventory.setItem(3, first, 1);
        inventory.setItem(0, first, -1);
        checkStacks(inventory, null, null, null);

        // Will work but won't actually store above max stack size
        inventory.setItem(0, first, ItemStack.MAX_STACK_SIZE + 1);
        inventory.setItem(1, second, 5);
        checkStacks(
                inventory,
                new ItemStack(first, ItemStack.MAX_STACK_SIZE),
                new ItemStack(second, 5),
                null);
    }

    /** Test splitting stacks. */
    @Test
    void testSplitStack() {
        Inventory inventory = new Inventory(5);
        ItemStack first = new ItemStack(getUniqueItem(), 1);
        Item second = getUniqueItem();
        Item third = getUniqueItem();
        inventory.setItem(0, first.getItem(), 1);
        inventory.setItem(1, second, 5);
        inventory.setItem(2, third, 11);

        // Easy boundary tests
        assertFalse(inventory.splitStack(-1, 1));
        assertFalse(inventory.splitStack(6, 1));
        assertFalse(inventory.splitStack(2, -1));
        assertFalse(inventory.splitStack(2, 0));

        // Not enough to split
        assertFalse(inventory.splitStack(0, 1));
        assertFalse(inventory.splitStack(0, 2));

        checkStacks(
                inventory, first, new ItemStack(second, 5), new ItemStack(third, 11), null, null);

        // stackable
        assertTrue(inventory.splitStack(1, 3));
        assertTrue(inventory.splitStack(2, 9));
        final ItemStack[] split = {
            first,
            new ItemStack(second, 2),
            new ItemStack(third, 2),
            new ItemStack(second, 3),
            new ItemStack(third, 9)
        };
        checkStacks(inventory, split);

        // Full inventory
        assertFalse(inventory.splitStack(2, 1));
        assertFalse(inventory.splitStack(3, 1));
        assertFalse(inventory.splitStack(4, 1));
        checkStacks(inventory, split);
    }

    /** Test swapping items around. */
    @Test
    void testSwapSlots() {
        Inventory inventory = new Inventory(6);
        ItemStack first = new ItemStack(getUniqueItem(), 1);
        ItemStack second = new ItemStack(getUniqueItem(), 1);
        ItemStack third = new ItemStack(getUniqueItem(), 5);
        ItemStack fourth = new ItemStack(getUniqueItem(), 11);
        inventory.setItem(0, first.getItem(), 1);
        inventory.setItem(1, second.getItem(), 1);
        inventory.setItem(2, third.getItem(), 5);
        inventory.setItem(3, fourth.getItem(), 11);
        checkStacks(inventory, first, second, third, fourth, null, null);

        inventory.swapSlots(0, 1);
        checkStacks(inventory, second, first, third, fourth, null, null);

        inventory.swapSlots(3, 2);
        checkStacks(inventory, second, first, fourth, third, null, null);

        // With an empty slot
        inventory.swapSlots(1, 4);
        checkStacks(inventory, second, null, fourth, third, first, null);

        inventory.swapSlots(0, 2);
        checkStacks(inventory, fourth, null, second, third, first, null);

        inventory.swapSlots(5, 3);
        checkStacks(inventory, fourth, null, second, null, first, third);

        // Two empty slots
        inventory.swapSlots(1, 3);
        checkStacks(inventory, fourth, null, second, null, first, third);

        // invalid swaps
        inventory.swapSlots(0, 0);
        inventory.swapSlots(0, -1);
        inventory.swapSlots(2, 99);
        inventory.swapSlots(-1, 99);
        inventory.swapSlots(98, -1);
        inventory.swapSlots(-1, 4);
        inventory.swapSlots(99, 5);
        checkStacks(inventory, fourth, null, second, null, first, third);
    }
}
