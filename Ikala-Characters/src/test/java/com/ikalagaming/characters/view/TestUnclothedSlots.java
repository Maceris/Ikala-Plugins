package com.ikalagaming.characters.view;

import com.ikalagaming.characters.gltf.ImportedCharacter;

import org.joml.Vector3f;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link UnclothedSlots}: which of a covering part's triangles are left off.
 *
 * @author Ches Burks
 */
class TestUnclothedSlots {
    /** Floats per vertex. */
    private static final int STRIDE = 14;

    /**
     * A mesh of three triangles over six vertices: the first two vertices on bone 0, the next two
     * blended evenly between bones 0 and 1, and the last two on bone 1. The first triangle is
     * mostly on bone 0, the other two mostly on bone 1.
     *
     * @return The mesh.
     */
    private static ImportedCharacter.Part mesh() {
        int vertices = 6;
        int[] joints = new int[4 * vertices];
        float[] weights = new float[4 * vertices];
        for (int v = 0; v < vertices; ++v) {
            joints[4 * v] = 0;
            joints[4 * v + 1] = 1;
            float onOne = v < 2 ? 0 : v < 4 ? 0.5f : 1;
            weights[4 * v] = 1 - onOne;
            weights[4 * v + 1] = onOne;
        }
        int[] indices = {0, 1, 2, 3, 4, 5, 2, 4, 5};
        return new ImportedCharacter.Part(
                "pants",
                new float[STRIDE * vertices],
                joints,
                weights,
                indices,
                -1,
                new Vector3f(),
                new Vector3f());
    }

    /** Triangles with more than half their corners' weight on the bones go; the rest stay. */
    @Test
    void dropsTrianglesOnTheBones() {
        ImportedCharacter.Part mesh = mesh();
        boolean[] shin = {false, true};
        Assertions.assertArrayEquals(
                new boolean[] {false, true, true}, UnclothedSlots.bareTriangles(mesh, shin));
        Assertions.assertArrayEquals(new int[] {0, 1, 2}, UnclothedSlots.keptIndices(mesh, shin));
        ImportedCharacter.Part trimmed = UnclothedSlots.without(mesh, shin);
        Assertions.assertSame(mesh.vertices(), trimmed.vertices());
        Assertions.assertArrayEquals(new int[] {0, 1, 2}, trimmed.indices());
    }

    /** With no bones, or none a triangle is on, the mesh is kept as it is. */
    @Test
    void keepsTheMeshWhenNothingGoes() {
        ImportedCharacter.Part mesh = mesh();
        Assertions.assertSame(mesh, UnclothedSlots.without(mesh, null));
        Assertions.assertNull(UnclothedSlots.bareTriangles(mesh, new boolean[] {false, false}));
        Assertions.assertSame(
                mesh.indices(), UnclothedSlots.keptIndices(mesh, new boolean[] {false, false}));
    }
}
