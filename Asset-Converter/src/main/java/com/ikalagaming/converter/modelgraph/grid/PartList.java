package com.ikalagaming.converter.modelgraph.grid;

import lombok.Getter;
import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A model's parts, in order, all inside its footprint and each with its own name. Later parts win
 * where two overlap, so the order matters.
 */
public final class PartList {
    /**
     * The cells the model fills. -- GETTER -- The footprint.
     *
     * @return The footprint.
     */
    @Getter private final Footprint footprint;

    /** The parts, in order. */
    private final List<Part> parts = new ArrayList<>();

    /** The parts by name. */
    private final Map<String, Part> byName = new HashMap<>();

    /**
     * Start an empty list.
     *
     * @param footprint The cells the model fills.
     */
    public PartList(@NonNull Footprint footprint) {
        this.footprint = footprint;
    }

    /**
     * Add a part after the others.
     *
     * @param part The part.
     * @return This list.
     * @throws GridException If a part already has its name, or it is outside the footprint.
     */
    public PartList add(@NonNull Part part) {
        if (byName.containsKey(part.name())) {
            throw new GridException("another part has the same name").inPart(part.name());
        }
        final Bounds bounds = part.shape().bounds();
        if (!footprint.contains(bounds)) {
            throw new GridException(
                            Grid.format(bounds.low())
                                    + " to "
                                    + Grid.format(bounds.high())
                                    + " is outside the footprint of "
                                    + footprint
                                    + " cells")
                    .inPart(part.name());
        }
        parts.add(part);
        byName.put(part.name(), part);
        return this;
    }

    /**
     * The parts, in order.
     *
     * @return An unchangeable view.
     */
    public List<Part> parts() {
        return Collections.unmodifiableList(parts);
    }

    /**
     * Find a part.
     *
     * @param name Its name.
     * @return The part, or null if there is none by that name.
     */
    public Part get(@NonNull String name) {
        return byName.get(name);
    }

    /**
     * How many parts there are.
     *
     * @return The count.
     */
    public int size() {
        return parts.size();
    }
}
