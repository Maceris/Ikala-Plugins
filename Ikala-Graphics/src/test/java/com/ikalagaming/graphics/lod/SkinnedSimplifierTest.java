package com.ikalagaming.graphics.lod;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

/**
 * Tests for {@link SkinnedSimplifier}, on an open tube like a sleeve: two bones, the lower at its
 * bottom and the upper at its top, weighted by height, and a texture seam down one side.
 */
class SkinnedSimplifierTest {
    /** Around the tube. */
    private static final int SEGMENTS = 32;

    /** Up the tube. */
    private static final int RINGS = 32;

    /** The tube's radius. */
    private static final float RADIUS = 0.1f;

    /** The tube's height. */
    private static final float HEIGHT = 0.6f;

    /** The target triangle count. */
    private static final int TARGET = SEGMENTS * RINGS / 2;

    /** How far a blended weight may be from the height's. */
    private static final double WEIGHT_TOLERANCE = 0.1;

    /** How far blended texture coordinates may be from the position's. */
    private static final double UV_TOLERANCE = 0.05;

    /** Every vertex's weights add up to 1 and still follow the height. */
    @Test
    void testWeightsFollowHeight() {
        final SkinnedSimplifier.Mesh out = SkinnedSimplifier.simplify(tube(null), TARGET * 2);
        Assertions.assertTrue(out.triangleCount() <= TARGET * 2);
        Assertions.assertTrue(out.triangleCount() > 0);
        for (int v = 0; v < out.vertexCount(); ++v) {
            double sum = 0;
            double upper = 0;
            for (int b = 0; b < SkinnedSimplifier.BONES; ++b) {
                final float weight = out.weights()[v * SkinnedSimplifier.BONES + b];
                sum += weight;
                if (out.joints()[v * SkinnedSimplifier.BONES + b] == 1) {
                    upper += weight;
                }
            }
            Assertions.assertEquals(1, sum, 1e-5);
            final double y = out.vertices()[v * SkinnedSimplifier.FLOATS + 1];
            Assertions.assertEquals(y / HEIGHT, upper, WEIGHT_TOLERANCE, "vertex " + v);
        }
    }

    /** Vertices in one place are skinned alike, so the mesh doesn't open up as it bends. */
    @Test
    void testSamePlaceSameWeights() {
        final SkinnedSimplifier.Mesh out = SkinnedSimplifier.simplify(tube(null), TARGET);
        final Map<String, Integer> first = new HashMap<>();
        int shared = 0;
        for (int v = 0; v < out.vertexCount(); ++v) {
            final int at = v * SkinnedSimplifier.FLOATS;
            final String place =
                    out.vertices()[at]
                            + ","
                            + out.vertices()[at + 1]
                            + ","
                            + out.vertices()[at + 2];
            final Integer other = first.putIfAbsent(place, v);
            if (other == null) {
                continue;
            }
            ++shared;
            for (int b = 0; b < SkinnedSimplifier.BONES; ++b) {
                Assertions.assertEquals(
                        out.joints()[other * SkinnedSimplifier.BONES + b],
                        out.joints()[v * SkinnedSimplifier.BONES + b]);
                Assertions.assertEquals(
                        out.weights()[other * SkinnedSimplifier.BONES + b],
                        out.weights()[v * SkinnedSimplifier.BONES + b]);
            }
        }
        Assertions.assertTrue(shared > 0, "No two vertices in one place");
    }

    /** The open ends, where the next part would meet it, keep every vertex. */
    @Test
    void testEndsStayPut() {
        final SkinnedSimplifier.Mesh out = SkinnedSimplifier.simplify(tube(null), TARGET);
        int bottom = 0;
        int top = 0;
        final java.util.Set<String> places = new java.util.HashSet<>();
        for (int v = 0; v < out.vertexCount(); ++v) {
            final int at = v * SkinnedSimplifier.FLOATS;
            final float y = out.vertices()[at + 1];
            final String place = out.vertices()[at] + "," + y + "," + out.vertices()[at + 2];
            if (places.add(place)) {
                if (y == 0) {
                    ++bottom;
                } else if (y == HEIGHT) {
                    ++top;
                }
            }
        }
        Assertions.assertEquals(SEGMENTS, bottom);
        Assertions.assertEquals(SEGMENTS, top);
    }

    /** Normals still point out and texture coordinates still follow the surface. */
    @Test
    void testAttributes() {
        final SkinnedSimplifier.Mesh out = SkinnedSimplifier.simplify(tube(null), TARGET);
        for (int v = 0; v < out.vertexCount(); ++v) {
            final int at = v * SkinnedSimplifier.FLOATS;
            final float x = out.vertices()[at];
            final float y = out.vertices()[at + 1];
            final float z = out.vertices()[at + 2];
            final double radial = Math.sqrt(x * x + z * z);
            final double outward =
                    (out.vertices()[at + 3] * x + out.vertices()[at + 5] * z) / radial;
            Assertions.assertTrue(outward > 0.9, "normal of vertex " + v + " is " + outward);
            Assertions.assertEquals(y / HEIGHT, out.vertices()[at + 13], UV_TOLERANCE);
        }
    }

    /** Regions come through, one per triangle's corners. */
    @Test
    void testRegions() {
        final SkinnedSimplifier.Mesh out = SkinnedSimplifier.simplify(tube(7), TARGET);
        Assertions.assertNotNull(out.regions());
        Assertions.assertEquals(out.vertexCount(), out.regions().length);
        for (int region : out.regions()) {
            Assertions.assertEquals(7, region);
        }
        Assertions.assertNull(SkinnedSimplifier.simplify(tube(null), TARGET).regions());
    }

    /** A mesh already small enough comes back as it is. */
    @Test
    void testSmallEnough() {
        final SkinnedSimplifier.Mesh in = tube(null);
        Assertions.assertSame(in, SkinnedSimplifier.simplify(in, in.triangleCount()));
    }

    /**
     * Make the tube.
     *
     * @param region Every vertex's region, or null for none.
     * @return The tube.
     */
    private static SkinnedSimplifier.Mesh tube(Integer region) {
        // One more column than segments: the seam's vertices are doubled, at u 0 and 1
        final int columns = SEGMENTS + 1;
        final int vertexCount = columns * (RINGS + 1);
        final float[] vertices = new float[vertexCount * SkinnedSimplifier.FLOATS];
        final int[] joints = new int[vertexCount * SkinnedSimplifier.BONES];
        final float[] weights = new float[vertexCount * SkinnedSimplifier.BONES];
        final int[] regions = region == null ? null : new int[vertexCount];
        for (int r = 0; r <= RINGS; ++r) {
            for (int s = 0; s < columns; ++s) {
                final int v = r * columns + s;
                final double angle = 2 * Math.PI * (s % SEGMENTS) / SEGMENTS;
                final float cos = (float) Math.cos(angle);
                final float sin = (float) Math.sin(angle);
                final float height = (float) r / RINGS;
                final float[] vertex = {
                    RADIUS * cos,
                    HEIGHT * height,
                    RADIUS * sin,
                    cos,
                    0,
                    sin,
                    -sin,
                    0,
                    cos,
                    0,
                    1,
                    0,
                    (float) s / SEGMENTS,
                    height
                };
                System.arraycopy(
                        vertex,
                        0,
                        vertices,
                        v * SkinnedSimplifier.FLOATS,
                        SkinnedSimplifier.FLOATS);
                joints[v * SkinnedSimplifier.BONES] = 0;
                joints[v * SkinnedSimplifier.BONES + 1] = 1;
                weights[v * SkinnedSimplifier.BONES] = 1 - height;
                weights[v * SkinnedSimplifier.BONES + 1] = height;
                if (regions != null) {
                    regions[v] = region;
                }
            }
        }
        final int[] indices = new int[SEGMENTS * RINGS * 6];
        int i = 0;
        for (int r = 0; r < RINGS; ++r) {
            for (int s = 0; s < SEGMENTS; ++s) {
                final int a = r * columns + s;
                final int b = a + 1;
                final int c = a + columns;
                final int d = c + 1;
                // Facing out
                indices[i++] = a;
                indices[i++] = c;
                indices[i++] = b;
                indices[i++] = b;
                indices[i++] = c;
                indices[i++] = d;
            }
        }
        return new SkinnedSimplifier.Mesh(vertices, joints, weights, regions, indices);
    }
}
