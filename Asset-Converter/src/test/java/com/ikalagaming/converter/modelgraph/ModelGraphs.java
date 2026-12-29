package com.ikalagaming.converter.modelgraph;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ikalagaming.graphics.ui.graph.model.Graph;

/** Puts model graphs together, a node at a time. */
public final class ModelGraphs {
    /** Static methods only. */
    private ModelGraphs() {}

    /**
     * Add a node with settings.
     *
     * @param graph The graph.
     * @param type Its type.
     * @param settings Its settings, key then value.
     * @return Its ID.
     */
    public static String node(Graph graph, String type, String... settings) {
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
    public static void link(Graph graph, String from, String fromPin, String to, String toPin) {
        assertEquals(
                Graph.LinkResult.LINKED, graph.link(from, fromPin, to, toPin), from + " > " + to);
    }
}
