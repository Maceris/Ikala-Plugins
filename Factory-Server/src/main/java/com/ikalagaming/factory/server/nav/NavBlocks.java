package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.registry.BlockRegistry;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.BlockShapes;
import com.ikalagaming.factory.world.Medium;
import com.ikalagaming.factory.world.StateTable;

import lombok.NonNull;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Every block state's {@link NavCell}, shared by the threads that build nav chunks. A block the
 * definitions don't name is full, as it is for movement.
 */
public final class NavBlocks {

    /** The tag of doors and gates. */
    public static final String TAG_DOOR = "door";

    /** The tag of blocks that hurt what is in or on them. */
    public static final String TAG_HARMFUL = "harmful";

    /** The state key that says whether a door is open. */
    public static final String KEY_OPEN = "open";

    /** The value of {@link #KEY_OPEN} for an open door. */
    public static final String OPEN = "true";

    /** Each block's shape and climbable faces, by state. */
    private final BlockShapes shapes;

    /** Each block's medium by name; a block not here is in air. */
    private final Map<String, Medium> media;

    /** The blocks that are doors, by name. */
    private final Set<String> doors;

    /** The blocks that are harmful, by name. */
    private final Set<String> harmful;

    /** The cells worked out so far, by block state. */
    private final Map<Block, NavCell> cells = new ConcurrentHashMap<>();

    /**
     * A table.
     *
     * @param shapes Each block's shape.
     * @param media Each block's medium, not shared.
     * @param doors The doors' names, not shared.
     * @param harmful The harmful blocks' names, not shared.
     */
    private NavBlocks(
            BlockShapes shapes, Map<String, Medium> media, Set<String> doors, Set<String> harmful) {
        this.shapes = shapes;
        this.media = media;
        this.doors = doors;
        this.harmful = harmful;
    }

    /**
     * The cells of every defined block.
     *
     * @param blocks The block definitions.
     * @return The table.
     */
    public static NavBlocks of(@NonNull BlockRegistry blocks) {
        final Map<String, Medium> media = new HashMap<>();
        final Set<String> doors = new HashSet<>();
        final Set<String> harmful = new HashSet<>();
        for (String name : blocks.getNames()) {
            blocks.find(name)
                    .ifPresent(
                            definition -> {
                                media.put(name, definition.medium());
                                if (blocks.blockHasTag(definition, TAG_DOOR)) {
                                    doors.add(name);
                                }
                                if (blocks.blockHasTag(definition, TAG_HARMFUL)) {
                                    harmful.add(name);
                                }
                            });
        }
        return new NavBlocks(BlockShapes.of(blocks), media, doors, harmful);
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
        return new NavBlocks(BlockShapes.of(shapes), new HashMap<>(media), Set.of(), Set.of());
    }

    /**
     * The cells of the blocks in a table of states.
     *
     * @param table The states.
     * @param media Each block's medium, by name; blocks not named are in air.
     * @return The table.
     */
    public static NavBlocks of(@NonNull StateTable table, @NonNull Map<String, Medium> media) {
        return of(table, media, Set.of(), Set.of());
    }

    /**
     * The cells of the blocks in a table of states, some of them doors or harmful.
     *
     * @param table The states.
     * @param media Each block's medium, by name; blocks not named are in air.
     * @param doors The names of the blocks tagged {@value #TAG_DOOR}.
     * @param harmful The names of the blocks tagged {@value #TAG_HARMFUL}.
     * @return The table.
     */
    public static NavBlocks of(
            @NonNull StateTable table,
            @NonNull Map<String, Medium> media,
            @NonNull Set<String> doors,
            @NonNull Set<String> harmful) {
        return of(table, media, doors, harmful, Set.of());
    }

    /**
     * The cells of the blocks in a table of states, some of them doors, harmful or too slick to
     * cling to.
     *
     * @param table The states.
     * @param media Each block's medium, by name; blocks not named are in air.
     * @param doors The names of the blocks tagged {@value #TAG_DOOR}.
     * @param harmful The names of the blocks tagged {@value #TAG_HARMFUL}.
     * @param unclimbable The names of the blocks tagged {@value BlockShapes#TAG_UNCLIMBABLE}.
     * @return The table.
     */
    public static NavBlocks of(
            @NonNull StateTable table,
            @NonNull Map<String, Medium> media,
            @NonNull Set<String> doors,
            @NonNull Set<String> harmful,
            @NonNull Set<String> unclimbable) {
        return new NavBlocks(
                BlockShapes.of(table, unclimbable),
                new HashMap<>(media),
                Set.copyOf(doors),
                Set.copyOf(harmful));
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
                                shapes.climbFaces(key),
                                marks(key)));
    }

    /**
     * What navigation marks a block state with: whether it is a door, open, harmful, or too slick
     * to cling to.
     *
     * @param block The block, with its state.
     * @return The {@link NavCell} mark bits.
     */
    private int marks(Block block) {
        int marks = 0;
        if (!shapes.holds(block)) {
            marks |= NavCell.SLICK;
        }
        if (harmful.contains(block.getName())) {
            marks |= NavCell.HARMFUL;
        }
        if (doors.contains(block.getName())) {
            marks |= NavCell.DOOR;
            final StateTable table = shapes.table();
            final int id = table.id(block);
            if (id != StateTable.UNKNOWN
                    && OPEN.equals(
                            table.states(block.getName()).value(table.state(id), KEY_OPEN))) {
                marks |= NavCell.OPEN;
            }
        }
        return marks;
    }
}
