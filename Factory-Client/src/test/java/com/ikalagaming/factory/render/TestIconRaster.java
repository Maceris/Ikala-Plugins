package com.ikalagaming.factory.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.benchmark.BlockMeshes;
import com.ikalagaming.graphics.graph.MeshData;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.util.List;

/** Tests for {@link IconRaster}. */
class TestIconRaster {

    /** The icon size the tests draw at. */
    private static final int SIZE = 64;

    /** Opaque white. */
    private static final int WHITE = 0xFFFF_FFFF;

    /**
     * A box within a cell.
     *
     * @param minY Its bottom.
     * @param maxY Its top.
     * @return The mesh.
     */
    private static MeshData box(float minY, float maxY) {
        return BlockMeshes.box(new float[] {0, minY, 0}, new float[] {1, maxY, 1}, null);
    }

    /**
     * A part covering a whole mesh.
     *
     * @param mesh The mesh.
     * @param texture Its texture, or null.
     * @param color Its color without one.
     * @return The part.
     */
    private static IconRaster.Part whole(MeshData mesh, BufferedImage texture, int color) {
        return new IconRaster.Part(mesh, 0, mesh.getIndices().length / 3, texture, color, false);
    }

    /**
     * A pixel's alpha.
     *
     * @param icon The picture.
     * @param x Across.
     * @param y Down.
     * @return Its alpha, 0 to 255.
     */
    private static int alpha(int[] icon, int x, int y) {
        return icon[y * SIZE + x] >>> 24;
    }

    /**
     * A pixel's red.
     *
     * @param icon The picture.
     * @param x Across.
     * @param y Down.
     * @return Its red, 0 to 255.
     */
    private static int red(int[] icon, int x, int y) {
        return icon[y * SIZE + x] >> 16 & 0xFF;
    }

    /** A cube fills the middle, leaves the corners clear, and shades each side it shows. */
    @Test
    void testCubeSides() {
        final int[] icon = IconRaster.draw(List.of(whole(box(0, 1), null, WHITE)), SIZE);
        assertEquals(SIZE * SIZE, icon.length);
        assertEquals(0, alpha(icon, 0, 0), "Corners are clear");
        assertEquals(0, alpha(icon, SIZE - 1, SIZE - 1), "Corners are clear");
        // The top in the upper middle, the south side lower left, the east side lower right
        assertEquals(255, alpha(icon, SIZE / 2, SIZE / 4));
        assertEquals(Math.round(255 * IconRaster.UP_LIGHT), red(icon, SIZE / 2, SIZE / 4));
        assertEquals(Math.round(255 * IconRaster.Z_LIGHT), red(icon, SIZE * 3 / 10, SIZE * 2 / 3));
        assertEquals(Math.round(255 * IconRaster.X_LIGHT), red(icon, SIZE * 7 / 10, SIZE * 2 / 3));
    }

    /** A cell fills the picture the same whatever the model, so a slab is lower than a cube. */
    @Test
    void testSlabSitsLow() {
        final int[] cube = IconRaster.draw(List.of(whole(box(0, 1), null, WHITE)), SIZE);
        final int[] slab = IconRaster.draw(List.of(whole(box(0, 0.5f), null, WHITE)), SIZE);
        assertEquals(255, alpha(cube, SIZE / 2, SIZE / 8));
        assertEquals(0, alpha(slab, SIZE / 2, SIZE / 8), "The slab's top is lower");
        assertEquals(255, alpha(slab, SIZE / 2, SIZE * 7 / 8), "Both reach the bottom");
        assertEquals(255, alpha(cube, SIZE / 2, SIZE * 7 / 8));
    }

    /** Texels see-through enough are holes, and textures color the faces. */
    @Test
    void testTextures() {
        final BufferedImage clear = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);
        final int[] none = IconRaster.draw(List.of(whole(box(0, 1), clear, WHITE)), SIZE);
        for (int pixel : none) {
            assertEquals(0, pixel, "A see-through texture draws nothing");
        }
        final BufferedImage red = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 2; ++y) {
            for (int x = 0; x < 2; ++x) {
                red.setRGB(x, y, 0xFFFF_0000);
            }
        }
        final int[] icon = IconRaster.draw(List.of(whole(box(0, 1), red, WHITE)), SIZE);
        assertEquals(0xFFFF_0000, icon[SIZE / 4 * SIZE + SIZE / 2], "The top, unshaded");
    }

    /** Nearer faces hide farther ones, whichever is drawn first. */
    @Test
    void testDepth() {
        final IconRaster.Part low = whole(box(0, 0.5f), null, 0xFF00_00FF);
        final IconRaster.Part high = whole(box(0.5f, 1), null, 0xFF00_FF00);
        final int[] first = IconRaster.draw(List.of(low, high), SIZE);
        final int[] second = IconRaster.draw(List.of(high, low), SIZE);
        for (int i = 0; i < first.length; ++i) {
            assertEquals(first[i], second[i], "The order parts are drawn in doesn't matter");
        }
        // The top face is the upper box's
        assertEquals(0xFF00_FF00, first[SIZE / 4 * SIZE + SIZE / 2]);
    }

    /** Edges are smoothed: some pixel along the outline is partly covered. */
    @Test
    void testSmoothEdges() {
        final int[] icon = IconRaster.draw(List.of(whole(box(0, 1), null, WHITE)), SIZE);
        boolean partial = false;
        for (int pixel : icon) {
            final int alpha = pixel >>> 24;
            partial |= alpha > 0 && alpha < 255;
        }
        assertTrue(partial);
    }

    /** Light blends the axes' lights by how much a face points along each. */
    @Test
    void testLight() {
        assertEquals(IconRaster.UP_LIGHT, IconRaster.light(0, 1, 0), 1e-6);
        assertEquals(IconRaster.DOWN_LIGHT, IconRaster.light(0, -2, 0), 1e-6);
        assertEquals(IconRaster.X_LIGHT, IconRaster.light(-1, 0, 0), 1e-6);
        assertEquals(IconRaster.Z_LIGHT, IconRaster.light(0, 0, 3), 1e-6);
        assertEquals(
                (IconRaster.UP_LIGHT + IconRaster.Z_LIGHT) / 2, IconRaster.light(0, 1, 1), 1e-6);
        assertEquals(IconRaster.UP_LIGHT, IconRaster.light(0, 0, 0), 1e-6);
    }

    /** Coordinates past the edges wrap when repeating, and clamp otherwise. */
    @Test
    void testSample() {
        final BufferedImage texture = new BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB);
        texture.setRGB(0, 0, 0xFF11_1111);
        texture.setRGB(1, 0, 0xFF22_2222);
        assertEquals(0xFF11_1111, IconRaster.sample(texture, 0.25f, 0.5f, false));
        assertEquals(0xFF22_2222, IconRaster.sample(texture, 1.25f, 0.5f, false));
        assertEquals(0xFF11_1111, IconRaster.sample(texture, 1.25f, 0.5f, true));
        assertEquals(0xFF22_2222, IconRaster.sample(texture, -0.25f, 0.5f, true));
        assertEquals(0xFF11_1111, IconRaster.sample(texture, -0.25f, 0.5f, false));
    }

    /** An icon needs some size. */
    @Test
    void testBadSize() {
        assertThrows(IllegalArgumentException.class, () -> IconRaster.draw(List.of(), 0));
    }

    @Test
    void pictureKeepsPixelsSharpAndCentered() {
        // Two pixels wide, one tall: red then clear
        final BufferedImage image = new BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, 0xFFFF_0000);
        final int[] icon = IconRaster.picture(image, 8);
        // Each pixel is 4 icon pixels wide, and the strip 4 tall in the middle rows
        assertEquals(0, icon[1 * 8], "above the strip");
        assertEquals(0xFFFF_0000, icon[2 * 8], "left edge of the strip");
        assertEquals(0xFFFF_0000, icon[5 * 8 + 3], "last red column");
        assertEquals(0, icon[5 * 8 + 4], "the clear pixel");
        assertEquals(0, icon[6 * 8], "below the strip");
    }

    @Test
    void pictureNeedsASize() {
        final BufferedImage image = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        assertThrows(IllegalArgumentException.class, () -> IconRaster.picture(image, 0));
    }
}
