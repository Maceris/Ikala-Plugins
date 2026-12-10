package com.ikalagaming.factory.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.ikalagaming.graphics.graph.MeshData;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;

/** Tests for {@link SpriteMesh}. */
class TestSpriteMesh {

    /** Opaque white. */
    private static final int WHITE = 0xFFFF_FFFF;

    /** Floats in a vertex. */
    private static final int STRIDE = MeshData.VERTEX_SIZE_IN_FLOATS;

    /** Where texture coordinates start in a vertex. */
    private static final int UV = 12;

    /**
     * A clear picture.
     *
     * @param width Its width.
     * @param height Its height.
     * @return The picture.
     */
    private static BufferedImage clear(int width, int height) {
        return new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
    }

    @Test
    void clearPictureHasNoModel() {
        assertNull(SpriteMesh.extrude(clear(16, 16)));
    }

    @Test
    void lonePixelIsACube() {
        final BufferedImage image = clear(16, 16);
        image.setRGB(3, 5, WHITE);
        final MeshData mesh = SpriteMesh.extrude(image);
        assertEquals(6 * 4, mesh.getVertexCount());
        assertEquals(6 * 6, mesh.getIndices().length);
        // Every corner samples the middle of its pixel
        for (int vertex = 0; vertex < mesh.getVertexCount(); ++vertex) {
            assertEquals(3.5f / 16, mesh.getVertexData()[vertex * STRIDE + UV], 1e-6f);
            assertEquals(5.5f / 16, mesh.getVertexData()[vertex * STRIDE + UV + 1], 1e-6f);
        }
    }

    @Test
    void neighborsHideTheFacesBetweenThem() {
        final BufferedImage image = clear(16, 16);
        image.setRGB(3, 5, WHITE);
        image.setRGB(4, 5, WHITE);
        // Two cubes, less the two faces they share
        assertEquals((12 - 2) * 4, SpriteMesh.extrude(image).getVertexCount());
    }

    @Test
    void halfClearPixelsAreLeftOut() {
        final BufferedImage image = clear(16, 16);
        image.setRGB(0, 0, 0x7FFF_FFFF);
        assertNull(SpriteMesh.extrude(image));
    }

    @Test
    void fillsTheSpanCenteredOnTheCell() {
        final BufferedImage image = clear(16, 16);
        image.setRGB(0, 0, WHITE);
        image.setRGB(15, 15, WHITE);
        final MeshData mesh = SpriteMesh.extrude(image);
        final float half = SpriteMesh.SPAN / 2;
        final float pixel = SpriteMesh.SPAN / 16;
        assertEquals(SpriteMesh.CENTER - half, mesh.getAabbMin().x(), 1e-6f);
        assertEquals(SpriteMesh.CENTER + half, mesh.getAabbMax().x(), 1e-6f);
        assertEquals(0, mesh.getAabbMin().y(), 1e-6f);
        assertEquals(SpriteMesh.SPAN, mesh.getAabbMax().y(), 1e-6f);
        assertEquals(pixel, mesh.getAabbMax().z() - mesh.getAabbMin().z(), 1e-6f);
        // The top row is at the top: pixel (0, 0) reaches y = SPAN
        float topOfFirst = 0;
        for (int vertex = 0; vertex < mesh.getVertexCount(); ++vertex) {
            final float[] data = mesh.getVertexData();
            if (data[vertex * STRIDE + UV] < 1f / 16) {
                topOfFirst = Math.max(topOfFirst, data[vertex * STRIDE + 1]);
            }
        }
        assertEquals(SpriteMesh.SPAN, topOfFirst, 1e-6f);
    }

    @Test
    void facesPointOutward() {
        final BufferedImage image = clear(4, 4);
        image.setRGB(1, 1, WHITE);
        final MeshData mesh = SpriteMesh.extrude(image);
        final float[] data = mesh.getVertexData();
        final int[] indices = mesh.getIndices();
        for (int triangle = 0; triangle < indices.length / 3; ++triangle) {
            final float[][] corner = new float[3][];
            for (int i = 0; i < 3; ++i) {
                final int at = indices[triangle * 3 + i] * STRIDE;
                corner[i] = new float[] {data[at], data[at + 1], data[at + 2]};
            }
            final float[] e1 = minus(corner[1], corner[0]);
            final float[] e2 = minus(corner[2], corner[0]);
            final float[] winding = {
                e1[1] * e2[2] - e1[2] * e2[1],
                e1[2] * e2[0] - e1[0] * e2[2],
                e1[0] * e2[1] - e1[1] * e2[0]
            };
            final int at = indices[triangle * 3] * STRIDE;
            final float[] normal = {data[at + 3], data[at + 4], data[at + 5]};
            assertEquals(
                    1,
                    Math.signum(
                            winding[0] * normal[0]
                                    + winding[1] * normal[1]
                                    + winding[2] * normal[2]),
                    "triangle " + triangle + " winds the way its normal points");
        }
    }

    /**
     * One point less another.
     *
     * @param a The first.
     * @param b The second.
     * @return a - b.
     */
    private static float[] minus(float[] a, float[] b) {
        return new float[] {a[0] - b[0], a[1] - b[1], a[2] - b[2]};
    }
}
