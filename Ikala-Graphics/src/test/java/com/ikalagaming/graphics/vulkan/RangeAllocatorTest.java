package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Handing out and taking back ranges of a shared buffer. */
class RangeAllocatorTest {

    @Test
    void rangesArePackedFromTheStart() {
        RangeAllocator allocator = new RangeAllocator(100, 1000);
        assertEquals(0, allocator.allocate(10));
        assertEquals(10, allocator.allocate(20));
        assertEquals(30, allocator.allocate(5));
        assertEquals(35, allocator.getUsed());
        assertEquals(65, allocator.getLargestFree());
    }

    @Test
    void freedRangesMergeWithBothNeighbors() {
        RangeAllocator allocator = new RangeAllocator(100, 100);
        int a = allocator.allocate(10);
        int b = allocator.allocate(10);
        int c = allocator.allocate(10);
        allocator.allocate(70);
        allocator.free(a, 10);
        allocator.free(c, 10);
        // Two gaps of 10, nothing bigger
        assertEquals(10, allocator.getLargestFree());
        allocator.free(b, 10);
        // One gap of 30, from both sides merging into the middle
        assertEquals(30, allocator.getLargestFree());
        assertEquals(0, allocator.allocate(30));
    }

    @Test
    void theSmallestFittingGapIsReused() {
        RangeAllocator allocator = new RangeAllocator(100, 100);
        int big = allocator.allocate(30);
        allocator.allocate(10);
        int small = allocator.allocate(8);
        allocator.allocate(52);
        allocator.free(big, 30);
        allocator.free(small, 8);
        // Fits both gaps, so takes the smaller one and leaves the big one whole
        assertEquals(small, allocator.allocate(6));
        assertEquals(30, allocator.getLargestFree());
    }

    /**
     * When an allocation doesn't fit, the space grows: enough for the allocation, by at least
     * double while small or a quarter once large, and never past the maximum. An allocation that
     * can't fit even at the maximum is refused.
     *
     * @param initial The starting capacity.
     * @param max The most it may grow to.
     * @param large From what size it grows by a quarter.
     * @param live What is allocated before.
     * @param request The allocation that doesn't fit.
     */
    @ParameterizedTest(name = "{3} live of {0} (at most {1}, large from {2}), then {4}")
    @CsvSource({
        "16, 1000, 1000, 10, 20",
        "16, 1000, 1000, 10, 200",
        "16, 40, 40, 16, 24",
        "16, 40, 40, 16, 25",
        "100, 10000, 400, 300, 150",
        "100, 10000, 400, 450, 400",
        "100, 600, 400, 450, 140",
    })
    void theSpaceGrowsByItsRules(int initial, int max, int large, int live, int request) {
        RangeAllocator allocator = new RangeAllocator(initial, max, large);
        assertEquals(0, allocator.allocate(live));
        final int before = allocator.getCapacity();
        assertTrue(request > allocator.getLargestFree(), "The row makes the space grow");

        final int start = allocator.allocate(request);
        final int after = allocator.getCapacity();
        assertTrue(after <= max, "Never past the maximum: " + after);
        if (live + request > max) {
            assertEquals(-1, start, "Refused, as it can't fit at the maximum");
            return;
        }
        assertTrue(start >= live, "After what is live: " + start);
        assertTrue(after >= start + request, "Covers the request: " + after);
        final int step = before >= large ? before / RangeAllocator.LARGE_GROWTH_DIVISOR : before;
        assertTrue(
                after >= Math.min(max, before + step),
                "Grows by at least its step from " + before + ": " + after);
    }

    @Test
    void emptyRangesTakeNoSpace() {
        RangeAllocator allocator = new RangeAllocator(10, 10);
        assertEquals(0, allocator.allocate(0));
        allocator.free(0, 0);
        assertEquals(0, allocator.getUsed());
        assertEquals(0, allocator.allocate(10));
    }

    @Test
    void freeingWhatWasntAllocatedIsRejected() {
        RangeAllocator allocator = new RangeAllocator(10, 10);
        int start = allocator.allocate(4);
        assertThrows(IllegalArgumentException.class, () -> allocator.free(start, 3));
        assertThrows(IllegalArgumentException.class, () -> allocator.free(5, 1));
        allocator.free(start, 4);
        assertThrows(IllegalArgumentException.class, () -> allocator.free(start, 4));
    }
}
