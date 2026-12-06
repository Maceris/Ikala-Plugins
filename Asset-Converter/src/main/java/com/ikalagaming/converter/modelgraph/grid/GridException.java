package com.ikalagaming.converter.modelgraph.grid;

import lombok.NonNull;

/**
 * Geometry that breaks a grid rule: a box whose far corner isn't past its near one, a part outside
 * its footprint, two parts with one name. The message is written for whoever wrote the recipe.
 */
public class GridException extends IllegalArgumentException {
    private static final long serialVersionUID = 1L;

    /**
     * Report a broken rule.
     *
     * @param message What is wrong, in a recipe's terms.
     */
    public GridException(@NonNull String message) {
        super(message);
    }

    /**
     * The same problem, said to be in a part.
     *
     * @param part The part's name.
     * @return A new exception whose message starts with the part.
     */
    public GridException inPart(@NonNull String part) {
        final GridException named = new GridException("part " + part + ": " + getMessage());
        named.initCause(this);
        return named;
    }
}
