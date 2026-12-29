package com.ikalagaming.graphics.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.gui.data.DrawList;
import com.ikalagaming.graphics.gui.data.FontAtlas;
import com.ikalagaming.graphics.gui.data.FontMetrics;
import com.ikalagaming.graphics.gui.util.Color;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Tests for the vertical font metrics, and the text baseline that uses them. */
class IkGuiFontMetricsTest extends IkGuiHeadless {
    /**
     * NotoSans units per em, and its ascender and descender in those units, from the hhea table.
     */
    private static final float UNITS_PER_EM = 1000.0f;

    private static final float ASCENDER = 1069.0f;
    private static final float DESCENDER = -293.0f;

    private static final int FONT_SIZE = 16;

    /** The height of a line in pixels, for a font size. */
    private float linePixels(int fontSize) {
        return fontSize * (float) context.dpiScaleScreen / context.dpiScaleFont;
    }

    /**
     * The size of an em in pixels, for a font size. The font size is the line height, which is the
     * font's ascent plus its descent, so the em is smaller.
     */
    private float emPixels(int fontSize) {
        return linePixels(fontSize) * UNITS_PER_EM / (ASCENDER - DESCENDER);
    }

    @Test
    void testNoFontHasNoMetrics() {
        assertNull(IkGuiInternal.getFontMetrics());
        assertNull(context.io.fonts.getFontMetrics("Missing", FONT_SIZE));
    }

    @Test
    void testMetricsMatchTheFont() throws IOException {
        loadTestFont();
        final FontMetrics metrics = IkGuiInternal.getFontMetrics();
        assertNotNull(metrics);
        final float em = emPixels(FONT_SIZE);
        // FreeType rounds the scaled values to whole pixels
        assertEquals(ASCENDER / UNITS_PER_EM * em, metrics.ascent(), 1.0f);
        assertEquals(DESCENDER / UNITS_PER_EM * em, metrics.descent(), 1.0f);
        assertTrue(metrics.lineGap() >= 0.0f);
        assertSame(metrics, context.io.fonts.getFontMetrics("NotoSans", FONT_SIZE));
    }

    @Test
    void testMetricsArePerSize() throws IOException {
        loadTestFont();
        final FontAtlas atlas = context.io.fonts;
        final FontMetrics small = atlas.getFontMetrics(FONT_SIZE);
        final FontMetrics large = atlas.getFontMetrics(FONT_SIZE * 2);
        // Cached, so the same size gives the same instance
        assertSame(small, atlas.getFontMetrics(FONT_SIZE));
        assertEquals(small.ascent() * 2, large.ascent(), 2.0f);
        assertEquals(small.descent() * 2, large.descent(), 2.0f);
    }

    @Test
    void testFallbackFontMetrics() throws IOException {
        loadTestFont();
        context.font = null;
        context.fontFallbacks.clear();
        assertNull(context.io.fonts.getFontMetrics(FONT_SIZE));
        IkGui.setFontFallbacks("NotoSans");
        assertSame(
                context.io.fonts.getFontMetrics("NotoSans", FONT_SIZE),
                context.io.fonts.getFontMetrics(FONT_SIZE));
    }

    /**
     * The quads drawn for some text.
     *
     * @param text The text.
     * @param posY The top of the text.
     * @return The quad of every glyph, without the spaces.
     */
    private static List<DrawnShape> glyphs(String text, float posY) {
        final DrawList drawList = new DrawList("Test");
        drawList.addText(FONT_SIZE, 10, posY, Color.WHITE, text);
        drawList.prepareForRender();
        return DrawnShape.of(drawList).stream()
                .filter(shape -> shape.type() == DrawList.ElementType.TEXT)
                .toList();
    }

    private FontAtlas.CharInfo glyphInfo(char character) {
        return context.io.fonts.getFontMapInfo(character, FONT_SIZE).orElseThrow();
    }

    /**
     * Draw text, and find the baseline of each glyph from its quad and bearing.
     *
     * @param text The text, without spaces so that every character has a quad.
     * @param posY The top of the text.
     * @return The baseline of every glyph.
     */
    private List<Float> glyphBaselines(String text, float posY) {
        final List<DrawnShape> glyphs = glyphs(text, posY);
        assertEquals(text.length(), glyphs.size());
        final List<Float> baselines = new ArrayList<>();
        for (int i = 0; i < text.length(); ++i) {
            baselines.add(glyphs.get(i).points()[1] + glyphInfo(text.charAt(i)).bearingY);
        }
        return baselines;
    }

    @Test
    void testBaselineIsTheSameForAnyText() throws IOException {
        loadTestFont();
        final FontMetrics metrics = IkGuiInternal.getFontMetrics();
        final float lineHeight = IkGuiInternal.getFontSize();
        final float expected = 100 + (float) Math.floor(metrics.baselineOffset(lineHeight));

        final List<Float> baselines = new ArrayList<>();
        // Short letters only, capitals and descenders, and accents
        baselines.addAll(glyphBaselines("ace", 100));
        baselines.addAll(glyphBaselines("Abc", 100));
        baselines.addAll(glyphBaselines("gjpqy", 100));
        baselines.addAll(glyphBaselines("ÁÉÍ", 100));
        for (float baseline : baselines) {
            assertEquals(expected, baseline, 0.001f);
        }
        // Descenders stay inside the line
        assertTrue(expected - metrics.descent() <= 100 + lineHeight + 1.0f);
    }

    /**
     * The top and bottom of every glyph's quad.
     *
     * @param text The text, without spaces so that every character has a quad.
     * @param posY The top of the text.
     * @return The smallest top and the largest bottom.
     */
    private float[] glyphExtent(String text, float posY) {
        final List<DrawnShape> glyphs = glyphs(text, posY);
        assertEquals(text.length(), glyphs.size());
        float top = Float.MAX_VALUE;
        float bottom = -Float.MAX_VALUE;
        for (int i = 0; i < text.length(); ++i) {
            final float quadMinY = glyphs.get(i).points()[1];
            top = Math.min(top, quadMinY);
            bottom = Math.max(bottom, quadMinY + glyphInfo(text.charAt(i)).height);
        }
        return new float[] {top, bottom};
    }

    @Test
    void testGlyphsFitInTheLine() throws IOException {
        loadTestFont();
        final float lineHeight = IkGuiInternal.getFontSize();
        // Capitals with accents reach the highest, and descenders the lowest
        final float[] extent = glyphExtent("ÁÉÍgjpqy", 100);
        assertTrue(extent[0] >= 100, "Glyph tops are inside the line, was " + extent[0]);
        assertTrue(
                extent[1] <= 100 + lineHeight,
                "Glyph bottoms are inside the line, was " + extent[1]);
    }

    @Test
    void testCapitalsAreNearTheMiddleOfTheLine() throws IOException {
        loadTestFont();
        final float lineHeight = IkGuiInternal.getFontSize();
        // A capital without descenders or accents, whose middle should be close to the line's
        final float[] extent = glyphExtent("H", 100);
        final float middle = (extent[0] + extent[1]) / 2;
        // The descent sits below, so capitals are a little above the middle, but not by much
        assertEquals(100 + lineHeight / 2, middle, lineHeight * 0.2f);
    }

    @Test
    void testTextIsLaidOutByAdvance() throws IOException {
        loadTestFont();
        final String text = "Wa b";
        final int width = new DrawList("Test").addText(FONT_SIZE, 10, 100, Color.WHITE, text);

        final FontAtlas.CharInfo[] infos = new FontAtlas.CharInfo[text.length()];
        float expectedWidth = 0;
        for (int i = 0; i < text.length(); ++i) {
            infos[i] = glyphInfo(text.charAt(i));
            expectedWidth += infos[i].advance;
        }
        // NotoSans has no kerning table, so the width is just the advances
        assertEquals((int) Math.ceil(expectedWidth), width);
        assertEquals(
                (float) Math.ceil(expectedWidth), DrawList.calcTextWidth(FONT_SIZE, text), 0.001f);

        // Each glyph starts at the pen position plus its bearing, and the space has no quad
        final List<DrawnShape> glyphs = glyphs(text, 100);
        assertEquals(3, glyphs.size());
        float penX = 10;
        int glyph = 0;
        for (FontAtlas.CharInfo info : infos) {
            if (info.width > 0) {
                assertEquals(
                        (float) Math.floor(penX + 0.5f) + info.bearingX,
                        glyphs.get(glyph++).points()[0],
                        0.001f,
                        "Glyph '" + info.value + "'");
            }
            penX += info.advance;
        }

        // The cursor offsets match the pen positions
        final float[] offsets = DrawList.calcTextOffsets(FONT_SIZE, text, 0, text.length());
        float pen = 0;
        for (int i = 0; i < text.length(); ++i) {
            pen += infos[i].advance;
            assertEquals((float) Math.ceil(pen), offsets[i + 1], 0.001f);
        }
    }

    @Test
    void testFontAtlasShowsMetrics() throws IOException {
        loadTestFont();
        frames(
                2,
                window(
                        "Fonts",
                        10,
                        10,
                        600,
                        600,
                        () -> {
                            IkGui.showFontAtlas(context.io.fonts);
                            assertTrue(IkGui.getCursorPosY() > 100, "Nothing about the fonts");
                            IkGui.textLink("A link with descenders gjpqy");
                        }));
    }
}
