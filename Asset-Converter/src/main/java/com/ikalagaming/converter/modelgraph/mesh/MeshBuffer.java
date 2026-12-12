package com.ikalagaming.converter.modelgraph.mesh;

import com.ikalagaming.graphics.graph.MeshData;

import lombok.NonNull;

import java.util.Arrays;

/** Vertices and triangles being gathered for one slot, in {@link MeshData}'s vertex layout. */
final class MeshBuffer {
    /** Floats per vertex. */
    static final int STRIDE = MeshData.VERTEX_SIZE_IN_FLOATS;

    /** The vertices so far. */
    private float[] vertices = new float[STRIDE * 16];

    /** How many vertices there are. */
    private int vertexCount;

    /** The indices so far, three per triangle. */
    private int[] indices = new int[24];

    /** How many indices there are. */
    private int indexCount;

    /**
     * Add a vertex.
     *
     * @param position Its position, in meters.
     * @param normal Its normal.
     * @param tangent Its tangent, along u.
     * @param bitangent Its bitangent.
     * @param uv Its texture coordinates.
     * @return Its index.
     */
    int vertex(
            double @NonNull [] position,
            double @NonNull [] normal,
            double @NonNull [] tangent,
            double @NonNull [] bitangent,
            double @NonNull [] uv) {
        if ((vertexCount + 1) * STRIDE > vertices.length) {
            vertices = Arrays.copyOf(vertices, vertices.length * 2);
        }
        int at = vertexCount * STRIDE;
        at = put(position, at);
        at = put(normal, at);
        at = put(tangent, at);
        at = put(bitangent, at);
        vertices[at] = (float) uv[0];
        vertices[at + 1] = (float) uv[1];
        return vertexCount++;
    }

    /**
     * Write a 3D vector.
     *
     * @param value The vector.
     * @param at Where.
     * @return Where the next value goes.
     */
    private int put(double @NonNull [] value, int at) {
        vertices[at] = (float) value[0];
        vertices[at + 1] = (float) value[1];
        vertices[at + 2] = (float) value[2];
        return at + 3;
    }

    /**
     * A vertex's position.
     *
     * @param index The vertex.
     * @return Its position, as stored.
     */
    double[] position(int index) {
        final int at = index * STRIDE;
        return new double[] {vertices[at], vertices[at + 1], vertices[at + 2]};
    }

    /**
     * Add a triangle.
     *
     * @param a The first vertex.
     * @param b The second vertex.
     * @param c The third vertex.
     */
    void triangle(int a, int b, int c) {
        if (indexCount + 3 > indices.length) {
            indices = Arrays.copyOf(indices, indices.length * 2);
        }
        indices[indexCount++] = a;
        indices[indexCount++] = b;
        indices[indexCount++] = c;
    }

    /**
     * How many vertices there are.
     *
     * @return The count.
     */
    int vertexCount() {
        return vertexCount;
    }

    /**
     * How many triangles there are.
     *
     * @return The count.
     */
    int triangleCount() {
        return indexCount / 3;
    }

    /**
     * Copy the vertices out.
     *
     * @param into Where to.
     * @param at Where in it, in floats.
     */
    void copyVertices(float @NonNull [] into, int at) {
        System.arraycopy(vertices, 0, into, at, vertexCount * STRIDE);
    }

    /**
     * Copy the indices out, moved past earlier slots' vertices.
     *
     * @param into Where to.
     * @param at Where in it.
     * @param firstVertex Added to every index.
     */
    void copyIndices(int @NonNull [] into, int at, int firstVertex) {
        for (int i = 0; i < indexCount; ++i) {
            into[at + i] = indices[i] + firstVertex;
        }
    }
}
