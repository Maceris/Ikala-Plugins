package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Tests the bloom chain's level sizes. */
class BloomMathTest {

    /** Each level halves, rounding up, so odd sizes keep their last pixel. */
    @Test
    void levelsHalveRoundingUp() {
        assertEquals(960, BloomMath.levelSize(1920, 0));
        assertEquals(540, BloomMath.levelSize(1080, 0));
        assertEquals(68, BloomMath.levelSize(1080, 3));
        assertEquals(3, BloomMath.levelSize(5, 0));
        assertEquals(1, BloomMath.levelSize(1, 4));
    }

    /** A full HD scene gets every level; its smallest is still a few texels across. */
    @Test
    void fullHdGetsEveryLevel() {
        final int levels = BloomMath.levelCount(1920, 1080);
        assertEquals(BloomMath.MAX_LEVELS, levels);
        assertTrue(BloomMath.levelSize(1080, levels - 1) >= BloomMath.MIN_LEVEL_SIZE);
    }

    /** Small scenes stop before a level gets too small, and empty ones have none. */
    @Test
    void smallScenesStopEarly() {
        assertEquals(1, BloomMath.levelCount(8, 8));
        assertEquals(2, BloomMath.levelCount(16, 200));
        assertEquals(0, BloomMath.levelCount(0, 100));
        for (int size = 1; size < 300; size += 7) {
            final int levels = BloomMath.levelCount(size, size);
            assertTrue(levels >= 1);
            assertTrue(
                    levels == 1
                            || BloomMath.levelSize(size, levels - 1) >= BloomMath.MIN_LEVEL_SIZE);
        }
    }
}
