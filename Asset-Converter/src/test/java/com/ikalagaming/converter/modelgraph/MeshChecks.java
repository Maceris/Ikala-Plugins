package com.ikalagaming.converter.modelgraph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.graph.MeshData;

import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;

/** Checks and measures of the meshes model graphs make. */
public final class MeshChecks {
    /** Floats a vertex takes. */
    private static final int STRIDE = MeshData.VERTEX_SIZE_IN_FLOATS;

    /** Where a vertex's normal starts. */
    private static final int NORMAL = 3;

    /** Positions closer than one over this, in meters, are the same corner. */
    private static final float POSITION_SCALE = 1 << 16;

    /** Static methods only. */
    private MeshChecks() {}

    /**
     * Check a mesh is closed, every edge used once each way by vertex index: its triangles share
     * their vertices.
     *
     * @param mesh The mesh.
     */
    public static void assertClosed(MeshData mesh) {
        final Integer[] corners = new Integer[mesh.getVertexCount()];
        for (int i = 0; i < corners.length; ++i) {
            corners[i] = i;
        }
        assertEdgesPaired(mesh, corners);
    }

    /**
     * Check a mesh is closed, every edge used once each way by position, and winds as {@link
     * #assertWinding} checks: its triangles may have vertices of their own.
     *
     * @param mesh The mesh.
     */
    public static void assertWatertight(MeshData mesh) {
        assertWinding(mesh);
        final float[] v = mesh.getVertexData();
        final String[] corners = new String[mesh.getVertexCount()];
        for (int i = 0; i < corners.length; ++i) {
            final int at = i * STRIDE;
            corners[i] =
                    Math.round(v[at] * POSITION_SCALE)
                            + " "
                            + Math.round(v[at + 1] * POSITION_SCALE)
                            + " "
                            + Math.round(v[at + 2] * POSITION_SCALE);
        }
        assertEdgesPaired(mesh, corners);
    }

    /**
     * Check every edge has a partner running the other way.
     *
     * @param mesh The mesh.
     * @param corners What each vertex counts as; vertices with equal ones are one corner.
     */
    private static void assertEdgesPaired(MeshData mesh, Object[] corners) {
        record Edge(Object from, Object to) {}
        final int[] indices = mesh.getIndices();
        assertTrue(indices.length > 0, "no triangles");
        final Map<Edge, Integer> edges = new HashMap<>();
        for (int t = 0; t < indices.length; t += 3) {
            for (int e = 0; e < 3; ++e) {
                final Object from = corners[indices[t + e]];
                final Object to = corners[indices[t + (e + 1) % 3]];
                edges.merge(new Edge(from, to), 1, Integer::sum);
            }
        }
        edges.forEach(
                (edge, count) ->
                        assertEquals(
                                count,
                                edges.getOrDefault(new Edge(edge.to(), edge.from()), 0),
                                edge + " has no partner"));
    }

    /**
     * Check every triangle winds counter-clockwise seen from where its vertices' normals point on
     * average.
     *
     * @param mesh The mesh.
     */
    public static void assertWinding(MeshData mesh) {
        final float[] v = mesh.getVertexData();
        final int[] indices = mesh.getIndices();
        assertTrue(indices.length > 0, "no triangles");
        for (int t = 0; t < indices.length; t += 3) {
            final Vector3f normal = new Vector3f();
            for (int e = 0; e < 3; ++e) {
                final int at = indices[t + e] * STRIDE + NORMAL;
                normal.add(v[at], v[at + 1], v[at + 2]);
            }
            assertTrue(
                    cross(v, indices, t).dot(normal) > 0,
                    "triangle " + t / 3 + " winds against its normals");
        }
    }

    /**
     * A mesh's surface area.
     *
     * @param mesh The mesh.
     * @return The area in square meters.
     */
    public static double area(MeshData mesh) {
        final float[] v = mesh.getVertexData();
        final int[] indices = mesh.getIndices();
        double area = 0;
        for (int t = 0; t < indices.length; t += 3) {
            area += cross(v, indices, t).length() / 2.0;
        }
        return area;
    }

    /**
     * The cross product of a triangle's sides: out the way it winds, twice its area long.
     *
     * @param v The vertex data.
     * @param indices The triangles.
     * @param t Where the triangle's indices start.
     * @return The product.
     */
    private static Vector3f cross(float[] v, int[] indices, int t) {
        final int a = indices[t] * STRIDE;
        final int b = indices[t + 1] * STRIDE;
        final int c = indices[t + 2] * STRIDE;
        final Vector3f corner = new Vector3f(v[a], v[a + 1], v[a + 2]);
        final Vector3f ab = new Vector3f(v[b], v[b + 1], v[b + 2]).sub(corner);
        final Vector3f ac = new Vector3f(v[c], v[c + 1], v[c + 2]).sub(corner);
        return ab.cross(ac);
    }
}
