package com.ikalagaming.factory.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.graphics.graph.MeshData;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;

/** Tests for {@link CrackOverlay}. */
class TestCrackOverlay {

    /** The cracks are pixels in the texture, each once, and every stage shows more of them. */
    @Test
    void testCracks() {
        final List<Integer> order = CrackOverlay.crackOrder();
        assertEquals(order.size(), new HashSet<>(order).size());
        assertTrue(order.size() > 20, "Too few crack pixels: " + order.size());
        for (int pixel : order) {
            assertTrue(pixel >= 0 && pixel < CrackOverlay.SIZE * CrackOverlay.SIZE);
        }
        int before = 0;
        for (int stage = 0; stage < CrackOverlay.STAGES; ++stage) {
            final int shown = CrackOverlay.shownBy(stage, order.size());
            assertTrue(shown > before);
            before = shown;
        }
        assertEquals(order.size(), before);
    }

    /**
     * A box per box of the shape, just outside it, with texture coordinates from the place in the
     * block: a bottom slab's sides show the lower half of the texture.
     */
    @Test
    void testMesh() {
        final MeshData full = CrackOverlay.mesh(BlockShape.FULL);
        assertEquals(24, full.getVertexCount());
        assertTrue(full.getAabbMin().x < 0 && full.getAabbMax().y > 1);
        final MeshData slab = CrackOverlay.mesh(BlockShape.of(0, 0, 0, 16, 8, 16));
        final float[] vertices = slab.getVertexData();
        float lowestV = 1;
        for (int v = 0; v < slab.getVertexCount(); ++v) {
            final float u = vertices[v * 14 + 12];
            final float t = vertices[v * 14 + 13];
            assertTrue(u >= 0 && u <= 1 && t >= 0 && t <= 1);
            // A side face: the normal is level
            if (vertices[v * 14 + 4] == 0) {
                lowestV = Math.min(lowestV, t);
            }
        }
        assertEquals(0.5f, lowestV, 1e-6f, "Side faces show the texture's lower half");
    }
}
