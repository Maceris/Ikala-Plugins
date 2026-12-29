package com.ikalagaming.factory.world;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Blocks in a map: air where nothing was set, unknown in the cells marked so. */
@RequiredArgsConstructor
final class BlockGrid implements NeighborUpdates.Blocks {

    /** The states of the blocks it holds. */
    private final StateTable states;

    /** The blocks set. */
    private final Map<List<Integer>, Block> blocks = new HashMap<>();

    /** Cells that aren't known, as in chunks not loaded. */
    private final Set<List<Integer>> unknown = new HashSet<>();

    @Override
    public Block block(int x, int y, int z) {
        final List<Integer> at = List.of(x, y, z);
        return unknown.contains(at) ? null : blocks.getOrDefault(at, World.AIR);
    }

    @Override
    public void set(int x, int y, int z, @NonNull Block block) {
        blocks.put(List.of(x, y, z), block);
    }

    /**
     * Set a block by name and state.
     *
     * @param x Its x.
     * @param y Its y.
     * @param z Its z.
     * @param name Its name.
     * @param values Its state values, as text.
     */
    void put(int x, int y, int z, String name, String values) {
        set(x, y, z, states.block(name, values));
    }

    /**
     * Forget what is in a cell, as when its chunk isn't loaded.
     *
     * @param x Its x.
     * @param y Its y.
     * @param z Its z.
     */
    void forget(int x, int y, int z) {
        unknown.add(List.of(x, y, z));
    }

    /**
     * Make changes.
     *
     * @param changes The changes.
     */
    void apply(List<Placing.Change> changes) {
        for (Placing.Change change : changes) {
            set(change.x(), change.y(), change.z(), change.block());
        }
    }

    /**
     * The name of the block somewhere.
     *
     * @param x Its x.
     * @param y Its y.
     * @param z Its z.
     * @return The name.
     */
    String name(int x, int y, int z) {
        return block(x, y, z).getName();
    }

    /**
     * A block's name and state as text.
     *
     * @param x Its x.
     * @param y Its y.
     * @param z Its z.
     * @return The name and values, like {@code t:door[facing=north,...]}.
     */
    String text(int x, int y, int z) {
        return name(x, y, z) + "[" + states.text(states.id(block(x, y, z))) + "]";
    }
}
