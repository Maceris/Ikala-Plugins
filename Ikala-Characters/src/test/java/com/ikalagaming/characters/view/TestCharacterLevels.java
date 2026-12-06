package com.ikalagaming.characters.view;

import com.ikalagaming.characters.gltf.ImportedCharacter;

import org.joml.Vector3f;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;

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

    /** A plain part averages to its material's color, its tint multiplied in through red. */
    @Test
    void testAverageLook() {
        ImportedCharacter.Part part =
                new ImportedCharacter.Part(
                        "quad",
                        new float[] {
                            0, 0, 0, 0, 0, 1, 1, 0, 0, 0, 1, 0, 0, 0,
                            1, 0, 0, 0, 0, 1, 1, 0, 0, 0, 1, 0, 1, 0,
                            0, 1, 0, 0, 0, 1, 1, 0, 0, 0, 1, 0, 0, 1
                        },
                        new int[12],
                        new float[] {1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0},
                        new int[] {0, 1, 2},
                        0,
                        new Vector3f(),
                        new Vector3f(1, 1, 0));
        ImportedCharacter.MaterialData material =
                new ImportedCharacter.MaterialData(
                        "plain", new float[] {0.5f, 0.25f, 1, 1}, -1, 0, 0.7f);
        float[] average = new float[4];
        CharacterLevels.averageLook(
                part,
                0,
                new CharacterLevels.Look(
                        List.of(material), List.of(), null, null, new float[] {Float.NaN, 0, 0}),
                average);
        Assertions.assertArrayEquals(new float[] {0.5f, 0.25f, 1, 0.7f}, average, 1e-6f);
        // Red tint slot 0 at full: green and blue go to 0
        CharacterLevels.averageLook(
                part,
                0,
                new CharacterLevels.Look(
                        List.of(material),
                        List.of(),
                        List.of(new int[] {0, -1, -1, -1}),
                        null,
                        new float[] {1, 0, 0}),
                average);
        Assertions.assertArrayEquals(new float[] {0.5f, 0, 0, 0.7f}, average, 1e-6f);
    }
}
