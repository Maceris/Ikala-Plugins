package com.ikalagaming.converter.modelgraph.recipe;

import com.ikalagaming.converter.modelgraph.grid.Part;

import lombok.NonNull;

import java.util.List;

/**
 * What a model graph node does: reads its inputs and parameters and gives the parts it makes. Nodes
 * must be deterministic, which lets the evaluator cache them and builds match byte for byte.
 */
@FunctionalInterface
public interface ModelNode {
    /**
     * Work out the node's parts.
     *
     * @param input The parameters, the recipe's values and the parts linked in.
     * @return The parts, in order.
     */
    List<Part> evaluate(@NonNull NodeInput input);
}
