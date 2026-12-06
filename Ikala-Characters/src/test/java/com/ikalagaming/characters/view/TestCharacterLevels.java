package com.ikalagaming.characters.view;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link CharacterLevels}.
 *
 * @author Ches Burks
 */
class TestCharacterLevels {
    /** Smaller on screen is coarser. */
    @Test
    void testChoose() {
        Assertions.assertEquals(0, CharacterLevels.choose(0, 1, 2));
        Assertions.assertEquals(0, CharacterLevels.choose(0, CharacterLevels.SIZES[0], 2));
        Assertions.assertEquals(1, CharacterLevels.choose(0, CharacterLevels.SIZES[0] * 0.9f, 2));
        Assertions.assertEquals(2, CharacterLevels.choose(0, CharacterLevels.SIZES[1] * 0.9f, 2));
        Assertions.assertEquals(1, CharacterLevels.choose(0, 0.001f, 1));
    }

    /** A character just past a line keeps its coarser level, until it is clearly past it. */
    @Test
    void testMargin() {
        final float justOver = CharacterLevels.SIZES[0] * 1.05f;
        Assertions.assertEquals(0, CharacterLevels.choose(0, justOver, 2));
        Assertions.assertEquals(1, CharacterLevels.choose(1, justOver, 2));
        Assertions.assertEquals(
                0, CharacterLevels.choose(1, CharacterLevels.SIZES[0] * CharacterLevels.MARGIN, 2));
    }

    /** Without a size, or without levels, it is drawn in full. */
    @Test
    void testUnknown() {
        Assertions.assertEquals(0, CharacterLevels.choose(2, Float.NaN, 2));
        Assertions.assertEquals(0, CharacterLevels.choose(0, 0.001f, 0));
    }
}
