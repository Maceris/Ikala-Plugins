package com.ikalagaming.converter.workbench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.converter.modelgraph.export.Glb;
import com.ikalagaming.converter.modelgraph.recipe.ModelLibrary;
import com.ikalagaming.converter.modelgraph.recipe.PartNodes;
import com.ikalagaming.converter.modelgraph.recipe.SdfNodes;
import com.ikalagaming.graphics.ui.graph.model.Graph;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Tests making a character part in the background for the model graph panel. */
class PartPreviewTest {
    /** The reference's file name. */
    private static final String REFERENCE = "reference.glb";

    /** The node types. */
    private final ModelLibrary library = new ModelLibrary();

    /**
     * Write a reference: one slot, a triangle, a form, a triangle, and a seam ring of 3 lines.
     *
     * @param folder Where.
     * @throws IOException If it can't be written.
     */
    private static void reference(Path folder) throws IOException {
        final float[] positions = {0, 0, 0, 0.1f, 0, 0, 0, 0.1f, 0};
        final Glb.Writer writer = new Glb.Writer();
        writer.mesh(
                PartNodes.SLOT_PREFIX + "lowerLeg.L",
                positions,
                null,
                List.of(new Glb.Primitive(Glb.TRIANGLES, new int[] {0, 1, 2}, -1)));
        writer.mesh(
                PartNodes.FORM_PREFIX + "bulky_lowerLeg.L",
                positions,
                null,
                List.of(new Glb.Primitive(Glb.TRIANGLES, new int[] {0, 1, 2}, -1)));
        writer.mesh(
                PartNodes.SEAM_PREFIX + "knee.L",
                positions,
                null,
                List.of(new Glb.Primitive(Glb.LINES, new int[] {0, 1, 1, 2, 2, 0}, -1)));
        Files.write(folder.resolve(REFERENCE), writer.bytes());
    }

    /**
     * Add a node with settings.
     *
     * @param graph The graph.
     * @param type Its type.
     * @param settings Its settings, key then value.
     * @return Its ID.
     */
    private static String node(Graph graph, String type, String... settings) {
        final Graph.Node node = graph.add(type, 0, 0);
        for (int i = 0; i < settings.length; i += 2) {
            graph.setParam(node.getId(), settings[i], settings[i + 1]);
        }
        return node.getId();
    }

    /**
     * A part graph: two spheres in two slots, meshed and output.
     *
     * @return The graph.
     */
    private Graph ballGraph() {
        final Graph graph = library.newGraph();
        for (Graph.Node node : List.copyOf(graph.nodes())) {
            graph.remove(List.of(node.getId()));
        }
        final String ball =
                node(
                        graph,
                        SdfNodes.SPHERE,
                        SdfNodes.CENTER,
                        "0, 0.05, 0",
                        SdfNodes.RADIUS,
                        "0.04",
                        ModelLibrary.SLOT,
                        "skin");
        final String nub =
                node(
                        graph,
                        SdfNodes.SPHERE,
                        SdfNodes.CENTER,
                        "0.04, 0.05, 0",
                        SdfNodes.RADIUS,
                        "0.015",
                        ModelLibrary.SLOT,
                        "nail");
        final String union = node(graph, SdfNodes.UNION);
        final String mesh = node(graph, SdfNodes.SURFACE, SdfNodes.SPACING, "0.004");
        final String part =
                node(
                        graph,
                        PartNodes.PART,
                        ModelLibrary.SLOTS,
                        "skin, nail",
                        PartNodes.COLORS,
                        "#ffffff, #000000",
                        PartNodes.REFERENCE,
                        REFERENCE);
        graph.link(ball, ModelLibrary.FIELD, union, ModelLibrary.FIRST);
        graph.link(nub, ModelLibrary.FIELD, union, ModelLibrary.SECOND);
        graph.link(union, ModelLibrary.FIELD, mesh, ModelLibrary.FIELD);
        graph.link(mesh, ModelLibrary.MESH, part, ModelLibrary.MESH);
        return graph;
    }

    /** A part is made with each node's picture and the reference's guides. */
    @Test
    void testMakesThePart(@TempDir Path folder) throws IOException {
        reference(folder);
        final PartPreview preview = new PartPreview(library, Runnable::run);
        final Graph graph = ballGraph();
        preview.request(graph, 1, folder, false);
        final PartPreview.Result made = preview.take();
        assertNotNull(made);
        assertEquals("", made.problem());
        assertNotNull(made.part());
        assertEquals(List.of("skin", "nail"), made.part().slots());
        assertEquals(graph.nodes().size(), made.values().size());
        for (Graph.Node node : graph.nodes()) {
            final float[] picture = made.pictures().get(node.getId());
            assertNotNull(picture, node.getType());
            assertEquals(SwatchAtlas.CELL * SwatchAtlas.CELL * 4, picture.length);
        }
        // The slot's and form's 3 edges each, then the ring's 3 lines
        final PartPreview.Guides guides = made.guides();
        assertNotNull(guides);
        assertEquals(9, guides.colors().length);
        assertEquals(9 * 6, guides.lines().length);
        assertEquals(PartPreview.SEAM_COLOR, guides.colors()[8]);
        // Asked again for the same change, nothing runs; a change runs, drawing only what changed
        preview.request(graph, 1, folder, false);
        assertNull(preview.take());
        graph.setParam(graph.nodes().iterator().next().getId(), SdfNodes.RADIUS, "0.045");
        preview.request(graph, 2, folder, false);
        final PartPreview.Result again = preview.take();
        assertNotNull(again);
        assertTrue(
                again.pictures().size() < graph.nodes().size(),
                again.pictures().keySet().toString());
        assertTrue(again.guides() == guides, "the unchanged reference isn't read again");
    }

    /** A failing graph says which node failed, and keeps nothing to show. */
    @Test
    void testFailure(@TempDir Path folder) throws IOException {
        reference(folder);
        final PartPreview preview = new PartPreview(library, Runnable::run);
        final Graph graph = ballGraph();
        String ball = null;
        for (Graph.Node node : graph.nodes()) {
            if (SdfNodes.SPHERE.equals(node.getType())) {
                ball = node.getId();
            }
        }
        graph.setParam(ball, ModelLibrary.SLOT, "scales");
        preview.request(graph, 1, folder, false);
        final PartPreview.Result made = preview.take();
        assertNotNull(made);
        assertNull(made.part());
        assertTrue(made.problem().contains("scales"), made.problem());
        assertEquals(1, made.errors().size(), made.errors().toString());
    }

    /** The reference is the part output's, else the first body node's. */
    @Test
    void testReferenceOf(@TempDir Path folder) {
        final Graph graph = library.newGraph();
        assertNull(PartPreview.referenceOf(graph, folder));
        node(graph, PartNodes.BODY, PartNodes.REFERENCE, "body.glb");
        assertEquals(folder.resolve("body.glb"), PartPreview.referenceOf(graph, folder));
        node(graph, PartNodes.PART, PartNodes.REFERENCE, "sub/part.glb");
        assertEquals(folder.resolve("sub/part.glb"), PartPreview.referenceOf(graph, folder));
        assertEquals(List.of("main"), PartPreview.slotsOf(library.newGraph()));
    }
}
