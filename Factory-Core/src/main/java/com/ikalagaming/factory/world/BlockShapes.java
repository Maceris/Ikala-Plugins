package com.ikalagaming.factory.world;

import com.ikalagaming.factory.kvt.Node;
import com.ikalagaming.factory.registry.BlockRegistry;
import com.ikalagaming.factory.sim.BlockShape;

import lombok.NonNull;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Every block's shape by name and facing, shared by the movement views of the server and clients.
 *
 * <p>A definition's shape is as the block faces north. A block whose state has a {@value
 * #KEY_FACING} of {@code east}, {@code south} or {@code west} gets it turned clockwise, seen from
 * above, by one, two or three quarter turns. Air is empty, and a block the definitions don't name
 * is full.
 */
public final class BlockShapes {

    /** The state key of which way a block faces. */
    public static final String KEY_FACING = "facing";

    /** The facings, in clockwise order from the one shapes are written for. */
    public static final List<String> FACINGS = List.of("north", "east", "south", "west");

    /** Each block's shape for each facing, by name. */
    private final Map<String, BlockShape[]> byName;

    /**
     * A table.
     *
     * @param byName Each block's shape for each facing, by name, not shared.
     */
    private BlockShapes(Map<String, BlockShape[]> byName) {
        this.byName = byName;
    }

    /**
     * The shapes of every defined block, with air.
     *
     * @param blocks The block definitions.
     * @return A table to share between views.
     */
    public static BlockShapes of(@NonNull BlockRegistry blocks) {
        final Map<String, BlockShape> shapes = new HashMap<>();
        for (String name : blocks.getNames()) {
            blocks.find(name).ifPresent(definition -> shapes.put(name, definition.shape()));
        }
        return of(shapes);
    }

    /**
     * The shapes of some blocks, by name as they face north, with air.
     *
     * @param shapes The shapes.
     * @return A table.
     */
    public static BlockShapes of(@NonNull Map<String, BlockShape> shapes) {
        final Map<String, BlockShape[]> byName = new HashMap<>();
        shapes.forEach(
                (name, shape) -> {
                    final BlockShape[] turned = new BlockShape[FACINGS.size()];
                    for (int turns = 0; turns < turned.length; ++turns) {
                        turned[turns] = shape.turned(turns);
                    }
                    byName.put(name, turned);
                });
        byName.put(World.AIR_NAME, new BlockShape[] {BlockShape.EMPTY});
        return new BlockShapes(byName);
    }

    /**
     * A block's shape.
     *
     * @param block The block, with its state.
     * @return Its shape, turned by its facing; {@link BlockShape#FULL} if it isn't defined.
     */
    public BlockShape shape(@NonNull Block block) {
        final BlockShape[] turned = byName.get(block.getName());
        if (turned == null) {
            return BlockShape.FULL;
        }
        return turned.length == 1 ? turned[0] : turned[quarterTurns(block)];
    }

    /**
     * Whether a block is defined, air included.
     *
     * @param name The block's full name.
     * @return True if it is.
     */
    public boolean contains(@NonNull String name) {
        return byName.containsKey(name);
    }

    /**
     * Every defined block's name, air included.
     *
     * @return The names.
     */
    public Set<String> names() {
        return Set.copyOf(byName.keySet());
    }

    /**
     * How many quarter turns clockwise a block's facing is from north.
     *
     * @param block The block.
     * @return 0 to 3; 0 without a facing or with one that isn't known.
     */
    static int quarterTurns(@NonNull Block block) {
        if (block.getData() instanceof Node state && state.hasChild(KEY_FACING)) {
            final Object facing = state.get(KEY_FACING);
            final int turns = FACINGS.indexOf(String.valueOf(facing));
            return Math.max(turns, 0);
        }
        return 0;
    }
}
