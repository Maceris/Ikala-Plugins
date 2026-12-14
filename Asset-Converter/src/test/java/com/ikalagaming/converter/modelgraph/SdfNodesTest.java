package com.ikalagaming.converter.modelgraph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.converter.modelgraph.field.Sdf;
import com.ikalagaming.converter.modelgraph.grid.Part;
import com.ikalagaming.converter.modelgraph.grid.VoxelGrid;
import com.ikalagaming.converter.modelgraph.recipe.Geometry;
import com.ikalagaming.converter.modelgraph.recipe.ModelEvaluator;
import com.ikalagaming.converter.modelgraph.recipe.ModelLibrary;
import com.ikalagaming.converter.modelgraph.recipe.SdfNodes;
import com.ikalagaming.graphics.graph.MeshData;
import com.ikalagaming.graphics.ui.graph.model.Graph;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Tests the field nodes in graphs, and blocks shaped by fields through Voxelize. */
class SdfNodesTest {
    /** The rock's slots. */
    private static final String SLOTS = "stone, moss";

    /** Floats a vertex takes in a mesh. */
    private static final int STRIDE = MeshData.VERTEX_SIZE_IN_FLOATS;

    /** The node types. */
    private final ModelLibrary library = new ModelLibrary();

    /**
     * A graph ending in Voxelize, Merge on grid and the block output.
     *
     * @param field The field's last node.
     * @param voxelize Voxelize's settings.
     * @return The graph.
     */
    private Graph block(Graph graph, String field, Map<String, String> voxelize) {
        final Graph.Node voxels = graph.add(SdfNodes.VOXELIZE, 400, 0);
        voxelize.forEach((key, value) -> graph.setParam(voxels.getId(), key, value));
        final Graph.Node merge = graph.add(ModelLibrary.MERGE, 600, 0);
        final Graph.Node output = graph.add(ModelLibrary.OUTPUT, 800, 0);
        graph.setParam(output.getId(), ModelLibrary.SLOTS, SLOTS);
        link(graph, field, ModelLibrary.FIELD, voxels.getId(), ModelLibrary.FIELD);
        link(graph, voxels.getId(), ModelLibrary.PARTS, merge.getId(), ModelLibrary.PARTS);
        link(graph, merge.getId(), ModelLibrary.MESH, output.getId(), ModelLibrary.MESH);
        return graph;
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
     * Link two pins, which must fit.
     *
     * @param graph The graph.
     * @param from The node linked from.
     * @param fromPin Its output.
     * @param to The node linked to.
     * @param toPin Its input.
     */
    private static void link(Graph graph, String from, String fromPin, String to, String toPin) {
        assertEquals(
                Graph.LinkResult.LINKED, graph.link(from, fromPin, to, toPin), from + " > " + to);
    }

    /** A rock shaped by an ellipsoid, roughened and painted, builds as a closed block. */
    @Test
    void testRock() {
        final Graph graph = library.newGraph();
        final String egg =
                node(
                        graph,
                        SdfNodes.ELLIPSOID,
                        SdfNodes.CENTER,
                        "0.5, 0.3, 0.5",
                        SdfNodes.RADII,
                        "0.4, 0.3, 0.35",
                        ModelLibrary.SLOT,
                        "stone");
        final String rough =
                node(
                        graph,
                        SdfNodes.DISPLACE,
                        SdfNodes.AMOUNT,
                        "0.04",
                        SdfNodes.SIZE,
                        "0.2",
                        ModelLibrary.SEED,
                        "3");
        final String painted = node(graph, SdfNodes.PAINT, SdfNodes.FORMULA, "y > 0.45 ? moss : 0");
        link(graph, egg, ModelLibrary.FIELD, rough, ModelLibrary.FIELD);
        link(graph, rough, ModelLibrary.FIELD, painted, ModelLibrary.FIELD);
        block(graph, painted, Map.of(ModelLibrary.NAME, "rock", "in", "0, 0, 0 > 16, 16, 16"));
        final ModelEvaluator evaluator = new ModelEvaluator(library);
        final List<ModelEvaluator.Model> models = evaluator.evaluate(graph, "rock");
        final ModelEvaluator.Model rock = models.getFirst();
        final Part part = rock.parts().get("rock");
        final VoxelGrid voxels = assertInstanceOf(VoxelGrid.class, part.shape());
        // About the ellipsoid's volume, in sixteenths of a meter
        final double expected = 4 / 3.0 * Math.PI * 0.4 * 0.3 * 0.35 * 16 * 16 * 16;
        assertTrue(
                Math.abs(voxels.filledCount() - expected) < expected * 0.2,
                voxels.filledCount() + " voxels");
        int moss = 0;
        int stone = 0;
        for (int y = 0; y < voxels.count(1); ++y) {
            for (int z = 0; z < voxels.count(2); ++z) {
                for (int x = 0; x < voxels.count(0); ++x) {
                    final int slot = voxels.get(x, y, z);
                    if (slot == 2) {
                        ++moss;
                        assertTrue(y >= 7, "moss below the line at " + y);
                    } else if (slot == 1) {
                        ++stone;
                    }
                }
            }
        }
        assertTrue(moss > 0 && stone > 0, moss + " moss, " + stone + " stone");
        assertClosed(rock.mesh().mesh());
        assertEquals(2, rock.mesh().slots().size());
        // The field node's value is a field
        assertInstanceOf(Geometry.Field.class, evaluator.value(egg));
    }

    /** Without a box, Voxelize fills the field's own box; shapes blend and cut. */
    @Test
    void testOwnBoxAndBlends() {
        final Graph graph = library.newGraph();
        final String a =
                node(
                        graph,
                        SdfNodes.SPHERE,
                        SdfNodes.CENTER,
                        "0.4, 0.5, 0.5",
                        SdfNodes.RADIUS,
                        "0.2");
        final String b =
                node(
                        graph,
                        SdfNodes.SPHERE,
                        SdfNodes.CENTER,
                        "0.6, 0.5, 0.5",
                        SdfNodes.RADIUS,
                        "0.2");
        final String hole =
                node(
                        graph,
                        SdfNodes.CAPSULE,
                        ModelLibrary.FROM,
                        "0.5, 0, 0.5",
                        ModelLibrary.TO,
                        "0.5, 1, 0.5",
                        SdfNodes.RADIUS,
                        "0.06");
        final String union = node(graph, SdfNodes.UNION, SdfNodes.BLEND, "0.1");
        final String cut = node(graph, SdfNodes.SUBTRACT);
        link(graph, a, ModelLibrary.FIELD, union, ModelLibrary.FIRST);
        link(graph, b, ModelLibrary.FIELD, union, ModelLibrary.SECOND);
        link(graph, union, ModelLibrary.FIELD, cut, ModelLibrary.FIELD);
        link(graph, hole, ModelLibrary.FIELD, cut, SdfNodes.CUT);
        block(graph, cut, Map.of(ModelLibrary.NAME, "beads", ModelLibrary.RESOLUTION, "2"));
        final ModelEvaluator evaluator = new ModelEvaluator(library);
        final ModelEvaluator.Model model = evaluator.evaluate(graph, "x").getFirst();
        final VoxelGrid voxels =
                assertInstanceOf(VoxelGrid.class, model.parts().get("beads").shape());
        assertTrue(voxels.filledCount() > 0);
        // The hole runs through the middle, and the blend fills the waist between the balls
        final Sdf field = ((Geometry.Field) evaluator.value(cut)).sdf();
        assertTrue(field.distance(0.5, 0.5, 0.5) > 0);
        assertTrue(field.distance(0.5, 0.5, 0.68) < 0);
        assertClosed(model.mesh().mesh());
    }

    /** Mesh from Field meshes off the grid, with finer boxes; a block output refuses it. */
    @Test
    void testMeshFromField() {
        final Graph graph = library.newGraph();
        final String claw =
                node(
                        graph,
                        SdfNodes.CONE,
                        SdfNodes.BASE,
                        "0, 0, 0",
                        SdfNodes.DIRECTION,
                        "0, 1, 0",
                        SdfNodes.LENGTH,
                        "0.04",
                        SdfNodes.RADIUS,
                        "0.005",
                        SdfNodes.CURL,
                        "90",
                        SdfNodes.TOWARD,
                        "0, 0, 1",
                        ModelLibrary.SLOT,
                        "moss");
        final String surface =
                node(
                        graph,
                        SdfNodes.SURFACE,
                        SdfNodes.SPACING,
                        "0.002",
                        SdfNodes.FINER,
                        "-0.01, 0.01, 0.01 > 0.01, 0.04, 0.04 @ 0.0005");
        final Graph.Node output = graph.add(ModelLibrary.OUTPUT, 800, 0);
        graph.setParam(output.getId(), ModelLibrary.SLOTS, SLOTS);
        link(graph, claw, ModelLibrary.FIELD, surface, ModelLibrary.FIELD);
        link(graph, surface, ModelLibrary.MESH, output.getId(), ModelLibrary.MESH);
        final ModelEvaluator evaluator = new ModelEvaluator(library);
        final ModelEvaluator.NodeFailure refused =
                assertThrows(
                        ModelEvaluator.NodeFailure.class, () -> evaluator.evaluate(graph, "x"));
        assertEquals(output.getId(), refused.getNode());
        final Geometry.Mesh mesh = assertInstanceOf(Geometry.Mesh.class, evaluator.value(surface));
        assertEquals(null, mesh.grid());
        assertEquals(0, mesh.slots().getFirst().triangleCount());
        assertEquals(mesh.triangles(), mesh.slots().get(1).triangleCount());
        assertTrue(mesh.triangles() > 100);
        graph.setParam(surface, SdfNodes.FINER, "0, 0, 0 > 1, 1, 1");
        final ModelEvaluator.NodeFailure finer =
                assertThrows(
                        ModelEvaluator.NodeFailure.class, () -> evaluator.evaluate(graph, "x"));
        assertEquals(surface, finer.getNode());
        assertTrue(finer.getMessage().contains("from > to @ spacing"), finer.getMessage());
    }

    /** Settings that make no field, and slots the model lacks, fail on their node. */
    @Test
    void testErrors() {
        final Graph graph = library.newGraph();
        final String ball =
                node(
                        graph,
                        SdfNodes.SPHERE,
                        SdfNodes.CENTER,
                        "0.5, 0.5, 0.5",
                        SdfNodes.RADIUS,
                        "0",
                        ModelLibrary.SLOT,
                        "stone");
        block(graph, ball, Map.of(ModelLibrary.NAME, "ball"));
        final ModelEvaluator.NodeFailure zero =
                assertThrows(
                        ModelEvaluator.NodeFailure.class,
                        () -> new ModelEvaluator(library).evaluate(graph, "x"));
        assertEquals(ball, zero.getNode());
        assertTrue(zero.getMessage().contains("radius is above 0"), zero.getMessage());
        graph.setParam(ball, SdfNodes.RADIUS, "0.2");
        graph.setParam(ball, ModelLibrary.SLOT, "gold");
        final ModelEvaluator.NodeFailure slot =
                assertThrows(
                        ModelEvaluator.NodeFailure.class,
                        () -> new ModelEvaluator(library).evaluate(graph, "x"));
        assertTrue(
                slot.getMessage().contains("gold is not one of the model's slots"),
                slot.getMessage());
        // Sizes are real formulas of the parameters
        graph.setParam(ball, ModelLibrary.SLOT, "");
        graph.setParam(ball, SdfNodes.RADIUS, "size / 2");
        for (Graph.Node node : graph.nodes()) {
            if (ModelLibrary.OUTPUT.equals(node.getType())) {
                graph.setParam(node.getId(), ModelLibrary.PARAMETERS, "size: 0.45");
            }
        }
        final ModelEvaluator.Model model =
                new ModelEvaluator(library).evaluate(graph, "x").getFirst();
        assertTrue(model.mesh().triangles() > 0);
    }

    /**
     * Check every edge of a mesh has a partner running the other way.
     *
     * @param mesh The mesh.
     */
    private static void assertClosed(MeshData mesh) {
        final float[] v = mesh.getVertexData();
        final int[] indices = mesh.getIndices();
        final Map<String, Integer> edges = new HashMap<>();
        for (int t = 0; t < indices.length; t += 3) {
            for (int e = 0; e < 3; ++e) {
                final String a = position(v, indices[t + e] * STRIDE);
                final String b = position(v, indices[t + (e + 1) % 3] * STRIDE);
                edges.merge(a + " > " + b, 1, Integer::sum);
            }
        }
        for (Map.Entry<String, Integer> edge : edges.entrySet()) {
            final String[] ends = edge.getKey().split(" > ");
            assertEquals(
                    edge.getValue(),
                    edges.getOrDefault(ends[1] + " > " + ends[0], 0),
                    "edge " + edge.getKey() + " has no partner");
        }
    }

    /**
     * A vertex's position as a key.
     *
     * @param v The vertex data.
     * @param at Where the vertex starts.
     * @return The key.
     */
    private static String position(float[] v, int at) {
        return Math.round(v[at] * 4096)
                + ","
                + Math.round(v[at + 1] * 4096)
                + ","
                + Math.round(v[at + 2] * 4096);
    }
}
