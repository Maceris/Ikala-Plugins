package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.world.Medium;
import com.ikalagaming.factory.world.NavShape;

import lombok.NonNull;

/**
 * What navigation knows about one block state: its collision boxes, their summary, and what fills
 * the rest of its cell.
 *
 * @param shape The block's collision boxes, turned to its facing.
 * @param nav The summary of the boxes.
 * @param medium What fills the open part of the cell.
 */
public record NavCell(@NonNull BlockShape shape, @NonNull NavShape nav, @NonNull Medium medium) {

    /** A solid block, and anything outside the loaded chunks. */
    public static final NavCell FULL = of(BlockShape.FULL, Medium.AIR);

    /** Air. */
    public static final NavCell AIR = of(BlockShape.EMPTY, Medium.AIR);

    /**
     * A cell with its summary worked out.
     *
     * @param shape The boxes.
     * @param medium The medium.
     * @return The cell.
     */
    public static NavCell of(@NonNull BlockShape shape, @NonNull Medium medium) {
        return new NavCell(shape, NavShape.of(shape), medium);
    }

    /**
     * How the cell stops movement, roughly.
     *
     * @return The kind.
     */
    public BlockShape.Kind kind() {
        return shape.kind();
    }
}
