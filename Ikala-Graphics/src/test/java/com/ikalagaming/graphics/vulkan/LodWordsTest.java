package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Tests for the words the level of detail culling reads, and which are uploaded. */
class LodWordsTest {

    private static final int SIZE = 4;

    private final LodWords words = new LodWords(SIZE);

    @AfterEach
    void free() {
        words.free();
    }

    @Test
    void onlyChangesAreUploadedOnce() {
        assertTrue(words.set(1, 5));
        assertFalse(words.set(1, 5));
        assertFalse(words.set(2, 0));
        words.putChanges();
        assertEquals(1, words.entries().getCount());
        words.entries().clear();
        words.putChanges();
        assertEquals(0, words.entries().getCount());
    }

    @Test
    void onlyWhatIsNotZeroMakesItGrow() {
        assertFalse(words.set(SIZE, 0));
        assertFalse(words.setBit(SIZE * Integer.SIZE, false));
        assertEquals(SIZE, words.values().length);
        assertTrue(words.set(SIZE, 3));
        assertEquals(3, words.values()[SIZE]);
        assertEquals(2 * SIZE, words.values().length);
    }

    @Test
    void bitsShareWords() {
        assertTrue(words.setBit(Integer.SIZE + 1, true));
        assertTrue(words.setBit(Integer.SIZE + 3, true));
        assertFalse(words.setBit(Integer.SIZE + 3, true));
        assertEquals(0b1010, words.values()[1]);
        assertTrue(words.setBit(Integer.SIZE + 1, false));
        assertEquals(0b1000, words.values()[1]);
    }

    @Test
    void theTableCoversEverySlotHandedOut() {
        assertEquals(SIZE, words.capacity(1));
        assertEquals(SIZE + 5, words.capacity(SIZE + 5));
    }
}
