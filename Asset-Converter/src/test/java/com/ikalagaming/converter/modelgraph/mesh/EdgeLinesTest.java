package com.ikalagaming.converter.modelgraph.mesh;

import static com.ikalagaming.converter.modelgraph.MeshChecks.area;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.converter.modelgraph.MeshChecks;
import com.ikalagaming.converter.modelgraph.recipe.ModelEvaluator;
import com.ikalagaming.converter.modelgraph.recipe.ModelLibrary;
import com.ikalagaming.converter.modelgraph.recipe.RecipeCompiler;
import com.ikalagaming.graphics.asset.SlotSection;
import com.ikalagaming.graphics.graph.MeshData;

import org.junit.jupiter.api.Test;

/** Tests the lines drawn on models. */
class EdgeLinesTest {

    /** The start of every recipe: lines a centimeter wide. */
    private static final String HEAD = "block model: 1\nslots: [body, flame, ink]\n";

    private static final String BOX =
            "parts: [{name: a, box: {from: [4, 0, 4], to: [12, 8, 12]}, slot: body}]\n";

    private static final int BODY = 0;
    private static final int INK = 2;
    private static final double WIDTH = 0.01;

    /** Allowed error in areas, in square meters. */
    private static final double AREA_ERROR = 1e-6;

    private static BuiltMesh mesh(String text) {
        final ModelLibrary library = new ModelLibrary();
        final RecipeCompiler.Compiled compiled =
                RecipeCompiler.compile(library, HEAD + text, "test.model.yml");
        return new ModelEvaluator(library)
                .evaluate(compiled.graph(), compiled.defaultName())
                .getFirst()
                .mesh();
    }

    /** One slot's triangles as a mesh. */
    private static MeshData only(BuiltMesh mesh, int slot) {
        final SlotSection.Slot range = mesh.slots().get(slot);
        final int[] indices = new int[range.triangleCount() * 3];
        System.arraycopy(
                mesh.mesh().getIndices(), range.firstTriangle() * 3, indices, 0, indices.length);
        return new MeshData(
                mesh.mesh().getAabbMin(),
                mesh.mesh().getAabbMax(),
                mesh.mesh().getVertexCount(),
                mesh.mesh().getVertexData(),
                indices,
                0,
                new byte[0]);
    }

    /** Every side of a box has a line along each of its four edges. */
    @Test
    void testStrips() {
        final BuiltMesh built = mesh("lines: {slot: ink, width: 0.01, outline: false}\n" + BOX);
        assertEquals(6 * 4 * 2, built.slots().get(INK).triangleCount());
        assertEquals(6 * 4 * 0.5 * WIDTH, area(only(built, INK)), AREA_ERROR);
        MeshChecks.assertWinding(only(built, INK));
        assertEquals(12, built.slots().get(BODY).triangleCount());
        MeshChecks.assertWatertight(only(built, BODY));
    }

    /** The outline is the box again, a line's width bigger on every side and inside out. */
    @Test
    void testOutline() {
        final BuiltMesh built = mesh("lines: {slot: ink, width: 0.01, angle: 100}\n" + BOX);
        final MeshData ink = only(built, INK);
        final double side = 0.5 + 2 * WIDTH;
        assertEquals(6 * side * side, area(ink), AREA_ERROR);
        MeshChecks.assertWatertight(ink);
        assertEquals(-WIDTH, built.mesh().getAabbMin().y, AREA_ERROR);
        // Facing in: the first triangle's normal points at the middle of the box
        final float[] v = ink.getVertexData();
        final int at = ink.getIndices()[0] * MeshData.VERTEX_SIZE_IN_FLOATS;
        assertTrue(
                (0.5 - v[at]) * v[at + 3]
                                + (0.25 - v[at + 1]) * v[at + 4]
                                + (0.5 - v[at + 2]) * v[at + 5]
                        > 0);
    }

    /** A round part has lines around its ends, and none up its sides. */
    @Test
    void testRound() {
        final String lathe =
                "parts: [{name: a, slot: body, lathe: {center: [8, 8], sides: 16, layers: [{from:"
                        + " 0, to: 8, radius: 4}]}}]\n";
        final BuiltMesh built = mesh("lines: {slot: ink, width: 0.01, outline: false}\n" + lathe);
        // On the end and on the side, for both ends
        assertEquals(16 * 2 * 2 * 2, built.slots().get(INK).triangleCount());
    }

    /** What is flat on one side gets one line, however many triangles it is made of. */
    @Test
    void testLongLines() {
        final String boxes =
                "cells: [3, 1, 1]\n"
                        + "parts: [{name: a, box: {from: [0, 0, 0], to: [48, 8, 16]}, slot:"
                        + " body}]\n";
        final BuiltMesh built = mesh("lines: {slot: ink, width: 0.01, outline: false}\n" + boxes);
        assertEquals(6 * 4 * 2, built.slots().get(INK).triangleCount());
    }

    /** Lines get thinner on narrow faces, and leave out the slots they are told to. */
    @Test
    void testNarrowAndWithout() {
        final String parts =
                "parts: [{name: a, box: {from: [0, 0, 0], to: [1, 16, 1]}, slot: body}, {name: b,"
                        + " box: {from: [4, 0, 4], to: [12, 8, 12]}, slot: flame}]\n";
        final BuiltMesh built =
                mesh("lines: {slot: ink, width: 0.1, without: [flame], outline: false}\n" + parts);
        assertEquals(6 * 4 * 2, built.slots().get(INK).triangleCount());
        // On the long sides, a quarter of 1/16 m from each
        final double narrow = 1 / 64.0;
        final double wide = 0.1;
        assertEquals(
                4 * (2 * narrow + 2 * wide / 16) + 2 * 4 * narrow / 16,
                area(only(built, INK)),
                AREA_ERROR);
    }

    /** Bad settings say what is wrong. */
    @Test
    void testProblems() {
        for (String lines :
                new String[] {
                    "{slot: chalk, width: 0.01}",
                    "{slot: ink}",
                    "{slot: ink, width: 0}",
                    "{slot: ink, width: 0.01, angle: 180}",
                    "{slot: ink, width: 0.01, without: [smoke]}",
                    "{slot: ink, width: 0.01, outline: maybe}"
                }) {
            assertThrows(
                    ModelEvaluator.NodeFailure.class,
                    () -> mesh("lines: " + lines + "\n" + BOX),
                    lines);
        }
        assertThrows(
                RecipeCompiler.RecipeException.class,
                () -> mesh("lines: {slot: ink, color: red}\n" + BOX));
    }
}
