package com.ikalagaming.graphics.gui.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.Allocations;
import com.ikalagaming.graphics.gui.IkGui;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;

/** Looking up characters of a real font, and drawing polygons, allocate nothing each frame. */
@Tag("slow")
class TextAllocationTest {
    /** Text with whitespace and pairs that are kerned. */
    private static final String TEXT = "AVATAR\tTo the\nWaves of a font";

    /** The font size. */
    private static final int SIZE = 16;

    /** The name the font is loaded under. */
    private static final String FONT = "font";

    private Context context;

    /** Skip where the allocation counts would mean nothing. */
    @BeforeAll
    static void requireMeaningfulCounts() {
        Allocations.requireMeaningfulCounts();
    }

    @BeforeEach
    void setUp() throws IOException {
        context = IkGui.createContext();
        context.io.iniFilename = null;
        try (InputStream stream = getClass().getResourceAsStream("/fonts/NotoSans.ttf")) {
            assertNotNull(stream, "Missing test font");
            assertTrue(context.io.fonts.loadFont(FONT, stream.readAllBytes()));
        }
        context.font = context.io.fonts.getFont(FONT);
    }

    @AfterEach
    void tearDown() {
        IkGui.destroyContext();
    }

    /** Every character is looked up, and each pair's kerning. */
    @Test
    void testCharacters() {
        final FontAtlas atlas = context.io.fonts;
        assertEquals(
                0,
                Allocations.perRun(
                        () -> {
                            for (int i = 0; i < TEXT.length(); ++i) {
                                atlas.charInfo(TEXT.charAt(i), SIZE);
                                if (i > 0) {
                                    atlas.getKerning(TEXT.charAt(i - 1), TEXT.charAt(i), SIZE);
                                }
                            }
                        }));
    }

    /** Filled paths and closed lines are polygons. */
    @Test
    void testPolygons() {
        final DrawList drawList = new DrawList("test");
        final float[] points = {0, 0, 10, 0, 10, 10, 5, 15, 0, 10};
        assertEquals(
                0,
                Allocations.perRun(
                        () -> {
                            drawList.clear();
                            for (int i = 0; i < 20; ++i) {
                                drawList.addPolyline(points, points.length / 2, -1, true, 2);
                            }
                        }));
    }
}
