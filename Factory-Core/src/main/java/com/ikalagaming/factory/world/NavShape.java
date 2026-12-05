package com.ikalagaming.factory.world;

import com.ikalagaming.factory.sim.BlockShape;

import lombok.NonNull;

/**
 * A block's shape boiled down for navigation, which looks at millions of cells and can't afford to
 * look at boxes: where its collision starts and ends, and how high a walker has to step to get onto
 * it from each side. Heights are in 1/16 m grid steps from the bottom of the block's cell. See the
 * Navigation design doc, "Blocks for Navigation".
 *
 * @param kind How the shape stops movement, roughly.
 * @param bottom The lowest point of its boxes, or {@value BlockShape#CELL} when it has none.
 * @param top The highest point of its boxes, or 0 when it has none.
 * @param riseNorth The highest single step up a walker makes getting from the floor of the cell to
 *     the north onto this block's top, walking south.
 * @param riseEast The same from the east.
 * @param riseSouth The same from the south.
 * @param riseWest The same from the west.
 */
public record NavShape(
        @NonNull BlockShape.Kind kind,
        int bottom,
        int top,
        int riseNorth,
        int riseEast,
        int riseSouth,
        int riseWest) {

    /** The side to the north (-z), as {@link BlockShapes#FACINGS} orders them. */
    public static final int NORTH = 0;

    /** The side to the east (+x). */
    public static final int EAST = 1;

    /** The side to the south (+z). */
    public static final int SOUTH = 2;

    /** The side to the west (-x). */
    public static final int WEST = 3;

    /** An open cell's summary. */
    public static final NavShape OPEN = of(BlockShape.EMPTY);

    /** A full cell's summary. */
    public static final NavShape FULL = of(BlockShape.FULL);

    /**
     * The summary of a shape.
     *
     * <p>A rise looks at the shape's height across the cell as a walker crosses it from that side:
     * at each 1/16 m step in, the top of the highest box covering that step anywhere across the
     * cell's width. The rise is the biggest climb between one step and the next, starting from the
     * floor. Taking the highest box across the width errs on the safe side: a stair entered from
     * its side counts its tall half.
     *
     * @param shape The shape.
     * @return Its summary.
     */
    public static NavShape of(@NonNull BlockShape shape) {
        int bottom = BlockShape.CELL;
        int top = 0;
        for (int box = 0; box < shape.boxCount(); ++box) {
            bottom = Math.min(bottom, shape.get(box, BlockShape.MIN_Y));
            top = Math.max(top, shape.get(box, BlockShape.MAX_Y));
        }
        return new NavShape(
                shape.kind(),
                bottom,
                top,
                rise(shape, NORTH),
                rise(shape, EAST),
                rise(shape, SOUTH),
                rise(shape, WEST));
    }

    /**
     * How high a walker steps at most getting onto a shape from one side.
     *
     * @param shape The shape.
     * @param side Which side the walker comes from: {@link #NORTH} to {@link #WEST}.
     * @return The rise, in grid steps.
     */
    private static int rise(BlockShape shape, int side) {
        int before = 0;
        int rise = 0;
        for (int depth = 0; depth < BlockShape.CELL; ++depth) {
            // The grid column this many steps in from the side, along the axis walked
            final int column =
                    switch (side) {
                        case NORTH, WEST -> depth;
                        default -> BlockShape.CELL - 1 - depth;
                    };
            final int low = side == NORTH || side == SOUTH ? BlockShape.MIN_Z : BlockShape.MIN_X;
            final int high = side == NORTH || side == SOUTH ? BlockShape.MAX_Z : BlockShape.MAX_X;
            int height = 0;
            for (int box = 0; box < shape.boxCount(); ++box) {
                if (shape.get(box, low) <= column && column < shape.get(box, high)) {
                    height = Math.max(height, shape.get(box, BlockShape.MAX_Y));
                }
            }
            rise = Math.max(rise, height - before);
            before = height;
        }
        return rise;
    }

    /**
     * The rise from one side.
     *
     * @param side {@link #NORTH}, {@link #EAST}, {@link #SOUTH} or {@link #WEST}.
     * @return The rise, in grid steps.
     */
    public int rise(int side) {
        return switch (side) {
            case NORTH -> riseNorth;
            case EAST -> riseEast;
            case SOUTH -> riseSouth;
            case WEST -> riseWest;
            default -> throw new IllegalArgumentException("No side " + side);
        };
    }
}
