package com.ikalagaming.converter.texgraph;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.ikalagaming.graphics.ui.graph.model.Graph;

/** A texture node to run on its own, with its parameters and scalar inputs as formulas. */
final class NodeRun {
    /** The width and height of what it makes. */
    static final int SIZE = 16;

    private static final TextureLibrary LIBRARY = TextureLibraries.standard();

    private static final Evaluator.Settings SETTINGS = new Evaluator.Settings(SIZE, SIZE, 11, null);

    private final Graph graph = LIBRARY.newGraph();

    private final String node;

    NodeRun(String type) {
        node = graph.add(type, 400, 0).getId();
    }

    NodeRun set(String param, String value) {
        graph.setParam(node, param, value);
        return this;
    }

    /** Link a scalar made by a formula into an input. */
    NodeRun in(String pin, String formula) {
        formula(formula, node, pin);
        return this;
    }

    /** Link a color made of four formulas into an input. */
    NodeRun color(String pin, String r, String g, String b, String a) {
        final String combine = graph.add("channels/combine", 200, 0).getId();
        formula(r, combine, "r");
        formula(g, combine, "g");
        formula(b, combine, "b");
        formula(a, combine, "a");
        graph.link(combine, "color", node, pin);
        return this;
    }

    /** Link coordinates made of two formulas into an input. */
    NodeRun coordinates(String pin, String u, String v) {
        final String append = graph.add("channels/append", 200, 0).getId();
        formula(u, append, "a");
        formula(v, append, "b");
        graph.link(append, "coordinates", node, pin);
        return this;
    }

    private void formula(String formula, String target, String pin) {
        final String expression = graph.add(Expression.TYPE, 0, 0).getId();
        graph.setParam(expression, Expression.FORMULA, formula);
        graph.link(expression, "result", target, pin);
    }

    Plane out(String pin) {
        final Evaluator evaluator = new Evaluator(LIBRARY);
        final Plane plane = evaluator.output(graph, SETTINGS, node, pin);
        assertNotNull(plane, () -> "No output: " + evaluator.getErrors());
        return plane;
    }

    /** Why the node can't make an output. */
    String error(String pin) {
        final Evaluator evaluator = new Evaluator(LIBRARY);
        assertNull(evaluator.output(graph, SETTINGS, node, pin));
        final String error = evaluator.getErrors().get(node);
        assertNotNull(error);
        return error;
    }
}
