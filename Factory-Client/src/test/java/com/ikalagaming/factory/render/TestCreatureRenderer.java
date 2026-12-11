package com.ikalagaming.factory.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.sim.Body;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.graphics.graph.MeshData;

import org.junit.jupiter.api.Test;

/** Tests for {@link CreatureRenderer}'s boxes. */
class TestCreatureRenderer {

    /** Floats per vertex. */
    private static final int STRIDE = 14;

    /**
     * A creature's box is its collision box from its feet: six faces with outward normals, wound
     * counterclockwise from outside.
     */
    @Test
    void testBoxMesh() {
        final Body body = new Body(Fixed.ONE / 4, Fixed.ONE * 3 / 4, Fixed.ONE / 2);
        final MeshData mesh = CreatureRenderer.boxMesh(body);
        assertEquals(24, mesh.getVertexCount());
        assertEquals(36, mesh.getIndices().length);
        assertEquals(-0.25f, mesh.getAabbMin().x());
        assertEquals(0, mesh.getAabbMin().y());
        assertEquals(0.25f, mesh.getAabbMax().z());
        assertEquals(0.75f, mesh.getAabbMax().y());
        final float[] v = mesh.getVertexData();
        final int[] indices = mesh.getIndices();
        for (int t = 0; t < indices.length; t += 3) {
            final float[][] p = new float[3][];
            for (int k = 0; k < 3; ++k) {
                final int at = indices[t + k] * STRIDE;
                p[k] = new float[] {v[at], v[at + 1], v[at + 2]};
            }
            final int n = indices[t] * STRIDE + 3;
            // The triangle's own normal, by the right hand rule, points the way the stored one does
            final float[] a = {p[1][0] - p[0][0], p[1][1] - p[0][1], p[1][2] - p[0][2]};
            final float[] b = {p[2][0] - p[0][0], p[2][1] - p[0][1], p[2][2] - p[0][2]};
            final float[] cross = {
                a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]
            };
            final float facing = cross[0] * v[n] + cross[1] * v[n + 1] + cross[2] * v[n + 2];
            assertTrue(facing > 0, "triangle " + t / 3 + " faces its normal");
            // The normal points out from the box's middle
            final float out =
                    (p[0][0]) * v[n] + (p[0][1] - 0.375f) * v[n + 1] + (p[0][2]) * v[n + 2];
            assertTrue(out > 0, "triangle " + t / 3 + " faces out");
        }
    }
}
