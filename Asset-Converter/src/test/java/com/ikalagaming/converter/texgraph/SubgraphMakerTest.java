package com.ikalagaming.converter.texgraph;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.converter.ContentFixture;
import com.ikalagaming.graphics.ui.graph.model.Graph;
import com.ikalagaming.graphics.ui.graph.model.NodeTypes;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Making a subgraph from part of a graph changes nothing it makes. */
class SubgraphMakerTest {
    @Test
    void eachNodesTypeIsRenamedOnce() {
        final String text =
                String.join(
                        "\n",
                        "nodes:",
                        "  a:",
                        "    type: subgraph:sub/a.texgraph.yml",
                        "  b:",
                        "    type: 'subgraph:a.texgraph.yml'",
                        "");
        // The first's new name is the second's old one, which must not be renamed again
        final String renamed =
                SubgraphMaker.renameTypes(
                        text,
                        Map.of(
                                "subgraph:sub/a.texgraph.yml", "subgraph:a.texgraph.yml",
                                "subgraph:a.texgraph.yml", "subgraph:../a.texgraph.yml"));
        assertEquals(
                String.join(
                        "\n",
                        "nodes:",
                        "  a:",
                        "    type: subgraph:a.texgraph.yml",
                        "  b:",
                        "    type: 'subgraph:../a.texgraph.yml'",
                        ""),
                renamed);
    }

    /** Starter graphs, copied from the converter's starter set into the test resources. */
    private static final Path STARTERS = ContentFixture.resource(ContentFixture.STARTERS);

    @TempDir Path folder;

    @AfterEach
    void forget() {
        SubgraphNodes.forget();
    }

    @Test
    void everyStarterMakesTheSamePixelsWithHalfOfItAsASubgraph() throws Exception {
        final List<Path> files = ContentFixture.starters();
        for (Path starter : files) {
            final String name = starter.getFileName().toString();
            final Path file = folder.resolve(name);
            Files.copy(starter, file);
            final TextureGraph texture = new TextureGraph(TextureLibraries.standard());
            assertEquals(List.of(), texture.read(Files.readString(file), folder), name);
            final BufferedImage[] before = maps(texture, name);

            final Set<String> half = upstreamHalf(texture.getGraph());
            final Path sub = folder.resolve("part_" + name);
            final SubgraphMaker.Made made = SubgraphMaker.make(texture, folder, half, sub);
            SubgraphNodes.refresh(made.type(), folder, texture.getLibrary(), texture.getGraph());
            SubgraphMaker.replace(texture.getGraph(), made);
            assertArraysEqual(before, maps(texture, name), name + " with a subgraph");

            // And as saved and read again
            final TextureGraph read = new TextureGraph(TextureLibraries.standard());
            assertEquals(List.of(), read.read(texture.write(), folder), name);
            assertArraysEqual(before, maps(read, name), name + " read again");
        }
    }

    @Test
    void choosingNodesAroundAnOutsideOneIsRefused() {
        final TextureGraph texture = new TextureGraph(TextureLibraries.standard());
        final Graph graph = texture.getGraph();
        graph.put("a", "noise/value", 0, 0);
        graph.put("b", "math/abs", 200, 0);
        graph.put("c", "math/abs", 400, 0);
        graph.link("a", "value", "b", "value");
        graph.link("b", "result", "c", "value");
        // b is fed by a and feeds c
        final IllegalArgumentException refused =
                assertThrows(
                        IllegalArgumentException.class,
                        () ->
                                SubgraphMaker.make(
                                        texture,
                                        folder,
                                        Set.of("a", "c"),
                                        folder.resolve("x.texgraph.yml")));
        assertTrue(refused.getMessage().contains("The chosen nodes feed b"), refused.getMessage());
    }

    /** Part of a graph that is itself a subgraph: what that graph is read by stays in it. */
    @Test
    void aSubgraphKeepsItsOwnInputsAndOutputs() throws Exception {
        final TextureGraph texture = new TextureGraph(TextureLibraries.standard());
        final Graph graph = texture.getGraph();
        graph.put("in", SubgraphNodes.INPUT_PREFIX + TexturePins.SCALAR, 0, 0);
        graph.setParam("in", SubgraphNodes.NAME, "value");
        graph.put("middle", "math/abs", 200, 0);
        graph.put("out", SubgraphNodes.OUTPUT_PREFIX + TexturePins.SCALAR, 400, 0);
        graph.setParam("out", SubgraphNodes.NAME, "result");
        graph.link("in", SubgraphNodes.INPUT_OUT, "middle", "value");
        graph.link("middle", "result", "out", SubgraphNodes.OUTPUT_IN);
        final SubgraphMaker.Made made =
                SubgraphMaker.make(
                        texture,
                        folder,
                        Set.of("in", "middle", "out"),
                        folder.resolve("inner.texgraph.yml"));
        assertEquals(Set.of("middle"), made.nodes());
        assertEquals(1, made.inputs().size());
        assertEquals("in", made.inputs().getFirst().node());
        assertEquals(1, made.outputs().size());
        assertEquals("out", made.outputs().getFirst().node());
    }

    /**
     * Half the graph, closed upstream: a node in the middle and everything feeding it.
     *
     * @param graph The graph.
     * @return The nodes.
     */
    private static Set<String> upstreamHalf(Graph graph) {
        final List<Graph.Node> nodes = new ArrayList<>();
        for (Graph.Node node : graph.nodes()) {
            if (!OutputNodes.isOutput(node.getType())
                    && !NodeTypes.isEditorType(node.getType())
                    && !graph.upstream(node.getId()).isEmpty()) {
                nodes.add(node);
            }
        }
        nodes.sort(
                Comparator.comparingInt((Graph.Node n) -> graph.upstream(n.getId()).size())
                        .thenComparing(Graph.Node::getId));
        final Graph.Node middle = nodes.get(nodes.size() / 2);
        final Set<String> half = new LinkedHashSet<>(graph.upstream(middle.getId()));
        half.add(middle.getId());
        return half;
    }

    /**
     * A graph's color and normal maps as pixels.
     *
     * @param texture The graph.
     * @param name Its name, for messages.
     * @return The color's pixels, then the normal's.
     */
    private BufferedImage[] maps(TextureGraph texture, String name) {
        final List<String> problems = new ArrayList<>();
        final Evaluator evaluator = new Evaluator(texture.getLibrary());
        final Baker.Maps maps = Baker.maps(texture, evaluator, folder, null, problems);
        assertEquals(List.of(), problems, name);
        assertEquals(Map.of(), evaluator.getErrors(), name);
        assertNotNull(maps.color(), name);
        return new BufferedImage[] {maps.color(), maps.normal()};
    }

    private static void assertArraysEqual(
            BufferedImage[] expected, BufferedImage[] got, String what) {
        for (int i = 0; i < expected.length; ++i) {
            if (expected[i] == null) {
                assertNull(got[i], what + " map " + i);
                continue;
            }
            assertNotNull(got[i], what);
            assertArrayEquals(pixels(expected[i]), pixels(got[i]), what + " map " + i);
        }
    }

    private static int[] pixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }
}
