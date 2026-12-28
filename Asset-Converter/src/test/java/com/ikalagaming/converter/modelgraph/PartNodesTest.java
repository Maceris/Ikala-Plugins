package com.ikalagaming.converter.modelgraph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.converter.modelgraph.export.Glb;
import com.ikalagaming.converter.modelgraph.export.PartExport;
import com.ikalagaming.converter.modelgraph.field.MeshField;
import com.ikalagaming.converter.modelgraph.recipe.ModelEvaluator;
import com.ikalagaming.converter.modelgraph.recipe.ModelLibrary;
import com.ikalagaming.converter.modelgraph.recipe.PartNodes;
import com.ikalagaming.converter.modelgraph.recipe.SdfNodes;
import com.ikalagaming.graphics.ui.graph.model.Graph;
import com.ikalagaming.util.SafeFiles;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Tests graphs that make character parts: the Body node, the part output and buildParts. */
class PartNodesTest {
    /** The reference's file name. */
    private static final String REFERENCE = "reference.glb";

    /** The ring's points. */
    private static final int RING = 8;

    /** The node types. */
    private final ModelLibrary library = new ModelLibrary();

    /**
     * Write a mannequin reference: a lower leg as an open tube, and the knee's seam ring.
     *
     * @param folder Where.
     * @throws IOException If it can't be written.
     */
    private static void reference(Path folder) throws IOException {
        reference(folder, 0.5);
    }

    /**
     * Write a mannequin reference with a leg of some height.
     *
     * @param folder Where.
     * @param height The height.
     * @throws IOException If it can't be written.
     */
    private static void reference(Path folder, double height) throws IOException {
        final MeshField.Triangles tube = tubeOf(RING, 0.05, height);
        final float[] positions = new float[tube.positions().length];
        for (int i = 0; i < positions.length; ++i) {
            positions[i] = (float) tube.positions()[i];
        }
        final Glb.Writer writer = new Glb.Writer();
        writer.mesh(
                PartNodes.SLOT_PREFIX + "lowerLeg.L",
                positions,
                null,
                List.of(new Glb.Primitive(Glb.TRIANGLES, tube.triangles(), -1)));
        final int[] ring = new int[RING * 2];
        for (int i = 0; i < RING; ++i) {
            ring[i * 2] = i * 2 + 1;
            ring[i * 2 + 1] = ((i + 1) % RING) * 2 + 1;
        }
        writer.mesh(
                PartNodes.SEAM_PREFIX + "knee.L",
                positions,
                null,
                List.of(new Glb.Primitive(Glb.LINES, ring, -1)));
        Files.write(folder.resolve(REFERENCE), writer.bytes());
    }

    /**
     * An open tube along y from 0 to a height.
     *
     * @param sides How many sides.
     * @param radius Its radius.
     * @param height Its height.
     * @return Its mesh.
     */
    private static MeshField.Triangles tubeOf(int sides, double radius, double height) {
        final double[] positions = new double[sides * 6];
        final int[] triangles = new int[sides * 6];
        for (int i = 0; i < sides; ++i) {
            final double angle = 2 * Math.PI * i / sides;
            for (int end = 0; end < 2; ++end) {
                final int v = i * 2 + end;
                positions[v * 3] = radius * Math.cos(angle);
                positions[v * 3 + 1] = end * height;
                positions[v * 3 + 2] = -radius * Math.sin(angle);
            }
            final int a = i * 2;
            final int b = ((i + 1) % sides) * 2;
            triangles[i * 6] = a;
            triangles[i * 6 + 1] = b;
            triangles[i * 6 + 2] = b + 1;
            triangles[i * 6 + 3] = a;
            triangles[i * 6 + 4] = b + 1;
            triangles[i * 6 + 5] = a + 1;
        }
        return new MeshField.Triangles(positions, triangles);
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

    /**
     * A part graph: the body's lower leg with a claw, meshed and output.
     *
     * @return The graph.
     */
    private Graph legGraph() {
        final Graph graph = library.newGraph();
        for (Graph.Node node : List.copyOf(graph.nodes())) {
            graph.remove(List.of(node.getId()));
        }
        final String body =
                node(
                        graph,
                        PartNodes.BODY,
                        PartNodes.REFERENCE,
                        REFERENCE,
                        PartNodes.BODY_SLOTS,
                        "lowerLeg.L",
                        ModelLibrary.SLOT,
                        "fur");
        final String claw =
                node(
                        graph,
                        SdfNodes.CONE,
                        SdfNodes.BASE,
                        "0, 0.02, 0.04",
                        SdfNodes.DIRECTION,
                        "0, 0, 1",
                        SdfNodes.LENGTH,
                        "0.04",
                        SdfNodes.RADIUS,
                        "0.01",
                        ModelLibrary.SLOT,
                        "claw");
        final String union = node(graph, SdfNodes.UNION, SdfNodes.BLEND, "0.01");
        final String mesh = node(graph, SdfNodes.SURFACE, SdfNodes.SPACING, "0.004");
        final String part =
                node(
                        graph,
                        PartNodes.PART,
                        ModelLibrary.SLOTS,
                        "fur, claw",
                        PartNodes.COLORS,
                        "#ffffff, #000000",
                        PartNodes.REFERENCE,
                        REFERENCE);
        link(graph, body, ModelLibrary.FIELD, union, ModelLibrary.FIRST);
        link(graph, claw, ModelLibrary.FIELD, union, ModelLibrary.SECOND);
        link(graph, union, ModelLibrary.FIELD, mesh, ModelLibrary.FIELD);
        link(graph, mesh, ModelLibrary.MESH, part, ModelLibrary.MESH);
        return graph;
    }

    /** A leg built on the body comes out closed, in both slots, with the knee's ring. */
    @Test
    void testPart(@TempDir Path folder) throws IOException {
        reference(folder);
        final Graph graph = legGraph();
        assertTrue(ModelEvaluator.makesPart(graph));
        final ModelEvaluator evaluator = new ModelEvaluator(library);
        evaluator.setFolder(folder);
        final ModelEvaluator.PartModel part = evaluator.part(graph);
        assertEquals(List.of("fur", "claw"), part.slots());
        assertTrue(part.mesh().slots().get(0).triangleCount() > 0);
        assertTrue(part.mesh().slots().get(1).triangleCount() > 0);
        assertEquals(RING * 3, part.mesh().groups().get("seam_knee.L").length);
        assertEquals(0.5, part.mesh().groups().get("seam_knee.L")[1], 1e-6);
        assertEquals(1, part.colors().get(0)[0], 1e-6);
        // The leg reaches the tube's top and keeps its width, which the claw is well inside
        final float[] v = part.mesh().data().getVertexData();
        float top = Float.NEGATIVE_INFINITY;
        float wide = 0;
        for (int i = 0; i < part.mesh().data().getVertexCount(); ++i) {
            top = Math.max(top, v[i * 14 + 1]);
            wide = Math.max(wide, Math.abs(v[i * 14]));
        }
        assertEquals(0.5, top, 0.004);
        assertEquals(0.05, wide, 0.004);
        assertClosed(part.mesh().data().getIndices());
        // Written out, each slot is a material and the ring a point group
        final Path file = folder.resolve("leg.glb");
        Files.write(file, PartExport.glb(part, "leg"));
        final Glb.Piece read = Glb.read(file).get("leg");
        assertEquals(part.mesh().triangles() * 3, read.triangles().length);
        final byte[] bytes = Files.readAllBytes(file);
        final String json = json(bytes);
        assertTrue(json.contains("\"name\":\"fur\"") && json.contains("\"name\":\"claw\""), json);
        assertTrue(json.contains("seam_knee.L"), json);
    }

    /** A reference exported again is read again, by the body and by the output's seam rings. */
    @Test
    void testChangedReference(@TempDir Path folder) throws IOException {
        reference(folder);
        final Graph graph = legGraph();
        final ModelEvaluator evaluator = new ModelEvaluator(library);
        evaluator.setFolder(folder);
        evaluator.part(graph);
        final long runs = evaluator.getRuns();
        evaluator.part(graph);
        assertEquals(runs, evaluator.getRuns(), "Unchanged, so cached");

        reference(folder, 0.4);
        // As long as before, and maybe written within the same tick of the clock
        final Path file = folder.resolve(REFERENCE);
        Files.setLastModifiedTime(
                file, FileTime.fromMillis(Files.getLastModifiedTime(file).toMillis() + 10_000));
        final ModelEvaluator.PartModel part = evaluator.part(graph);
        assertEquals(0.4, part.mesh().groups().get("seam_knee.L")[1], 1e-6);
        final float[] v = part.mesh().data().getVertexData();
        float top = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < part.mesh().data().getVertexCount(); ++i) {
            top = Math.max(top, v[i * 14 + 1]);
        }
        assertEquals(0.4, top, 0.004);

        Files.delete(file);
        assertThrows(ModelEvaluator.NodeFailure.class, () -> evaluator.part(graph));
    }

    /** A graph with a node of a type that doesn't exist isn't built without it. */
    @Test
    void testUnreadableNodesAreRefused(@TempDir Path folder) throws IOException {
        reference(folder);
        final Path graph = folder.resolve("leg" + ModelGraphFile.SUFFIX);
        Files.writeString(
                graph,
                ModelGraphFile.write(legGraph(), Map.of()).replace(SdfNodes.CONE, "field/gone"));
        final java.io.ByteArrayOutputStream err = new java.io.ByteArrayOutputStream();
        assertEquals(
                1,
                BuildParts.run(
                        List.of(graph.toString()),
                        new java.io.PrintStream(java.io.OutputStream.nullOutputStream()),
                        new java.io.PrintStream(err, true, StandardCharsets.UTF_8)));
        final String said = err.toString(StandardCharsets.UTF_8);
        assertTrue(said.contains("field/gone"), said);
        assertTrue(Files.notExists(folder.resolve("leg.glb")));
        assertThrows(IllegalArgumentException.class, () -> BuildParts.brief(library, graph));
    }

    /** buildParts writes the part beside its graph, and reports failures by node. */
    @Test
    void testBuildParts(@TempDir Path folder) throws IOException {
        reference(folder);
        final Path graph = folder.resolve("leg" + ModelGraphFile.SUFFIX);
        Files.writeString(graph, ModelGraphFile.write(legGraph(), Map.of()));
        final Path made = BuildParts.build(library, graph);
        assertEquals(folder.resolve("leg.glb"), made);
        assertTrue(Glb.read(made).containsKey("leg"));
        final Graph broken = legGraph();
        for (Graph.Node node : broken.nodes()) {
            if (PartNodes.BODY.equals(node.getType())) {
                broken.setParam(node.getId(), PartNodes.FORM, "bulky");
            }
        }
        Files.writeString(graph, ModelGraphFile.write(broken, Map.of()));
        final ModelEvaluator.NodeFailure failure =
                assertThrows(
                        ModelEvaluator.NodeFailure.class, () -> BuildParts.build(library, graph));
        assertTrue(failure.getMessage().contains("form_bulky_lowerLeg.L"), failure.getMessage());
    }

    /** A part that can't be written leaves the one that was there. */
    @Test
    void testFailedWriteLeavesTheOldPart(@TempDir Path folder) throws IOException {
        reference(folder);
        final Path graph = folder.resolve("leg" + ModelGraphFile.SUFFIX);
        Files.writeString(graph, ModelGraphFile.write(legGraph(), Map.of()));
        final Path made = folder.resolve("leg.glb");
        Files.writeString(made, "an older part");
        // A folder where the new part would go first makes the write fail
        Files.createDirectories(folder.resolve("leg.glb" + SafeFiles.TEMPORARY).resolve("full"));
        assertThrows(IOException.class, () -> BuildParts.build(library, graph));
        assertEquals("an older part", Files.readString(made));
    }

    /** A quick preview meshes no finer than it says, leaving out finer boxes. */
    @Test
    void testPreviewSpacing(@TempDir Path folder) throws IOException {
        reference(folder);
        final ModelEvaluator evaluator = new ModelEvaluator(library);
        evaluator.setFolder(folder);
        final int full = evaluator.part(legGraph()).mesh().triangles();
        evaluator.setCoarsest(0.012);
        final int quick = evaluator.part(legGraph()).mesh().triangles();
        assertTrue(quick < full, quick + " < " + full);
        evaluator.setCoarsest(0);
        assertEquals(full, evaluator.part(legGraph()).mesh().triangles());
    }

    /** buildParts --brief writes partgen's brief from the part output's settings. */
    @Test
    void testBrief(@TempDir Path folder) throws IOException {
        reference(folder);
        final Graph graph = legGraph();
        String part = null;
        for (Graph.Node node : graph.nodes()) {
            if (PartNodes.PART.equals(node.getType())) {
                part = node.getId();
            }
        }
        graph.setParam(part, PartNodes.COVERS, "lowerLeg.L, foot.L");
        graph.setParam(part, PartNodes.UNCLOTHED, "lowerLeg.L");
        graph.setParam(part, PartNodes.MATERIAL, "fur");
        graph.setParam(part, PartNodes.DESCRIPTION, "a \"bird\" leg");
        graph.setParam(part, PartNodes.TAGS, "bird, leg");
        graph.setParam(part, PartNodes.CHANNELS, "skin, eyes");
        graph.setParam(part, PartNodes.HIDES_LAYERS, PartNodes.NONE);
        graph.setParam(part, PartNodes.HIDES_SOCKETS, "horns");
        graph.setParam(part, PartNodes.LOCKS, "face");
        graph.setParam(part, PartNodes.REPLACES, "human");
        final Path file = folder.resolve("bird_leg" + ModelGraphFile.SUFFIX);
        Files.writeString(file, ModelGraphFile.write(graph, Map.of()));
        final Path brief = folder.resolve("brief.json");
        final java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        final java.io.ByteArrayOutputStream err = new java.io.ByteArrayOutputStream();
        assertEquals(
                0,
                BuildParts.run(
                        List.of(BuildParts.BRIEF, brief.toString(), file.toString()),
                        new java.io.PrintStream(out, true, StandardCharsets.UTF_8),
                        new java.io.PrintStream(err, true, StandardCharsets.UTF_8)),
                err.toString());
        final String json = Files.readString(brief, StandardCharsets.UTF_8);
        assertTrue(json.startsWith("[{\"id\":\"bird_leg\",\"kind\":\"body\""), json);
        assertTrue(json.contains("\"material\":\"fur\""), json);
        assertTrue(json.contains("\"slots\":[\"lowerLeg.L\",\"foot.L\"]"), json);
        assertTrue(json.contains("\"unclothed\":[\"lowerLeg.L\"]"), json);
        assertTrue(json.contains("\"description\":\"a \\\"bird\\\" leg\""), json);
        assertTrue(json.contains("\"tags\":[\"bird\",\"leg\"]"), json);
        assertTrue(json.contains("\"channels\":[\"skin\",\"eyes\"]"), json);
        assertTrue(json.contains("\"hides\":{\"layers\":[],\"sockets\":[\"horns\"]}"), json);
        assertTrue(json.contains("\"locks\":[\"face\"]"), json);
        assertTrue(json.contains("\"replaces\":[\"human\"]"), json);
        final String source = file.toAbsolutePath().normalize().toString().replace('\\', '/');
        assertTrue(json.contains("\"source\":\"" + source + "\""), json);
        // A part must say what it covers, and be named as partgen names briefs
        graph.setParam(part, PartNodes.COVERS, "");
        final Map<String, String> settings = graph.node(part).getParams();
        assertThrows(
                com.ikalagaming.converter.modelgraph.grid.GridException.class,
                () -> PartNodes.brief(settings, "leg", file));
        graph.setParam(part, PartNodes.COVERS, "lowerLeg.L");
        final Map<String, String> covered = graph.node(part).getParams();
        assertThrows(
                com.ikalagaming.converter.modelgraph.grid.GridException.class,
                () -> PartNodes.brief(covered, "Bird Leg", file));
    }

    /** A part output refuses meshes on the grid, and bad colors. */
    @Test
    void testRefused(@TempDir Path folder) throws IOException {
        reference(folder);
        final Graph graph = legGraph();
        for (Graph.Node node : graph.nodes()) {
            if (PartNodes.PART.equals(node.getType())) {
                graph.setParam(node.getId(), PartNodes.COLORS, "#ffffff");
            }
        }
        final ModelEvaluator evaluator = new ModelEvaluator(library);
        evaluator.setFolder(folder);
        final ModelEvaluator.NodeFailure colors =
                assertThrows(ModelEvaluator.NodeFailure.class, () -> evaluator.part(graph));
        assertTrue(colors.getMessage().contains("one each"), colors.getMessage());
        final Graph block = library.newGraph();
        assertTrue(!ModelEvaluator.makesPart(block));
        assertThrows(RuntimeException.class, () -> evaluator.part(block));
    }

    /**
     * A glb's JSON chunk.
     *
     * @param bytes The glb.
     * @return Its JSON.
     */
    static String json(byte[] bytes) {
        final int length =
                java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(12);
        return new String(bytes, 20, length, StandardCharsets.UTF_8);
    }

    /**
     * Check every edge has a partner running the other way.
     *
     * @param indices The triangles.
     */
    private static void assertClosed(int[] indices) {
        final Map<Long, Integer> edges = new HashMap<>();
        for (int t = 0; t < indices.length; t += 3) {
            for (int e = 0; e < 3; ++e) {
                edges.merge(
                        (long) indices[t + e] << 32 | indices[t + (e + 1) % 3], 1, Integer::sum);
            }
        }
        for (Map.Entry<Long, Integer> edge : edges.entrySet()) {
            final long a = edge.getKey() >>> 32;
            final long b = edge.getKey() & 0xffffffffL;
            assertEquals(edge.getValue(), edges.getOrDefault(b << 32 | a, 0), a + " > " + b);
        }
    }
}
