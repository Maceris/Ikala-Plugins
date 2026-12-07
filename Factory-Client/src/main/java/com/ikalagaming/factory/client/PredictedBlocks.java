package com.ikalagaming.factory.client;

import com.ikalagaming.factory.world.Block;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Blocks the client changed ahead of the server, waiting for its answer. Each remembers what the
 * server last said is there; once the server has answered for the frame of the change, or the
 * change is too old to still be waiting, that is what the block should be. A placed block the
 * server accepted came back in its block changes, so it stays; one it refused goes back. See the
 * Command Frames design doc, "Blocks in Frames". Main thread only.
 */
final class PredictedBlocks {

    /**
     * A block to set back to what the server has.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @param block The block on the server, with its state.
     */
    record Settled(int x, int y, int z, @NonNull Block block) {}

    /** Where a predicted block is. */
    private record Position(int x, int y, int z) {}

    /** A change waiting for the server. */
    private static final class Waiting {
        /** The newest frame the block was changed in. */
        private long frame;

        /** What the server last said the block is. */
        private Block server;

        /**
         * A change.
         *
         * @param frame Its frame.
         * @param server What the server has there.
         */
        private Waiting(long frame, Block server) {
            this.frame = frame;
            this.server = server;
        }
    }

    /** The changes waiting, oldest first. */
    private final Map<Position, Waiting> waiting = new LinkedHashMap<>();

    /**
     * Note a block changed ahead of the server.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @param frame The command frame it changed in.
     * @param before The block before, which the server has unless it says otherwise.
     */
    void predicted(int x, int y, int z, long frame, @NonNull Block before) {
        final Waiting already = waiting.get(new Position(x, y, z));
        if (already != null) {
            // The server still has what it had before the first change
            already.frame = Math.max(already.frame, frame);
            return;
        }
        waiting.put(new Position(x, y, z), new Waiting(frame, before));
    }

    /**
     * Note a block the server changed.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @param block The block now on the server, with its state.
     */
    void serverChanged(int x, int y, int z, @NonNull Block block) {
        final Waiting change = waiting.get(new Position(x, y, z));
        if (change != null) {
            change.server = block;
        }
    }

    /**
     * Settle every change the server has answered for.
     *
     * @param frame The newest frame it answered for.
     * @return What each of those blocks is on the server.
     */
    List<Settled> answered(long frame) {
        return settle(frame);
    }

    /**
     * Settle changes too old to still be waiting for an answer, such as one whose input never
     * reached the server.
     *
     * @param oldest The oldest frame still waiting; changes before it settle.
     * @return What each of those blocks is on the server.
     */
    List<Settled> expire(long oldest) {
        return settle(oldest - 1);
    }

    /**
     * How many changes are waiting.
     *
     * @return The count.
     */
    int size() {
        return waiting.size();
    }

    /** Forget every change, as when leaving the world. */
    void clear() {
        waiting.clear();
    }

    /**
     * Settle the changes up to a frame.
     *
     * @param frame The frame.
     * @return The blocks, as the server has them.
     */
    private List<Settled> settle(long frame) {
        List<Settled> settled = List.of();
        final Iterator<Map.Entry<Position, Waiting>> each = waiting.entrySet().iterator();
        while (each.hasNext()) {
            final Map.Entry<Position, Waiting> entry = each.next();
            if (entry.getValue().frame > frame) {
                continue;
            }
            if (settled.isEmpty()) {
                settled = new ArrayList<>();
            }
            final Position at = entry.getKey();
            settled.add(new Settled(at.x(), at.y(), at.z(), entry.getValue().server));
            each.remove();
        }
        return settled;
    }
}
