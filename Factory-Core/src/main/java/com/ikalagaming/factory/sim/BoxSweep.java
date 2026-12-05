package com.ikalagaming.factory.sim;

import lombok.NonNull;

/**
 * Moving a box through blocks along one axis. A box covers [min, max) on each axis, a block b
 * covers [b, b + 1) meters, and each block's {@link BlockShape} boxes sit inside its cell on the
 * 1/16 m grid, so a box resting on a face touches the shape without being in it.
 */
final class BoxSweep {

    /** The x axis, as an index into a box's corners. */
    static final int X = 0;

    /** The y axis. */
    static final int Y = 1;

    /** The z axis. */
    static final int Z = 2;

    /** Not made. */
    private BoxSweep() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /**
     * How far a box can move along an axis before it meets a shape. A box already inside a shape
     * that reaches past it on the side it moves toward stays where it is rather than being pushed
     * back.
     *
     * @param view The blocks.
     * @param min The box's low corner, in units.
     * @param max The box's high corner, in units, past the low one on every axis.
     * @param axis Which axis: {@link #X}, {@link #Y} or {@link #Z}.
     * @param distance How far to move, in units; negative to move down the axis.
     * @return How far it can move, between 0 and the distance.
     */
    static long move(
            @NonNull BlockView view,
            long @NonNull [] min,
            long @NonNull [] max,
            int axis,
            long distance) {
        if (distance > 0) {
            long limit = distance;
            final long first = Fixed.block(max[axis] - 1);
            final long last = Fixed.block(max[axis] + distance - 1);
            for (long layer = first; layer <= last; ++layer) {
                limit = Math.min(limit, layerAhead(view, min, max, axis, layer));
                // Shapes in later layers start at the next layer's face or beyond
                if (limit <= ((layer + 1) << Fixed.SHIFT) - max[axis]) {
                    break;
                }
            }
            return limit;
        }
        if (distance < 0) {
            long limit = distance;
            final long first = Fixed.block(min[axis]);
            final long last = Fixed.block(min[axis] + distance);
            for (long layer = first; layer >= last; --layer) {
                limit = Math.max(limit, layerBehind(view, min, max, axis, layer));
                if (limit >= (layer << Fixed.SHIFT) - min[axis]) {
                    break;
                }
            }
            return limit;
        }
        return 0;
    }

    /**
     * How far a box can move up an axis before it meets a shape in one layer of blocks across it.
     *
     * @param view The blocks.
     * @param min The box's low corner.
     * @param max The box's high corner.
     * @param axis The axis.
     * @param layer The layer's block coordinate on that axis.
     * @return The distance, 0 or more, or {@link Long#MAX_VALUE} if nothing in the layer is ahead.
     */
    private static long layerAhead(BlockView view, long[] min, long[] max, int axis, long layer) {
        final int a = (axis + 1) % 3;
        final int b = (axis + 2) % 3;
        long limit = Long.MAX_VALUE;
        for (long i = Fixed.block(min[a]); i <= Fixed.block(max[a] - 1); ++i) {
            for (long j = Fixed.block(min[b]); j <= Fixed.block(max[b] - 1); ++j) {
                final BlockShape shape = shapeAt(view, axis, layer, i, j);
                for (int box = 0; box < shape.boxCount(); ++box) {
                    if (!overlaps(shape, box, a, i, min, max)
                            || !overlaps(shape, box, b, j, min, max)) {
                        continue;
                    }
                    final long low = edge(layer, shape.get(box, axis));
                    final long high = edge(layer, shape.get(box, axis + 3));
                    if (high > max[axis]) {
                        limit = Math.min(limit, Math.max(0, low - max[axis]));
                    }
                }
            }
        }
        return limit;
    }

    /**
     * How far a box can move down an axis before it meets a shape in one layer of blocks across it.
     *
     * @param view The blocks.
     * @param min The box's low corner.
     * @param max The box's high corner.
     * @param axis The axis.
     * @param layer The layer's block coordinate on that axis.
     * @return The distance, 0 or less, or {@link Long#MIN_VALUE} if nothing in the layer is ahead.
     */
    private static long layerBehind(BlockView view, long[] min, long[] max, int axis, long layer) {
        final int a = (axis + 1) % 3;
        final int b = (axis + 2) % 3;
        long limit = Long.MIN_VALUE;
        for (long i = Fixed.block(min[a]); i <= Fixed.block(max[a] - 1); ++i) {
            for (long j = Fixed.block(min[b]); j <= Fixed.block(max[b] - 1); ++j) {
                final BlockShape shape = shapeAt(view, axis, layer, i, j);
                for (int box = 0; box < shape.boxCount(); ++box) {
                    if (!overlaps(shape, box, a, i, min, max)
                            || !overlaps(shape, box, b, j, min, max)) {
                        continue;
                    }
                    final long low = edge(layer, shape.get(box, axis));
                    final long high = edge(layer, shape.get(box, axis + 3));
                    if (low < min[axis]) {
                        limit = Math.max(limit, Math.min(0, high - min[axis]));
                    }
                }
            }
        }
        return limit;
    }

    /**
     * The shape of the block at a layer across an axis and a place on the other two.
     *
     * @param view The blocks.
     * @param axis The axis the layer is across.
     * @param layer The block coordinate on that axis.
     * @param i The block coordinate on the next axis, {@code (axis + 1) % 3}.
     * @param j The block coordinate on the one after, {@code (axis + 2) % 3}.
     * @return Its shape.
     */
    private static BlockShape shapeAt(BlockView view, int axis, long layer, long i, long j) {
        return switch (axis) {
            case X -> view.shape((int) layer, (int) i, (int) j);
            case Y -> view.shape((int) j, (int) layer, (int) i);
            default -> view.shape((int) i, (int) j, (int) layer);
        };
    }

    /**
     * Whether one box of a shape overlaps the moving box on an axis, strictly, so boxes that only
     * touch don't.
     *
     * @param shape The shape.
     * @param box Which of its boxes.
     * @param axis The axis.
     * @param cell The shape's block coordinate on that axis.
     * @param min The moving box's low corner.
     * @param max The moving box's high corner.
     * @return True if they overlap.
     */
    private static boolean overlaps(
            BlockShape shape, int box, int axis, long cell, long[] min, long[] max) {
        return edge(cell, shape.get(box, axis)) < max[axis]
                && edge(cell, shape.get(box, axis + 3)) > min[axis];
    }

    /**
     * Where a grid step of a block's cell lies, in units.
     *
     * @param cell The block coordinate.
     * @param step The grid step within it, from 0 to {@value BlockShape#CELL}.
     * @return The position.
     */
    private static long edge(long cell, int step) {
        return (cell << Fixed.SHIFT) + step * Fixed.GRID;
    }
}
