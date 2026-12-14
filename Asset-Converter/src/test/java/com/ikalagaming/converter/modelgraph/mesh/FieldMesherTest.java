package com.ikalagaming.converter.modelgraph.mesh;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.converter.modelgraph.field.Aabb;
import com.ikalagaming.converter.modelgraph.field.Operations;
import com.ikalagaming.converter.modelgraph.field.Primitives;
import com.ikalagaming.converter.modelgraph.field.Sdf;
import com.ikalagaming.graphics.asset.SlotSection;
import com.ikalagaming.graphics.graph.MeshData;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Tests meshing fields. */
class FieldMesherTest {
    /** The slots. */
    private static final List<String> SLOTS = List.of("fur", "claw");

    /** Floats a vertex takes. */
    private static final int STRIDE = MeshData.VERTEX_SIZE_IN_FLOATS;

    /** A ball meshes closed, near its surface, with normals outward, and reducing cuts it down. */
    @Test
    void testBall() {
        final Sdf ball = new Primitives.Sphere(new double[] {0.1, 0.2, 0.3}, 0.05, "");
        final FieldMesher.Result full =
                FieldMesher.mesh(ball, SLOTS, new FieldMesher.Settings(0.004, List.of(), 0));
        final FieldMesher.Result reduced =
                FieldMesher.mesh(ball, SLOTS, new FieldMesher.Settings(0.004, List.of(), 0.001));
        for (FieldMesher.Result result : List.of(full, reduced)) {
            assertClosed(result.data());
            final float[] v = result.data().getVertexData();
            final int[] indices = result.data().getIndices();
            for (int i : indices) {
                final double d = ball.distance(v[i * STRIDE], v[i * STRIDE + 1], v[i * STRIDE + 2]);
                assertTrue(Math.abs(d) < 0.0015, "a vertex " + d + " m off the surface");
                // The normal points away from the middle
                final double out =
                        (v[i * STRIDE] - 0.1) * v[i * STRIDE + 3]
                                + (v[i * STRIDE + 1] - 0.2) * v[i * STRIDE + 4]
                                + (v[i * STRIDE + 2] - 0.3) * v[i * STRIDE + 5];
                assertTrue(out > 0);
            }
            assertEquals(
                    List.of(
                            new SlotSection.Slot("fur", 0, triangles(result)),
                            new SlotSection.Slot("claw", triangles(result), 0)),
                    result.slots());
        }
        assertTrue(
                triangles(reduced) * 2 < triangles(full),
                triangles(reduced) + " of " + triangles(full));
        // About the ball's area in cells
        final double cells = 4 * Math.PI * 0.05 * 0.05 / (0.004 * 0.004);
        assertTrue(
                Math.abs(full.surfaceCells() - cells) < cells * 0.5,
                full.surfaceCells() + " cells");
    }

    /** A claw keeps its tip to within the spacing, finer in a finer box, and closed either way. */
    @Test
    void testClawTip() {
        final Sdf claw =
                Primitives.cone(
                        new double[3],
                        new double[] {0, 1, 0},
                        0.05,
                        0.006,
                        0,
                        0,
                        new double[] {0, 0, 1},
                        "claw");
        final double coarse = 0.002;
        final FieldMesher.Result plain =
                FieldMesher.mesh(
                        claw, SLOTS, new FieldMesher.Settings(coarse, List.of(), coarse / 4));
        assertClosed(plain.data());
        assertTrue(top(plain) > 0.05 - coarse, "the tip is at " + top(plain));
        final double fine = 0.0004;
        final FieldMesher.Result finer =
                FieldMesher.mesh(
                        claw,
                        SLOTS,
                        new FieldMesher.Settings(
                                coarse,
                                List.of(
                                        new FieldMesher.Finer(
                                                Aabb.of(
                                                        new double[] {-0.004, 0.04, -0.004},
                                                        new double[] {0.004, 0.052, 0.004}),
                                                fine)),
                                coarse / 4));
        assertClosed(finer.data());
        assertTrue(top(finer) > 0.05 - fine * 2, "the tip is at " + top(finer));
        assertTrue(top(finer) < 0.05 + fine, "the tip is at " + top(finer));
        // Every triangle is the claw's
        assertEquals(0, finer.slots().getFirst().triangleCount());
        // A hooked claw meshes closed too
        final Sdf hook =
                Primitives.cone(
                        new double[3],
                        new double[] {0, 1, 0},
                        0.05,
                        0.006,
                        0.0005,
                        120,
                        new double[] {0, 0, 1},
                        "claw");
        assertClosed(
                FieldMesher.mesh(
                                hook,
                                SLOTS,
                                new FieldMesher.Settings(coarse, List.of(), coarse / 4))
                        .data());
    }

    /** Each triangle takes the slot of the shape it belongs to, and the result stays closed. */
    @Test
    void testSlots() {
        final Sdf toe =
                new Operations.Combined(
                        Operations.Blend.UNION,
                        new Primitives.Capsule(
                                new double[3], new double[] {0, 0.04, 0}, 0.01, 0.008, "fur"),
                        Primitives.cone(
                                new double[] {0, 0.04, 0},
                                new double[] {0, 1, 0},
                                0.02,
                                0.006,
                                0,
                                60,
                                new double[] {0, 0, 1},
                                "claw"),
                        0.004);
        final FieldMesher.Result result =
                FieldMesher.mesh(toe, SLOTS, new FieldMesher.Settings(0.002, List.of(), 0.0005));
        assertClosed(result.data());
        final SlotSection.Slot fur = result.slots().get(0);
        final SlotSection.Slot claw = result.slots().get(1);
        assertTrue(fur.triangleCount() > 0 && claw.triangleCount() > 0);
        assertEquals(fur.triangleCount(), claw.firstTriangle());
        assertEquals(triangles(result), fur.triangleCount() + claw.triangleCount());
        // Claw triangles sit above the toe
        final float[] v = result.data().getVertexData();
        final int[] indices = result.data().getIndices();
        for (int t = claw.firstTriangle(); t < triangles(result); ++t) {
            assertTrue(v[indices[t * 3] * STRIDE + 1] > 0.03);
        }
    }

    /** Settings that can't mesh are refused. */
    @Test
    void testRefused() {
        final Sdf ball = new Primitives.Sphere(new double[3], 0.05, "");
        assertThrows(
                IllegalArgumentException.class, () -> new FieldMesher.Settings(0, List.of(), 0));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new FieldMesher.Settings(
                                0.002,
                                List.of(new FieldMesher.Finer(Aabb.around(0, 0, 0, 0.01), 0.004)),
                                0));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        FieldMesher.mesh(
                                ball, SLOTS, new FieldMesher.Settings(0.000_01, List.of(), 0)));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        FieldMesher.mesh(
                                new Primitives.Sphere(new double[3], 0.05, "gold"),
                                SLOTS,
                                new FieldMesher.Settings(0.01, List.of(), 0)));
    }

    /**
     * How many triangles a result has.
     *
     * @param result The result.
     * @return The count.
     */
    private static int triangles(FieldMesher.Result result) {
        return result.data().getIndices().length / 3;
    }

    /**
     * The highest y of any vertex a triangle uses.
     *
     * @param result The result.
     * @return The y.
     */
    private static double top(FieldMesher.Result result) {
        final float[] v = result.data().getVertexData();
        double top = Double.NEGATIVE_INFINITY;
        for (int i : result.data().getIndices()) {
            top = Math.max(top, v[i * STRIDE + 1]);
        }
        return top;
    }

    /**
     * Check every edge has a partner running the other way, by vertex index.
     *
     * @param mesh The mesh.
     */
    private static void assertClosed(MeshData mesh) {
        final int[] indices = mesh.getIndices();
        assertTrue(indices.length > 0);
        final Map<Long, Integer> edges = new HashMap<>();
        for (int t = 0; t < indices.length; t += 3) {
            for (int e = 0; e < 3; ++e) {
                final long a = indices[t + e];
                final long b = indices[t + (e + 1) % 3];
                edges.merge(a << 32 | b, 1, Integer::sum);
            }
        }
        for (Map.Entry<Long, Integer> edge : edges.entrySet()) {
            final long a = edge.getKey() >>> 32;
            final long b = edge.getKey() & 0xffffffffL;
            assertEquals(
                    edge.getValue(),
                    edges.getOrDefault(b << 32 | a, 0),
                    "edge " + a + " > " + b + " has no partner");
        }
    }
}
