package com.ikalagaming.converter.modelgraph.recipe;

import lombok.NonNull;

/**
 * What a model graph node does when what it gives isn't grid parts, like Merge on grid's mesh.
 * Nodes must be deterministic, which lets the evaluator cache them and builds match byte for byte.
 */
@FunctionalInterface
public interface GeometryNode {
    /**
     * Work out what the node gives.
     *
     * @param input The parameters, the recipe's values and the values linked in.
     * @return What it gives, of its output pin's kind.
     */
    Geometry evaluate(@NonNull NodeInput input);
}
