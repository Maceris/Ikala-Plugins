package com.ikalagaming.factory.world;

import com.ikalagaming.factory.sim.Aim;
import com.ikalagaming.factory.sim.Fixed;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * The rules of doors, the same on the server and on clients, which predict them: which side a new
 * door hinges on, the half above a placed door, and what opening or closing one changes. A door is
 * a block of the {@link OrientKind#DOOR} kind, two cells tall, both halves holding the same {@code
 * facing}, {@code hinge} and {@code open}. Two doors side by side, facing the same way with their
 * hinges on the outside, are a double door, and open and close together. A gate, of the {@link
 * OrientKind#GATE} kind, is a door of one cell with no hinge or pair. See the Block States
 * design doc, "Doors". Immutable.
 */
public final class Doors {

    /** Each side's step in x, by its index in {@link OrientKind#SIDES}. */
    private static final int[] SIDE_X = {0, 1, 0, -1};

    /** Each side's step in z, by its index in {@link OrientKind#SIDES}. */
    private static final int[] SIDE_Z = {-1, 0, 1, 0};

    /** Every face of a cell, in the mask {@link StateTable#solidFaces(int)} gives. */
    private static final int ALL_FACES = (1 << 6) - 1;

    /** The blocks' states. */
    private final StateTable states;

    /**
     * The rules over some blocks.
     *
     * @param states The blocks' states.
     */
    public Doors(@NonNull StateTable states) {
        this.states = states;
    }

    /**
     * Whether a block is a door, either half, or a gate.
     *
     * @param block The block, or null where the blocks aren't known.
     * @return True for a block of the door or gate kind.
     */
    public boolean isDoor(Block block) {
        if (block == null) {
            return false;
        }
        return states.definition(block.getName())
                .map(
                        definition ->
                                definition.states().orient() == OrientKind.DOOR
                                        || definition.states().orient() == OrientKind.GATE)
                .orElse(false);
    }

    /**
     * Whether a door is open.
     *
     * @param block Either half of the door.
     * @return True if open; false for a closed door, or a block that isn't a door.
     */
    public boolean isOpen(Block block) {
        if (!isDoor(block)) {
            return false;
        }
        final int id = states.id(block);
        return OrientKind.OPEN.equals(states.value(id, OrientKind.KEY_OPEN));
    }

    /**
     * The upper half that goes above a door's lower half.
     *
     * @param lower The lower half.
     * @return The upper half, with the same facing, hinge and open; null if the block isn't the
     *     lower half of a door.
     */
    public Block upperOf(@NonNull Block lower) {
        if (!isDoor(lower)) {
            return null;
        }
        final int id = states.id(lower);
        if (!OrientKind.LOWER.equals(states.value(id, OrientKind.KEY_HALF))) {
            return null;
        }
        return with(id, OrientKind.KEY_HALF, OrientKind.UPPER);
    }

    /**
     * The side a new door hinges on, as Minecraft works it out: away from a door beside it, so the
     * two make a double door; else against the side with more full blocks beside its two cells;
     * else on the side of the cell the player clicked.
     *
     * @param name The door's full name.
     * @param facing Its facing, as an index in {@link OrientKind#SIDES}.
     * @param at Where its lower half goes.
     * @param hit What was clicked, for the side of it.
     * @param blocks The blocks around.
     * @return {@link OrientKind#LEFT} or {@link OrientKind#RIGHT}.
     */
    public String hinge(
            @NonNull String name,
            int facing,
            @NonNull Placing.Target at,
            @NonNull Aim.Hit hit,
            @NonNull Placing.BlockAt blocks) {
        final int left = (facing + 3) % 4;
        final int right = (facing + 1) % 4;
        final int x = at.x();
        final int y = at.y();
        final int z = at.z();
        final int lean =
                -full(blocks, x + SIDE_X[left], y, z + SIDE_Z[left])
                        - full(blocks, x + SIDE_X[left], y + 1, z + SIDE_Z[left])
                        + full(blocks, x + SIDE_X[right], y, z + SIDE_Z[right])
                        + full(blocks, x + SIDE_X[right], y + 1, z + SIDE_Z[right]);
        final boolean doorLeft = lowerDoor(blocks, x + SIDE_X[left], y, z + SIDE_Z[left], name);
        final boolean doorRight = lowerDoor(blocks, x + SIDE_X[right], y, z + SIDE_Z[right], name);
        if ((doorLeft && !doorRight) || lean > 0) {
            return OrientKind.RIGHT;
        }
        if ((doorRight && !doorLeft) || lean < 0) {
            return OrientKind.LEFT;
        }
        // A tie: the half of the cell clicked, across the door's width
        final long alongX = hit.hitX() - ((long) x << Fixed.SHIFT) - Fixed.ONE / 2;
        final long alongZ = hit.hitZ() - ((long) z << Fixed.SHIFT) - Fixed.ONE / 2;
        final long toRight = alongX * SIDE_X[right] + alongZ * SIDE_Z[right];
        return toRight > 0 ? OrientKind.RIGHT : OrientKind.LEFT;
    }

    /**
     * What opening or closing a door changes: both of its halves, and both halves of the door it
     * makes a double door with.
     *
     * @param x Either half's x.
     * @param y Its y.
     * @param z Its z.
     * @param open Whether to open it, or close it.
     * @param blocks The blocks around.
     * @return The changes, the lower half first; empty if the block isn't a door or already is that
     *     way, along with its pair.
     */
    public List<Placing.Change> opened(
            int x, int y, int z, boolean open, @NonNull Placing.BlockAt blocks) {
        final Block block = blocks.block(x, y, z);
        if (!isDoor(block)) {
            return List.of();
        }
        final int id = states.id(block);
        final String value = open ? OrientKind.OPEN : OrientKind.CLOSED;
        final String hinge = states.value(id, OrientKind.KEY_HINGE);
        if (hinge == null) {
            // A gate
            return value.equals(states.value(id, OrientKind.KEY_OPEN))
                    ? List.of()
                    : List.of(
                            new Placing.Change(x, y, z, with(id, OrientKind.KEY_OPEN, value)));
        }
        final int lowerY =
                OrientKind.UPPER.equals(states.value(id, OrientKind.KEY_HALF)) ? y - 1 : y;
        final List<Placing.Change> out = new ArrayList<>(4);
        setOpen(x, lowerY, z, open, blocks, out);
        final int facing = OrientKind.SIDES.indexOf(states.value(id, OrientKind.KEY_FACING));
        final boolean left = OrientKind.LEFT.equals(hinge);
        // The other door of a double door is on the side away from the hinge
        final int side = left ? (facing + 1) % 4 : (facing + 3) % 4;
        final int pairX = x + SIDE_X[side];
        final int pairZ = z + SIDE_Z[side];
        final Block pair = blocks.block(pairX, lowerY, pairZ);
        if (isDoor(pair)) {
            // A gate has no half, so it is never a pair
            final int pairId = states.id(pair);
            if (OrientKind.LOWER.equals(states.value(pairId, OrientKind.KEY_HALF))
                    && OrientKind.SIDES
                            .get(facing)
                            .equals(states.value(pairId, OrientKind.KEY_FACING))
                    && !hinge.equals(states.value(pairId, OrientKind.KEY_HINGE))) {
                setOpen(pairX, lowerY, pairZ, open, blocks, out);
            }
        }
        return out;
    }

    /**
     * What opening a closed door, or closing an open one, changes, as {@link #opened}.
     *
     * @param x Either half's x.
     * @param y Its y.
     * @param z Its z.
     * @param blocks The blocks around.
     * @return The changes; empty if the block isn't a door.
     */
    public List<Placing.Change> toggled(int x, int y, int z, @NonNull Placing.BlockAt blocks) {
        final Block block = blocks.block(x, y, z);
        if (!isDoor(block)) {
            return List.of();
        }
        return opened(x, y, z, !isOpen(block), blocks);
    }

    /**
     * Open or close both halves of one door, adding the changes.
     *
     * @param x Its x.
     * @param lowerY Its lower half's y.
     * @param z Its z.
     * @param open Whether it is to be open.
     * @param blocks The blocks.
     * @param out Receives the changes.
     */
    private void setOpen(
            int x,
            int lowerY,
            int z,
            boolean open,
            Placing.BlockAt blocks,
            List<Placing.Change> out) {
        final String value = open ? OrientKind.OPEN : OrientKind.CLOSED;
        for (int dy = 0; dy < 2; ++dy) {
            final Block half = blocks.block(x, lowerY + dy, z);
            if (!isDoor(half)) {
                continue;
            }
            final int id = states.id(half);
            if (!value.equals(states.value(id, OrientKind.KEY_OPEN))) {
                out.add(
                        new Placing.Change(
                                x, lowerY + dy, z, with(id, OrientKind.KEY_OPEN, value)));
            }
        }
    }

    /**
     * A state with one value changed, as a block.
     *
     * @param id The state.
     * @param key The key.
     * @param value Its new value.
     * @return The block.
     */
    private Block with(int id, String key, String value) {
        final String name = states.name(id);
        final StateList list = states.states(name);
        return states.block(states.id(name, list.with(states.state(id), key, value)));
    }

    /**
     * Whether a block is a full cube, counted for which side a door hinges on.
     *
     * @param blocks The blocks.
     * @param x Its x.
     * @param y Its y.
     * @param z Its z.
     * @return 1 if it is, else 0.
     */
    private int full(Placing.BlockAt blocks, int x, int y, int z) {
        final Block block = blocks.block(x, y, z);
        if (block == null) {
            return 0;
        }
        final int id = states.id(block);
        return id != StateTable.UNKNOWN && states.solidFaces(id) == ALL_FACES ? 1 : 0;
    }

    /**
     * Whether a block is the lower half of a door of a kind.
     *
     * @param blocks The blocks.
     * @param x Its x.
     * @param y Its y.
     * @param z Its z.
     * @param name The door's full name.
     * @return True if it is.
     */
    private boolean lowerDoor(Placing.BlockAt blocks, int x, int y, int z, String name) {
        final Block block = blocks.block(x, y, z);
        if (block == null || !name.equals(block.getName()) || !isDoor(block)) {
            return false;
        }
        return OrientKind.LOWER.equals(states.value(states.id(block), OrientKind.KEY_HALF));
    }
}
