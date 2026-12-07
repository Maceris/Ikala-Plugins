package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.registry.BlockRegistry;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.BlockShapes;
import com.ikalagaming.factory.world.Medium;
import com.ikalagaming.factory.world.StateTable;

import lombok.NonNull;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Every block state's {@link NavCell}, shared by the threads that build nav chunks. A block the
 * definitions don't name is full, as it is for movement.
 */
public final class NavBlocks {

    /** Each block's shape and climbable faces, by state. */
    private final BlockShapes shapes;

    /** Each block's medium by name; a block not here is in air. */
    private final Map<String, Medium> media;

    /** The cells worked out so far, by block state. */
    private final Map<Block, NavCell> cells = new ConcurrentHashMap<>();

    /**
     * A table.
     *
     * @param shapes Each block's shape.
     * @param media Each block's medium, not shared.
     */
    private NavBlocks(BlockShapes shapes, Map<String, Medium> media) {
        this.shapes = shapes;
        this.media = media;
    }

    /**
     * The cells of every defined block.
     *
     * @param blocks The block definitions.
     * @return The table.
     */
    public static NavBlocks of(@NonNull BlockRegistry blocks) {
        final Map<String, Medium> media = new HashMap<>();
        for (String name : blocks.getNames()) {
            blocks.find(name).ifPresent(definition -> media.put(name, definition.medium()));
        }
        return new NavBlocks(BlockShapes.of(blocks), media);
    }

    /**
     * The cells of some blocks.
     *
     * @param shapes Each block's shape as it faces north, by name.
     * @param media Each block's medium, by name; blocks not named are in air.
     * @return The table.
     */
    public static NavBlocks of(
            @NonNull Map<String, BlockShape> shapes, @NonNull Map<String, Medium> media) {
        return new NavBlocks(BlockShapes.of(shapes), new HashMap<>(media));
    }

    /**
     * The cells of the blocks in a table of states.
     *
     * @param table The states.
     * @param media Each block's medium, by name; blocks not named are in air.
     * @return The table.
     */
    public static NavBlocks of(@NonNull StateTable table, @NonNull Map<String, Medium> media) {
        return new NavBlocks(BlockShapes.of(table), new HashMap<>(media));
    }

    /**
     * Each block's shape, as movement sees it.
     *
     * @return The shapes.
     */
    public BlockShapes shapes() {
        return shapes;
    }

    /**
     * A block state's cell.
     *
     * @param block The block, with its state.
     * @return Its cell.
     */
    public NavCell cell(@NonNull Block block) {
        return cells.computeIfAbsent(
                block,
                key ->
                        NavCell.of(
                                shapes.shape(key),
                                media.getOrDefault(key.getName(), Medium.AIR),
                                shapes.climbFaces(key)));
    }
}
