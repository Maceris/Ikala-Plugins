package com.ikalagaming.factory.sim;

import lombok.NonNull;

import java.util.Arrays;

/**
 * What of a block stops movement: boxes on the 1/16 m grid, inside the block's own cell. Shared
 * data, not looks: the server and clients must agree on it, since movement is predicted.
 *
 * <p>A box is six numbers from 0 to {@value #CELL}: its low x, y and z, then its high x, y and z,
 * each high past its low. A shape is immutable; {@link #EMPTY} and {@link #FULL} are the two most
 * blocks use.
 */
public final class BlockShape {

    /** How many grid steps a block is across. */
    public static final int CELL = 16;

    /** How many numbers a box takes. */
    public static final int BOX_SIZE = 6;

    /** The index of a box's low x within it. */
    public static final int MIN_X = 0;

    /** The index of a box's low y. */
    public static final int MIN_Y = 1;

    /** The index of a box's low z. */
    public static final int MIN_Z = 2;

    /** The index of a box's high x. */
    public static final int MAX_X = 3;

    /** The index of a box's high y. */
    public static final int MAX_Y = 4;

    /** The index of a box's high z. */
    public static final int MAX_Z = 5;

    /** Nothing stops at it, like air, tufts of grass and fluids. */
    public static final BlockShape EMPTY = new BlockShape(new int[0]);

    /** The whole block is solid. */
    public static final BlockShape FULL = new BlockShape(new int[] {0, 0, 0, CELL, CELL, CELL});

    /** How a shape stops movement, roughly, for things like navigation that only need a kind. */
    public enum Kind {
        /** Nothing in the cell stops movement. */
        OPEN,
        /** Some of the cell does, so a body passes where the boxes leave room. */
        SHAPED,
        /** The whole cell does. */
        FULL
    }

    /** The boxes, {@link #BOX_SIZE} numbers each. */
    private final int[] boxes;

    /** Its kind, worked out once. */
    private final Kind kind;

    /** The faces of the cell it covers entirely, see {@link #solidFaces()}. */
    private final int solidFaces;

    /**
     * A shape from checked boxes.
     *
     * @param boxes The boxes, not shared with anything else.
     */
    private BlockShape(int[] boxes) {
        this.boxes = boxes;
        kind = boxes.length == 0 ? Kind.OPEN : coversCell(boxes) ? Kind.FULL : Kind.SHAPED;
        solidFaces = solidFacesOf(boxes);
    }

    /**
     * A shape made of boxes.
     *
     * @param boxes The boxes, {@link #BOX_SIZE} numbers each: low x, y, z, then high x, y, z.
     * @return The shape; {@link #EMPTY} or {@link #FULL} when it is one of those.
     * @throws IllegalArgumentException If a box is outside the cell, has a high corner that isn't
     *     past its low one, or the numbers aren't whole boxes.
     */
    public static BlockShape of(int @NonNull ... boxes) {
        if (boxes.length % BOX_SIZE != 0) {
            throw new IllegalArgumentException(
                    "A shape needs " + BOX_SIZE + " numbers per box, not " + boxes.length);
        }
        for (int box = 0; box < boxes.length; box += BOX_SIZE) {
            for (int axis = 0; axis < 3; ++axis) {
                final int low = boxes[box + axis];
                final int high = boxes[box + axis + 3];
                if (low < 0 || high > CELL || high <= low) {
                    throw new IllegalArgumentException(
                            "Box "
                                    + box / BOX_SIZE
                                    + " must lie within 0 to "
                                    + CELL
                                    + " with each high past its low");
                }
            }
        }
        final BlockShape shape = new BlockShape(boxes.clone());
        return switch (shape.kind) {
            case OPEN -> EMPTY;
            case FULL -> boxes.length == BOX_SIZE ? FULL : shape;
            case SHAPED -> shape;
        };
    }

    /**
     * Whether some boxes fill the whole cell. Only a single box that is the whole cell counts, so a
     * cell tiled by several boxes is shaped, which only costs a little speed.
     *
     * @param boxes The boxes.
     * @return True if they do.
     */
    private static boolean coversCell(int[] boxes) {
        for (int box = 0; box < boxes.length; box += BOX_SIZE) {
            if (boxes[box + MIN_X] == 0
                    && boxes[box + MIN_Y] == 0
                    && boxes[box + MIN_Z] == 0
                    && boxes[box + MAX_X] == CELL
                    && boxes[box + MAX_Y] == CELL
                    && boxes[box + MAX_Z] == CELL) {
                return true;
            }
        }
        return false;
    }

    /**
     * How it stops movement, roughly.
     *
     * @return The kind.
     */
    public Kind kind() {
        return kind;
    }

    /**
     * How many boxes it has.
     *
     * @return The count, 0 for {@link #EMPTY}.
     */
    public int boxCount() {
        return boxes.length / BOX_SIZE;
    }

    /**
     * One number of one box.
     *
     * @param box Which box, from 0.
     * @param part Which number: {@link #MIN_X} to {@link #MAX_Z}.
     * @return The number, in grid steps from 0 to {@value #CELL}.
     */
    public int get(int box, int part) {
        return boxes[box * BOX_SIZE + part];
    }

    /**
     * The shape turned clockwise, seen from above, by quarter turns about the cell's middle. North
     * (-z) turns to east (+x), east to south, and so on.
     *
     * @param quarterTurns How many quarter turns; any whole number.
     * @return The turned shape.
     */
    public BlockShape turned(int quarterTurns) {
        return turned(Orientation.aboutUp(quarterTurns));
    }

    /**
     * The shape turned about the cell's middle. Every box stays on the grid, since each of the 24
     * turns maps the grid onto itself.
     *
     * @param orientation The turn.
     * @return The turned shape.
     */
    public BlockShape turned(@NonNull Orientation orientation) {
        if (Orientation.IDENTITY.equals(orientation) || kind != Kind.SHAPED) {
            return this;
        }
        final int half = CELL / 2;
        final int[] out = new int[boxes.length];
        for (int box = 0; box < boxes.length; box += BOX_SIZE) {
            for (int row = 0; row < 3; ++row) {
                // Each out axis comes from one in axis, maybe reversed, about the middle
                for (int column = 0; column < 3; ++column) {
                    final int sign = orientation.get(row, column);
                    if (sign == 0) {
                        continue;
                    }
                    final int low = boxes[box + MIN_X + column] - half;
                    final int high = boxes[box + MAX_X + column] - half;
                    out[box + MIN_X + row] = half + (sign > 0 ? low : -high);
                    out[box + MAX_X + row] = half + (sign > 0 ? high : -low);
                }
            }
        }
        return new BlockShape(out);
    }

    /**
     * Which faces of the cell the boxes cover entirely, so a ladder can hang on them or a
     * neighbor's face hides behind them.
     *
     * @return A mask with bit {@code 1 << face} set for each covered face, faces as in {@link Aim}.
     */
    public int solidFaces() {
        return solidFaces;
    }

    /**
     * Work out which faces of the cell boxes cover entirely.
     *
     * @param boxes The boxes.
     * @return The mask, as {@link #solidFaces()}.
     */
    private static int solidFacesOf(int[] boxes) {
        int mask = 0;
        for (int face = 0; face < 6; ++face) {
            final int axis = face / 2;
            final int plane = face % 2 == 0 ? 0 : CELL;
            // The two other axes span the face
            final int u = (axis + 1) % 3;
            final int v = (axis + 2) % 3;
            final boolean[] covered = new boolean[CELL * CELL];
            for (int box = 0; box < boxes.length; box += BOX_SIZE) {
                final boolean touches =
                        plane == 0
                                ? boxes[box + MIN_X + axis] == 0
                                : boxes[box + MAX_X + axis] == CELL;
                if (!touches) {
                    continue;
                }
                for (int a = boxes[box + MIN_X + u]; a < boxes[box + MAX_X + u]; ++a) {
                    for (int b = boxes[box + MIN_X + v]; b < boxes[box + MAX_X + v]; ++b) {
                        covered[a * CELL + b] = true;
                    }
                }
            }
            boolean all = true;
            for (boolean cell : covered) {
                all &= cell;
            }
            if (all) {
                mask |= 1 << face;
            }
        }
        return mask;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof BlockShape shape && Arrays.equals(boxes, shape.boxes);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(boxes);
    }

    @Override
    public String toString() {
        return switch (kind) {
            case OPEN -> "BlockShape[empty]";
            case FULL -> boxes.length == BOX_SIZE ? "BlockShape[full]" : describe();
            case SHAPED -> describe();
        };
    }

    /**
     * The boxes as text.
     *
     * @return The text.
     */
    private String describe() {
        return "BlockShape" + Arrays.toString(boxes);
    }
}
