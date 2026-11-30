package com.ikalagaming.converter.texgraph;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.ui.graph.model.Graph;
import com.ikalagaming.graphics.ui.graph.model.NodeTypes;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

/** A seeded node's own seed: a number, a seed parameter, or empty for the graph's. */
class NodeSeedTest {
    private static final String NOISE = "noise/gradient";

    private final TextureLibrary library = TextureLibraries.standard();

    private static float[] values(Plane plane) {
        return Arrays.copyOf(plane.values(), plane.values().length);
    }

    @Test
    void everyNodeUsingItsSeedHasTheSetting() {
        for (String type :
                List.of(
                        NOISE,
                        "noise/cells",
                        "input/seed",
                        "pattern/bricks",
                        "pattern/planks",
                        "pattern/tiles",
                        "pattern/wood_grain",
                        "pattern/scratches",
                        "coords/cells")) {
            final NodeTypes.NodeType found = library.getNodeTypes().get(type);
            assertNotNull(found, type);
            assertTrue(
                    found.params().stream()
                            .anyMatch(
                                    p ->
                                            Evaluator.SEED.equals(p.name())
                                                    && p.defaultValue().isEmpty()),
                    type);
        }
    }

    @Test
    void anErrorFixedBackToTheCachedSettingsGoes() {
        final TextureGraph texture = new TextureGraph(library);
        final Graph graph = texture.getGraph();
        final String a = graph.add(NOISE, 0, 0).getId();
        final Evaluator evaluator = new Evaluator(library);
        assertNotNull(evaluator.output(graph, texture.settings(null), a, "value"));
        graph.setParam(a, Evaluator.SEED, "abc");
        assertNull(evaluator.output(graph, texture.settings(null), a, "value"));
        assertTrue(evaluator.getErrors().containsKey(a));
        // Back as it was: the cached outputs, and no error left over
        graph.setParam(a, Evaluator.SEED, "");
        assertNotNull(evaluator.output(graph, texture.settings(null), a, "value"));
        assertFalse(evaluator.getErrors().containsKey(a), evaluator.getErrors().toString());
    }

    @Test
    void aSeedSetOnANodeChangesItAloneAndFollowsTheGraphSeed() {
        final TextureGraph texture = new TextureGraph(library);
        final Graph graph = texture.getGraph();
        final String a = graph.add(NOISE, 0, 0).getId();
        final String b = graph.add(NOISE, 0, 0).getId();
        final Evaluator evaluator = new Evaluator(library);

        final float[] before = values(evaluator.output(graph, texture.settings(null), a, "value"));
        final float[] other = values(evaluator.output(graph, texture.settings(null), b, "value"));
        assertFalse(Arrays.equals(before, other), "Unset, each node has a seed of its own");

        graph.setParam(a, Evaluator.SEED, "7");
        final float[] seven = values(evaluator.output(graph, texture.settings(null), a, "value"));
        assertFalse(Arrays.equals(before, seven), "Setting a seed changes the node");
        assertArrayEquals(
                other,
                values(evaluator.output(graph, texture.settings(null), b, "value")),
                "and leaves the others");

        graph.setParam(b, Evaluator.SEED, " 7 ");
        assertArrayEquals(
                seven,
                values(evaluator.output(graph, texture.settings(null), b, "value")),
                "The same seed on two nodes of a type gives the same noise");

        texture.setSeed(texture.getSeed() + 1);
        assertFalse(
                Arrays.equals(
                        seven, values(evaluator.output(graph, texture.settings(null), a, "value"))),
                "The graph's seed still changes a node's own");

        graph.setParam(a, Evaluator.SEED, "");
        texture.setSeed(texture.getSeed() - 1);
        assertArrayEquals(
                before,
                values(evaluator.output(graph, texture.settings(null), a, "value")),
                "Empty again, it is as it was");
    }

    @Test
    void aSeedParameterDrivesANodesSeed() {
        final TextureGraph texture = new TextureGraph(library);
        texture.putParameter(GraphParameter.of("grain", GraphParameter.Kind.SEED).withValue("7"));
        texture.putParameter(GraphParameter.of("tint", GraphParameter.Kind.COLOR));
        final Graph graph = texture.getGraph();
        final String node = graph.add(NOISE, 0, 0).getId();
        final Evaluator evaluator = new Evaluator(library);

        graph.setParam(node, Evaluator.SEED, "7");
        final float[] seven =
                values(evaluator.output(graph, texture.settings(null), node, "value"));
        graph.setParam(node, Evaluator.SEED, "$grain");
        assertArrayEquals(
                seven, values(evaluator.output(graph, texture.settings(null), node, "value")));

        texture.putParameter(GraphParameter.of("grain", GraphParameter.Kind.SEED).withValue("8"));
        assertFalse(
                Arrays.equals(
                        seven,
                        values(evaluator.output(graph, texture.settings(null), node, "value"))),
                "A new value evaluates again");

        graph.setParam(node, Evaluator.SEED, "$tint");
        assertNull(evaluator.output(graph, texture.settings(null), node, "value"));
        assertEquals("tint isn't a seed parameter", evaluator.getErrors().get(node));
        graph.setParam(node, Evaluator.SEED, "lots");
        assertNull(evaluator.output(graph, texture.settings(null), node, "value"));
        assertTrue(evaluator.getErrors().get(node).startsWith("A seed is a whole number"));
    }
}
