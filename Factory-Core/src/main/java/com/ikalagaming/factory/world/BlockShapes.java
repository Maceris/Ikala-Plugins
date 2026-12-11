package com.ikalagaming.factory.world;

import com.ikalagaming.factory.registry.BlockRegistry;
import com.ikalagaming.factory.sim.BlockShape;

import lombok.NonNull;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Every block's shape by its state, shared by the movement views of the server and clients: the
 * collision of the state's form, turned by its orientation, from a {@link StateTable}. Air is
 * empty, and a block the table doesn't know is full.
 */
public final class BlockShapes {

    /** The state key of which way a block faces. */
    public static final String KEY_FACING = OrientKind.KEY_FACING;

    /** The facings, in clockwise order from the one shapes are written for. */
    public static final List<String> FACINGS = OrientKind.SIDES;

    /** The states and what each works out to. */
    private final StateTable table;

    /** The tag of blocks too slick for anything to cling to. */
    public static final String TAG_UNCLIMBABLE = "unclimbable";

    /** The names of blocks too slick to cling to. */
    private final Set<String> unclimbable;

    /** The names of blocks whose open part is a fluid. */
    private final Set<String> fluids;

    /**
     * Shapes from a table of states.
     *
     * @param table The table.
     */
    private BlockShapes(@NonNull StateTable table) {
        this(table, Set.of());
    }

    /**
     * Shapes from a table of states, with the blocks nothing clings to.
     *
     * @param table The table.
     * @param unclimbable The names of blocks too slick to cling to.
     */
    private BlockShapes(@NonNull StateTable table, @NonNull Set<String> unclimbable) {
        this.table = table;
        this.unclimbable = Set.copyOf(unclimbable);
        final Set<String> found = new HashSet<>();
        for (String name : table.names()) {
            table.definition(name)
                    .filter(definition -> definition.medium() == Medium.FLUID)
                    .ifPresent(definition -> found.add(name));
        }
        fluids = Set.copyOf(found);
    }

    /**
     * The shapes of a registry's blocks.
     *
     * @param blocks The blocks.
     * @return The table.
     */
    public static BlockShapes of(@NonNull BlockRegistry blocks) {
        final Set<String> unclimbable = new HashSet<>();
        for (String name : blocks.getNames()) {
            if (blocks.blockHasTag(name, TAG_UNCLIMBABLE)) {
                unclimbable.add(name);
            }
        }
        return new BlockShapes(StateTable.of(blocks), unclimbable);
    }

    /**
     * Shapes from a table of states, with the blocks nothing clings to.
     *
     * @param table The table.
     * @param unclimbable The names of blocks too slick to cling to.
     * @return The shapes.
     */
    public static BlockShapes of(@NonNull StateTable table, @NonNull Set<String> unclimbable) {
        return new BlockShapes(table, unclimbable);
    }

    /**
     * Shapes from a table of states.
     *
     * @param table The table.
     * @return The shapes.
     */
    public static BlockShapes of(@NonNull StateTable table) {
        return new BlockShapes(table);
    }

    /**
     * A table from shapes by block name, as written facing north. Shaped blocks turn by a {@value
     * #KEY_FACING} state of north, east, south or west, as {@link OrientKind#FACING}; whole and
     * empty blocks have no states.
     *
     * @param shapes Each block's shape by full name.
     * @return The table.
     */
    public static BlockShapes of(@NonNull Map<String, BlockShape> shapes) {
        final Map<String, BlockDefinition> definitions = new HashMap<>();
        final StateList facing = new StateList(List.of(KEY_FACING), List.of(FACINGS));
        shapes.forEach(
                (name, shape) -> {
                    final int colon = name.indexOf(':');
                    final BlockDefinition.States states =
                            shape.kind() == BlockShape.Kind.SHAPED
                                    ? new BlockDefinition.States(
                                            facing, OrientKind.FACING, PlaceKind.FACING_PLAYER)
                                    : BlockDefinition.States.NONE;
                    definitions.put(
                            name,
                            new BlockDefinition(
                                    name.substring(0, Math.max(colon, 0)),
                                    name.substring(colon + 1),
                                    null,
                                    List.of(),
                                    shape,
                                    Medium.AIR,
                                    BreakRule.DEFAULT,
                                    states));
                });
        return new BlockShapes(StateTable.of(definitions));
    }

    /**
     * The shape of a block in its state.
     *
     * @param block The block.
     * @return Its shape; full if the table doesn't know it.
     */
    public BlockShape shape(@NonNull Block block) {
        final int id = table.id(block);
        return id == StateTable.UNKNOWN ? BlockShape.FULL : table.shape(id);
    }

    /**
     * What of a block in its state is aimed at and outlined.
     *
     * @param block The block.
     * @return Its outline; full if the table doesn't know it.
     */
    public BlockShape outline(@NonNull Block block) {
        final int id = table.id(block);
        return id == StateTable.UNKNOWN ? BlockShape.FULL : table.outline(id);
    }

    /**
     * The faces of a block's cell a body inside climbs by, as its state turns them.
     *
     * @param block The block.
     * @return A mask of {@code 1 << face}; 0 if the table doesn't know it.
     */
    public int climbFaces(@NonNull Block block) {
        final int id = table.id(block);
        return id == StateTable.UNKNOWN ? 0 : table.climbFaces(id);
    }

    /**
     * Whether something that clings to any surface can hold on to a block.
     *
     * @param block The block.
     * @return False for a block tagged {@value #TAG_UNCLIMBABLE}.
     */
    public boolean holds(@NonNull Block block) {
        return !unclimbable.contains(block.getName());
    }

    /**
     * Whether a block's open part is a fluid to swim in.
     *
     * @param block The block.
     * @return True if its definition's medium is a fluid.
     */
    public boolean fluid(@NonNull Block block) {
        return fluids.contains(block.getName());
    }

    /**
     * Whether a block is in the table.
     *
     * @param name The block's full name.
     * @return True if it has a shape here.
     */
    public boolean contains(@NonNull String name) {
        return table.contains(name);
    }

    /**
     * The names of the blocks in the table.
     *
     * @return The full names, air included.
     */
    public Set<String> names() {
        return table.names();
    }

    /**
     * The states behind the shapes.
     *
     * @return The table.
     */
    public StateTable table() {
        return table;
    }
}
