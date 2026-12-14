package com.ikalagaming.factory.world;

import com.ikalagaming.factory.sim.Aim;

import lombok.NonNull;

import java.util.Iterator;
import java.util.TreeSet;
import java.util.function.Consumer;

/**
 * What a block change does to the blocks around it: a block that loses its support breaks, half a
 * door without its other half goes too, and stairs take the corners their neighbors now give them.
 * Each change it makes checks the blocks around that one in turn, so a column of ladders falls with
 * its wall.
 *
 * <p>Checks run in rounds, each round in position order, so the same changes always come out in the
 * same order. A frame runs at most {@link #MAX_UPDATES} checks, and what is left waits for the
 * next, so a long chain can't stall a frame. The server keeps one for the world and runs it after
 * every change; the client runs one to predict what its own changes do. Not thread safe.
 */
public final class NeighborUpdates {

    /** The most blocks checked in one frame. */
    public static final int MAX_UPDATES = 4096;

    /** How many faces a cell has. */
    private static final int FACES = 6;

    /** The blocks the updates read and change. */
    public interface Blocks extends Placing.BlockAt {
        /**
         * Change a block, so later reads see it.
         *
         * @param x Its x.
         * @param y Its y.
         * @param z Its z.
         * @param block The new block.
         */
        void set(int x, int y, int z, @NonNull Block block);
    }

    /**
     * A change the updates made.
     *
     * @param x The block's x.
     * @param y Its y.
     * @param z Its z.
     * @param before What was there.
     * @param after What is there now.
     * @param broke Whether it broke for want of support, and drops its item; half a door that goes
     *     with its other half doesn't.
     */
    public record Change(
            int x, int y, int z, @NonNull Block before, @NonNull Block after, boolean broke) {}

    /**
     * A place waiting to be checked, ordered by y, then z, then x.
     *
     * @param x Its x.
     * @param y Its y.
     * @param z Its z.
     */
    private record Cell(int x, int y, int z) implements Comparable<Cell> {
        @Override
        public int compareTo(Cell other) {
            if (y != other.y) {
                return Integer.compare(y, other.y);
            }
            if (z != other.z) {
                return Integer.compare(z, other.z);
            }
            return Integer.compare(x, other.x);
        }
    }

    /** The blocks' states. */
    private final StateTable states;

    /** The placing rules, for stair corners. */
    private final Placing placing;

    /** The places to check next round. */
    private TreeSet<Cell> pending = new TreeSet<>();

    /**
     * Updates by the given rules.
     *
     * @param states The blocks' states, for support.
     * @param placing The placing rules, for stair corners.
     */
    public NeighborUpdates(@NonNull StateTable states, @NonNull Placing placing) {
        this.states = states;
        this.placing = placing;
    }

    /**
     * Note that a block changed, so the six around it are checked.
     *
     * @param x The changed block's x.
     * @param y Its y.
     * @param z Its z.
     */
    public void changed(int x, int y, int z) {
        for (int face = 0; face < FACES; ++face) {
            pending.add(new Cell(x + Aim.stepX(face), y + Aim.stepY(face), z + Aim.stepZ(face)));
        }
    }

    /**
     * Whether nothing is waiting to be checked.
     *
     * @return True if idle.
     */
    public boolean idle() {
        return pending.isEmpty();
    }

    /** Forget everything waiting, as a client does once the server has the last word. */
    public void clear() {
        pending.clear();
    }

    /**
     * Check what is waiting, round by round, until nothing changes or the budget runs out; what is
     * left waits for the next call.
     *
     * @param blocks The blocks, which each change is made to before the next check.
     * @param budget The most blocks to check.
     * @param made Told each change, after it is made.
     * @return How many blocks were checked.
     */
    public int run(@NonNull Blocks blocks, int budget, @NonNull Consumer<Change> made) {
        int used = 0;
        while (!pending.isEmpty() && used < budget) {
            final TreeSet<Cell> round = pending;
            pending = new TreeSet<>();
            final Iterator<Cell> cells = round.iterator();
            while (cells.hasNext() && used < budget) {
                final Cell cell = cells.next();
                cells.remove();
                ++used;
                check(cell, blocks, made);
            }
            // Out of budget mid round: the rest waits with what this round found
            pending.addAll(round);
        }
        return used;
    }

    /**
     * Check one block, changing it if it lost its support or its corners.
     *
     * @param cell Where it is.
     * @param blocks The blocks.
     * @param made Told the change, if any.
     */
    private void check(@NonNull Cell cell, @NonNull Blocks blocks, @NonNull Consumer<Change> made) {
        final Block block = blocks.block(cell.x(), cell.y(), cell.z());
        if (block == null) {
            return;
        }
        final int id = states.id(block);
        if (id == StateTable.UNKNOWN) {
            return;
        }
        if (!states.supported(id, cell.x(), cell.y(), cell.z(), blocks)) {
            change(cell, block, World.AIR, true, blocks, made);
            return;
        }
        if (!states.whole(id, cell.x(), cell.y(), cell.z(), blocks)) {
            // The other half went first, and dropped the item if anything did
            change(cell, block, World.AIR, false, blocks, made);
            return;
        }
        final Block reshaped = placing.reshaped(cell.x(), cell.y(), cell.z(), blocks);
        if (reshaped != null) {
            change(cell, block, reshaped, false, blocks, made);
        }
    }

    /**
     * Make a change, report it, and check around it next round.
     *
     * @param cell Where.
     * @param before What was there.
     * @param after What goes there.
     * @param broke Whether it broke for want of support.
     * @param blocks The blocks.
     * @param made Told the change.
     */
    private void change(
            @NonNull Cell cell,
            @NonNull Block before,
            @NonNull Block after,
            boolean broke,
            @NonNull Blocks blocks,
            @NonNull Consumer<Change> made) {
        blocks.set(cell.x(), cell.y(), cell.z(), after);
        made.accept(new Change(cell.x(), cell.y(), cell.z(), before, after, broke));
        changed(cell.x(), cell.y(), cell.z());
    }
}
