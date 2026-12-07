package com.ikalagaming.factory.render;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** Tests for {@link ItemRenderer}. */
class TestItemRenderer {

    /** Bigger counts show more copies: 1, 2+, 16+, 64+. */
    @Test
    void testCopies() {
        assertEquals(1, ItemRenderer.copies(1));
        assertEquals(2, ItemRenderer.copies(2));
        assertEquals(2, ItemRenderer.copies(15));
        assertEquals(3, ItemRenderer.copies(16));
        assertEquals(4, ItemRenderer.copies(64));
        assertEquals(4, ItemRenderer.copies(Long.MAX_VALUE));
    }
}
