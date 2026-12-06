package com.ikalagaming.converter.workbench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Tests the texture graph panel's color settings: which get a picker, and what it writes. */
class ColorFieldTest {
    /** Only a single #RRGGBB color gets a picker. */
    @Test
    void testWhatIsAColor() {
        assertTrue(GraphTool.isHexColor("#808080"));
        assertTrue(GraphTool.isHexColor(" #a1B2c3 "));
        assertFalse(GraphTool.isHexColor(null));
        assertFalse(GraphTool.isHexColor("808080"));
        assertFalse(GraphTool.isHexColor("#80808"));
        assertFalse(GraphTool.isHexColor("#80808g"));
        assertFalse(GraphTool.isHexColor("0:#000000 1:#ffffff"));
    }

    /** A picked color is written back as the text the setting started as. */
    @Test
    void testRoundTrip() {
        final String hex = "#6e4e2c";
        final float[] rgb = new float[3];
        for (int c = 0; c < 3; ++c) {
            rgb[c] = Integer.parseInt(hex.substring(1 + 2 * c, 3 + 2 * c), 16) / 255f;
        }
        assertEquals(hex, GraphTool.hexOf(rgb));
        assertEquals("#00ff00", GraphTool.hexOf(new float[] {-1, 2, 0}));
    }
}
