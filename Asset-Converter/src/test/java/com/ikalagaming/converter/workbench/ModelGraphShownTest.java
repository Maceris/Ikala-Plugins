package com.ikalagaming.converter.workbench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import com.ikalagaming.converter.modelgraph.recipe.ModelEvaluator;
import com.ikalagaming.converter.modelgraph.recipe.ModelLibrary;
import com.ikalagaming.converter.modelgraph.recipe.RecipeCompiler;
import com.ikalagaming.graphics.ui.graph.model.Graph;

import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * Tests what decides whether the model graph's 3D view is built again: moving a node or adding one
 * that isn't linked leaves the shown model equal, so nothing is rebuilt, while an edit that changes
 * a part doesn't.
 */
class ModelGraphShownTest {
    /** A two-variant recipe: a base and a post whose height is the variant. */
    private static final String RECIPE =
            """
            block model: 1
            slots: [wood]
            variants:
              height: [8, 12]
            name: post_{height}
            parts:
              - name: base
                box: {from: [0, 0, 0], to: [16, 2, 16]}
              - name: post
                box: {from: [6, 2, 6], to: [10, height, 10]}
            """;

    /** The node types. */
    private final ModelLibrary library = new ModelLibrary();

    /** Evaluates the graph, keeping each node's parts between edits, as the panel does. */
    private final ModelEvaluator evaluator = new ModelEvaluator(library);

    /**
     * What the view shows for a variant, evaluated with it last as the panel does.
     *
     * @param graph The graph.
     * @param variant The variant.
     * @return What its mesh is built from.
     */
    private ModelGraphTool.Shown shown(Graph graph, int variant) {
        final List<ModelEvaluator.Model> models = evaluator.evaluate(graph, "post", variant);
        return ModelGraphTool.Shown.of(models.get(variant));
    }

    /**
     * The first node of a type.
     *
     * @param graph The graph.
     * @param type The type.
     * @return Its ID.
     */
    private static String first(Graph graph, String type) {
        return graph.nodes().stream()
                .filter(node -> type.equals(node.getType()))
                .findFirst()
                .orElseThrow()
                .getId();
    }

    /** Layout edits leave the model equal; part and variant changes don't. */
    @Test
    void testOnlyPartChangesRebuild() {
        final Graph graph = RecipeCompiler.compile(library, RECIPE, "post.model.yml").graph();
        final ModelGraphTool.Shown before = shown(graph, 1);

        final String box = first(graph, ModelLibrary.BOX);
        graph.move(box, 500, 700);
        assertEquals(before, shown(graph, 1), "moving a node changed the model");

        graph.add(ModelLibrary.BOX, -400, -400);
        assertEquals(before, shown(graph, 1), "a loose node changed the model");

        assertNotEquals(before, shown(graph, 0), "another variant is another model");

        graph.setParam(box, ModelLibrary.TO, "16, 3, 16");
        assertNotEquals(before, shown(graph, 1), "a changed part kept the model");
    }
}
