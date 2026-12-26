package com.ikalagaming.factory.world;

import com.ikalagaming.factory.registry.Registries;
import com.ikalagaming.factory.sim.Aim;
import com.ikalagaming.factory.sim.Angle;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.Frames;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerSimulation;

import lombok.Getter;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The rules for where a player's placed block goes, the same on the server and on clients, which
 * predict it. See the Block States design doc, "Placing and Breaking". Immutable.
 */
@Slf4j
public final class Placing {

    /**
     * The fewest command frames between one place and the next, about 0.2 s: holding the button
     * places again this often, and the server refuses anything faster.
     */
    public static final int REPEAT_FRAMES = (int) Frames.ofMillis(200);

    /** The tag of blocks a placed block takes the place of, like a tuft of grass. */
    public static final String REPLACEABLE_TAG = "replaceable";

    /** The blocks at positions, by full name. */
    @FunctionalInterface
    public interface BlockNames {
        /**
         * The block at a position.
         *
         * @param x Its x.
         * @param y Its y.
         * @param z Its z.
         * @return The block's full name, or null where the blocks aren't known.
         */
        String name(int x, int y, int z);
    }

    /** The blocks at positions, with their states. */
    @FunctionalInterface
    public interface BlockAt {
        /**
         * The block at a position.
         *
         * @param x Its x.
         * @param y Its y.
         * @param z Its z.
         * @return The block, or null where the blocks aren't known.
         */
        Block block(int x, int y, int z);
    }

    /** Each side's step in x, by its index in {@link OrientKind#SIDES}. */
    private static final int[] SIDE_X = {0, 1, 0, -1};

    /** Each side's step in z, by its index in {@link OrientKind#SIDES}. */
    private static final int[] SIDE_Z = {-1, 0, 1, 0};

    /**
     * Where a block goes.
     *
     * @param x Its x.
     * @param y Its y.
     * @param z Its z.
     */
    public record Target(int x, int y, int z) {}

    /**
     * A block a change beside it changes in turn.
     *
     * @param x Its x.
     * @param y Its y.
     * @param z Its z.
     * @param block What it becomes.
     */
    public record Change(int x, int y, int z, @NonNull Block block) {}

    /** Blocks that can be placed: those with an item of the same name. */
    private final Set<String> placeable;

    /**
     * Items whose use places a block other than their own without using them up, like a flint and
     * steel's fire, to that block's full name.
     */
    private final Map<String, String> uses;

    /** Blocks a placed block takes the place of, besides air. */
    private final Set<String> replaceable;

    /** The blocks' states, for working out the state a block is placed in. */
    private final StateTable states;

    /**
     * The rules of doors over the same blocks. -- GETTER -- The door rules.
     *
     * @return The rules.
     */
    @Getter private final Doors doors;

    /**
     * Rules from lists of blocks.
     *
     * @param placeable The blocks that can be placed, each from the item of its name.
     * @param replaceable The blocks a placed block may take the place of; air always is.
     */
    public Placing(@NonNull Set<String> placeable, @NonNull Set<String> replaceable) {
        this(placeable, replaceable, StateTable.of(Map.of()));
    }

    /**
     * Rules from lists of blocks and their states.
     *
     * @param placeable The blocks that can be placed, each from the item of its name.
     * @param replaceable The blocks a placed block may take the place of; air always is.
     * @param states The blocks' states and how placing sets them.
     */
    public Placing(
            @NonNull Set<String> placeable,
            @NonNull Set<String> replaceable,
            @NonNull StateTable states) {
        this(placeable, Map.of(), replaceable, states);
    }

    /**
     * Rules from lists of blocks and their states, and items that place other blocks.
     *
     * @param placeable The blocks that can be placed, each from the item of its name.
     * @param uses Items whose use places another block without using them up, to that block.
     * @param replaceable The blocks a placed block may take the place of; air always is.
     * @param states The blocks' states and how placing sets them.
     */
    public Placing(
            @NonNull Set<String> placeable,
            @NonNull Map<String, String> uses,
            @NonNull Set<String> replaceable,
            @NonNull StateTable states) {
        this.placeable = Set.copyOf(placeable);
        this.uses = Map.copyOf(uses);
        this.replaceable = Set.copyOf(replaceable);
        this.states = states;
        doors = new Doors(states);
    }

    /**
     * The rules for loaded definitions: every block with an item of its name can be placed, items
     * whose use places a known block place it, and fluids and blocks tagged {@value
     * #REPLACEABLE_TAG} are replaced.
     *
     * @param registries The definitions.
     * @return The rules.
     */
    public static Placing of(@NonNull Registries registries) {
        final Set<String> placeable = new HashSet<>();
        final Map<String, String> uses = new HashMap<>();
        final Set<String> replaceable = new HashSet<>();
        final var blocks = registries.getBlockRegistry();
        final var items = registries.getItemRegistry();
        for (String name : blocks.getNames()) {
            if (items.containsKey(name)) {
                placeable.add(name);
            }
            final BlockDefinition definition = blocks.find(name).orElseThrow();
            if (definition.medium() == Medium.FLUID
                    || blocks.blockHasTag(definition, REPLACEABLE_TAG)) {
                replaceable.add(name);
            }
        }
        for (String name : items.getNames()) {
            final String places = items.find(name).orElseThrow().places();
            if (places == null) {
                continue;
            }
            if (blocks.containsKey(places)) {
                uses.put(name, places);
            } else {
                log.warn("Item {} places {}, which isn't a block", name, places);
            }
        }
        return new Placing(placeable, uses, replaceable, StateTable.of(blocks));
    }

    /**
     * The block a placed item becomes, in the state its place kind works out from how it was
     * placed. See the Block States design doc, "Placement Rules".
     *
     * @param item The full name of the block put down, from {@link #blockOf} an item.
     * @param hit The block aimed at, and the face and height the aim went in at.
     * @param target Where the block goes.
     * @param yaw Which way the player looks, in binary angles.
     * @param blocks The blocks around, for stairs to find their neighbors.
     * @return The block, or null if it can't be placed this way, like a ladder on a floor, or where
     *     it wouldn't have the support it needs, like a ladder against glass's edge or air, or a
     *     door whose upper half has no room. A door's upper half is {@link #alsoPlaced}.
     */
    public Block placed(
            @NonNull String item,
            @NonNull Aim.Hit hit,
            @NonNull Target target,
            int yaw,
            @NonNull BlockAt blocks) {
        final BlockDefinition definition = states.definition(item).orElse(null);
        if (definition == null) {
            return new Block(item, null);
        }
        final StateList list = definition.states().list();
        final int face = hit.face();
        final int looking = side(yaw);
        int state = 0;
        switch (definition.states().place()) {
            case PLAIN -> {
                // The default state
            }
            case FACING_PLAYER ->
                    state = list.with(state, OrientKind.KEY_FACING, OrientKind.SIDES.get(looking));
            case FACING_FACE -> {
                if (face == Aim.UP || face == Aim.DOWN) {
                    return null;
                }
                // Into the face: toward the block the face belongs to
                state = list.with(state, OrientKind.KEY_FACING, OrientKind.facingOf(face ^ 1));
            }
            case AXIS_FACE ->
                    state = list.with(state, OrientKind.KEY_AXIS, OrientKind.AXES.get(face / 2));
            case SLAB -> state = list.with(state, OrientKind.KEY_HALF, half(hit, target));
            case STAIRS -> {
                state = list.with(state, OrientKind.KEY_FACING, OrientKind.SIDES.get(looking));
                final String half = half(hit, target);
                state = list.with(state, OrientKind.KEY_HALF, half);
                state =
                        list.with(
                                state,
                                OrientKind.KEY_SHAPE,
                                stairShape(looking, half, target, blocks));
            }
            case DOOR -> {
                final Block above = blocks.block(target.x(), target.y() + 1, target.z());
                if (above == null || !replaceable(above.getName())) {
                    return null;
                }
                state = list.with(state, OrientKind.KEY_FACING, OrientKind.SIDES.get(looking));
                state = list.with(state, OrientKind.KEY_HALF, OrientKind.LOWER);
                state =
                        list.with(
                                state,
                                OrientKind.KEY_HINGE,
                                doors.hinge(item, looking, target, hit, blocks));
            }
            case FLOOR_OR_WALL -> {
                state =
                        list.with(
                                list.with(state, OrientKind.KEY_ATTACH, OrientKind.FLOOR),
                                OrientKind.KEY_FACING,
                                OrientKind.SIDES.get(looking));
                if (face != Aim.UP && face != Aim.DOWN) {
                    // Against the side clicked, unless it wouldn't hold it, like glass's edge
                    final int wall =
                            list.with(
                                    list.with(state, OrientKind.KEY_ATTACH, OrientKind.WALL),
                                    OrientKind.KEY_FACING,
                                    OrientKind.facingOf(face ^ 1));
                    if (states.supported(
                            states.id(item, wall), target.x(), target.y(), target.z(), blocks)) {
                        state = wall;
                    }
                }
            }
            case FENCE -> state = fenceState(list, state, target, blocks);
            case BED -> {
                final Block ahead =
                        blocks.block(
                                target.x() + SIDE_X[looking],
                                target.y(),
                                target.z() + SIDE_Z[looking]);
                if (ahead == null || !replaceable(ahead.getName())) {
                    return null;
                }
                state = list.with(state, OrientKind.KEY_FACING, OrientKind.SIDES.get(looking));
                state = list.with(state, OrientKind.KEY_PART, OrientKind.FOOT);
            }
        }
        final int id = states.id(item, state);
        if (!states.supported(id, target.x(), target.y(), target.z(), blocks)) {
            return null;
        }
        return states.block(id);
    }

    /**
     * The other blocks a placed block puts down beside its own cell: a door's upper half above it,
     * a bed's head ahead of its foot.
     *
     * @param placed The block {@link #placed} gave.
     * @param target Where it goes.
     * @return The other cells and their blocks; empty for a block of one cell.
     */
    public List<Change> alsoPlaced(@NonNull Block placed, @NonNull Target target) {
        final Block upper = doors.upperOf(placed);
        if (upper != null) {
            return List.of(new Change(target.x(), target.y() + 1, target.z(), upper));
        }
        final int id = states.id(placed);
        if (id == StateTable.UNKNOWN
                || !OrientKind.FOOT.equals(states.value(id, OrientKind.KEY_PART))
                || states.definition(placed.getName()).orElseThrow().states().orient()
                        != OrientKind.BED) {
            return List.of();
        }
        final int face = states.otherHalf(id);
        final StateList list = states.definition(placed.getName()).orElseThrow().states().list();
        final Block head =
                states.block(
                        states.id(
                                placed.getName(),
                                list.with(states.state(id), OrientKind.KEY_PART, OrientKind.HEAD)));
        return List.of(
                new Change(
                        target.x() + Aim.stepX(face),
                        target.y() + Aim.stepY(face),
                        target.z() + Aim.stepZ(face),
                        head));
    }

    /**
     * The side a player looks toward.
     *
     * @param yaw Which way they look, in binary angles.
     * @return The side's index in {@link OrientKind#SIDES}.
     */
    static int side(int yaw) {
        return Math.floorMod(Math.floorDiv(yaw + Angle.QUARTER / 2, Angle.QUARTER), 4);
    }

    /**
     * The half a stair or slab is placed in: the top against the underside of a block or the upper
     * half of a side, else the bottom.
     *
     * @param hit The block aimed at.
     * @param target Where the block goes.
     * @return {@link OrientKind#TOP} or {@link OrientKind#BOTTOM}.
     */
    private static String half(Aim.Hit hit, Target target) {
        final boolean top =
                hit.face() == Aim.DOWN
                        || (hit.face() != Aim.UP
                                && hit.hitY() - ((long) target.y() << Fixed.SHIFT) > Fixed.ONE / 2);
        return top ? OrientKind.TOP : OrientKind.BOTTOM;
    }

    /**
     * The shape a stair takes from the stairs in front of and behind it, as Minecraft works it out:
     * a stair behind it turned across makes an outer corner, one in front turned across an inner
     * corner, unless a stair beside it already lines up with this one.
     *
     * @param facing The new stair's facing, as an index in {@link OrientKind#SIDES}.
     * @param half Its half.
     * @param at Where it goes.
     * @param blocks The blocks around.
     * @return The shape, from {@link OrientKind#STAIR_SHAPES}.
     */
    private String stairShape(int facing, String half, Target at, BlockAt blocks) {
        final int counterclockwise = (facing + 3) % 4;
        final int behind = stairFacing(blocks, at, facing, half);
        if (behind >= 0
                && behind % 2 != facing % 2
                && canTurn(blocks, at, (behind + 2) % 4, facing, half)) {
            return behind == counterclockwise ? OrientKind.OUTER_LEFT : OrientKind.OUTER_RIGHT;
        }
        final int front = stairFacing(blocks, at, (facing + 2) % 4, half);
        if (front >= 0 && front % 2 != facing % 2 && canTurn(blocks, at, front, facing, half)) {
            return front == counterclockwise ? OrientKind.INNER_LEFT : OrientKind.INNER_RIGHT;
        }
        return OrientKind.STRAIGHT;
    }

    /**
     * The stairs beside a cell that take a new shape now that the cell changed, as Minecraft's
     * stairs follow their neighbors: a stair's shape comes only from the facing and half of the
     * stairs on its four sides, so the stairs beside the changed cell are all that can change, and
     * their new shapes change nothing further.
     *
     * @param x The changed cell's x.
     * @param y Its y.
     * @param z Its z.
     * @param blocks The blocks, with the change made.
     * @return The stairs that change, with their new shapes; empty if none do.
     */
    public List<Change> reshapedAround(int x, int y, int z, @NonNull BlockAt blocks) {
        List<Change> out = List.of();
        for (int side = 0; side < SIDE_X.length; ++side) {
            final int sideX = x + SIDE_X[side];
            final int sideZ = z + SIDE_Z[side];
            final Block reshaped = reshaped(sideX, y, sideZ, blocks);
            if (reshaped != null) {
                if (out.isEmpty()) {
                    out = new ArrayList<>();
                }
                out.add(new Change(sideX, y, sideZ, reshaped));
            }
        }
        return out;
    }

    /**
     * A stair or fence with the shape its neighbors give it now.
     *
     * @param x The block's x.
     * @param y Its y.
     * @param z Its z.
     * @param blocks The blocks around.
     * @return The block in its new shape, or null if it isn't a stair or fence or its shape doesn't
     *     change.
     */
    Block reshaped(int x, int y, int z, @NonNull BlockAt blocks) {
        final Block block = blocks.block(x, y, z);
        if (block == null) {
            return null;
        }
        final int id = states.id(block);
        if (id == StateTable.UNKNOWN) {
            return null;
        }
        final OrientKind orient =
                states.definition(block.getName()).orElseThrow().states().orient();
        if (orient == OrientKind.FENCE) {
            final StateList list = states.definition(block.getName()).orElseThrow().states().list();
            final int state = states.state(id);
            final int joined = fenceState(list, state, new Target(x, y, z), blocks);
            return joined == state ? null : states.block(states.id(block.getName(), joined));
        }
        if (orient != OrientKind.STAIRS) {
            return null;
        }
        final int facing = OrientKind.SIDES.indexOf(states.value(id, OrientKind.KEY_FACING));
        final String half = states.value(id, OrientKind.KEY_HALF);
        final String shape = stairShape(facing, half, new Target(x, y, z), blocks);
        if (shape.equals(states.value(id, OrientKind.KEY_SHAPE))) {
            return null;
        }
        final StateList list = states.definition(block.getName()).orElseThrow().states().list();
        return states.block(
                states.id(
                        block.getName(), list.with(states.state(id), OrientKind.KEY_SHAPE, shape)));
    }

    /**
     * A fence's state joined toward each side where it should be: toward another fence, or a block
     * whose side toward it is solid, like a wall. Sides whose blocks aren't known keep what they
     * have, so a fence at the edge of what is loaded doesn't change.
     *
     * @param list The fence's states.
     * @param state Its state now.
     * @param at Where it is.
     * @param blocks The blocks around.
     * @return The joined state.
     */
    private int fenceState(StateList list, int state, Target at, BlockAt blocks) {
        int joined = state;
        for (int side = 0; side < SIDE_X.length; ++side) {
            final Block beside = blocks.block(at.x() + SIDE_X[side], at.y(), at.z() + SIDE_Z[side]);
            if (beside == null) {
                continue;
            }
            joined =
                    list.with(
                            joined,
                            OrientKind.SIDES.get(side),
                            joinsFence(beside, side) ? OrientKind.OPEN : OrientKind.CLOSED);
        }
        return joined;
    }

    /**
     * Whether a fence joins the block on one of its sides.
     *
     * @param beside The block on that side.
     * @param side The side, as an index in {@link OrientKind#SIDES}.
     * @return True for another fence, the end of a gate, or a block whose face toward the fence is
     *     solid.
     */
    private boolean joinsFence(Block beside, int side) {
        final int id = states.id(beside);
        if (id == StateTable.UNKNOWN) {
            return false;
        }
        if (states.definition(beside.getName()).orElseThrow().states().orient()
                == OrientKind.FENCE) {
            return true;
        }
        if (states.definition(beside.getName()).orElseThrow().states().orient()
                == OrientKind.GATE) {
            // A gate's ends are to the left and right of the way it faces
            final int facing = OrientKind.SIDES.indexOf(states.value(id, OrientKind.KEY_FACING));
            return (facing + side) % 2 == 1;
        }
        // The face of the block beside that touches the fence is the opposite one
        final int face = OrientKind.faceOf(OrientKind.SIDES.get(side)) ^ 1;
        return (states.solidFaces(id) & 1 << face) != 0;
    }

    /**
     * Whether a stair may turn a corner toward a side: not when the stair on that side lines up
     * with it already.
     *
     * @param blocks The blocks around.
     * @param at The stair.
     * @param side The side, as an index in {@link OrientKind#SIDES}.
     * @param facing The stair's facing.
     * @param half Its half.
     * @return True if it may.
     */
    private boolean canTurn(BlockAt blocks, Target at, int side, int facing, String half) {
        return stairFacing(blocks, at, side, half) != facing;
    }

    /**
     * The facing of a stair beside a position, when it is in the same half.
     *
     * @param blocks The blocks around.
     * @param at The position.
     * @param side Which side to look, as an index in {@link OrientKind#SIDES}.
     * @param half The half it must be in.
     * @return Its facing as an index in {@link OrientKind#SIDES}, or -1 if there is no such stair.
     */
    private int stairFacing(BlockAt blocks, Target at, int side, String half) {
        final Block block = blocks.block(at.x() + SIDE_X[side], at.y(), at.z() + SIDE_Z[side]);
        if (block == null) {
            return -1;
        }
        final int id = states.id(block);
        if (id == StateTable.UNKNOWN
                || states.definition(block.getName()).orElseThrow().states().orient()
                        != OrientKind.STAIRS
                || !half.equals(states.value(id, OrientKind.KEY_HALF))) {
            return -1;
        }
        return OrientKind.SIDES.indexOf(states.value(id, OrientKind.KEY_FACING));
    }

    /**
     * Whether an item places a block, the block of its own name.
     *
     * @param item The item's full name.
     * @return True if it does.
     */
    public boolean placeable(@NonNull String item) {
        return placeable.contains(item);
    }

    /**
     * The block placing or using an item puts down: its own block, or the block its use places.
     *
     * @param item The item's full name.
     * @return The block's full name, or null if it puts none down.
     */
    public String blockOf(@NonNull String item) {
        return placeable.contains(item) ? item : uses.get(item);
    }

    /**
     * Whether putting down an item's block uses one of the item up: true for a block's own item,
     * false for an item whose use places a block, like a flint and steel.
     *
     * @param item The item's full name.
     * @return True if one is used up.
     */
    public boolean usedUp(@NonNull String item) {
        return placeable.contains(item);
    }

    /**
     * Whether a placed block takes the place of a block.
     *
     * @param block The block's full name.
     * @return True for air, fluids and blocks tagged {@value #REPLACEABLE_TAG}.
     */
    public boolean replaceable(@NonNull String block) {
        return World.AIR_NAME.equals(block) || replaceable.contains(block);
    }

    /**
     * Where a block placed on an aimed face goes: into the aimed cell if what is there is
     * replaceable, otherwise into the cell beside the face, if that one is.
     *
     * @param hit What is aimed at.
     * @param blocks The blocks.
     * @return Where it goes, or null if nowhere.
     */
    public Target target(@NonNull Aim.Hit hit, @NonNull BlockNames blocks) {
        final String aimed = blocks.name(hit.x(), hit.y(), hit.z());
        if (aimed == null) {
            return null;
        }
        if (replaceable(aimed)) {
            return new Target(hit.x(), hit.y(), hit.z());
        }
        final String beside = blocks.name(hit.besideX(), hit.besideY(), hit.besideZ());
        return beside != null && replaceable(beside)
                ? new Target(hit.besideX(), hit.besideY(), hit.besideZ())
                : null;
    }

    /**
     * Whether a block's shape at a position would overlap a player's box. Touching isn't
     * overlapping, so a block can go right under a player's feet.
     *
     * @param shape The block's shape.
     * @param target Where it goes.
     * @param player Where the player is.
     * @return True if any of its boxes overlaps the player.
     */
    public static boolean overlaps(
            @NonNull BlockShape shape, @NonNull Target target, @NonNull Movement player) {
        final long minX = player.x() - PlayerSimulation.HALF_WIDTH;
        final long maxX = player.x() + PlayerSimulation.HALF_WIDTH;
        final long minY = player.y();
        final long maxY = player.y() + PlayerSimulation.HEIGHT;
        final long minZ = player.z() - PlayerSimulation.HALF_WIDTH;
        final long maxZ = player.z() + PlayerSimulation.HALF_WIDTH;
        final long cellX = (long) target.x() << Fixed.SHIFT;
        final long cellY = (long) target.y() << Fixed.SHIFT;
        final long cellZ = (long) target.z() << Fixed.SHIFT;
        for (int box = 0; box < shape.boxCount(); ++box) {
            if (cellX + shape.get(box, BlockShape.MIN_X) * Fixed.GRID < maxX
                    && cellX + shape.get(box, BlockShape.MAX_X) * Fixed.GRID > minX
                    && cellY + shape.get(box, BlockShape.MIN_Y) * Fixed.GRID < maxY
                    && cellY + shape.get(box, BlockShape.MAX_Y) * Fixed.GRID > minY
                    && cellZ + shape.get(box, BlockShape.MIN_Z) * Fixed.GRID < maxZ
                    && cellZ + shape.get(box, BlockShape.MAX_Z) * Fixed.GRID > minZ) {
                return true;
            }
        }
        return false;
    }
}
