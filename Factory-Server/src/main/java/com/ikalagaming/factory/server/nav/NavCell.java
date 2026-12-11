package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.sim.Aim;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.world.Medium;
import com.ikalagaming.factory.world.NavShape;

import lombok.NonNull;

/**
 * What navigation knows about one block state: its collision boxes, their summary, what fills the
 * rest of its cell, and the faces a body inside climbs by.
 *
 * <p>A climbable cell's boards are left out of its boxes: thin boxes against a climbable face, no
 * deeper than {@link #BOARD_DEPTH}, such as a ladder's. A climber has to be inside the cell, the
 * class boxes are as wide as the cell, and a body is narrower than its class's box by more than a
 * board on each side, so the board would otherwise make the cell a wall it isn't. The face's
 * neighbor holds the board up, so nothing comes through from that side either. See the Navigation
 * design doc, "Blocks for Navigation".
 *
 * <p>A door's cell drops its panels the same way, against any side, so navigation sees a doorway in
 * every state of the door; whether a body passes depends on whether the door is open ({@link
 * #closedDoor()}) and whether the body opens doors.
 *
 * @param shape The block's collision boxes as navigation sees them, turned to its state: without a
 *     climbable cell's boards.
 * @param nav The summary of the boxes.
 * @param medium What fills the open part of the cell.
 * @param climbFaces The faces a body in the cell climbs by: a mask of {@code 1 << face}, faces as
 *     {@link Aim#WEST} to {@link Aim#SOUTH}; 0 for none.
 * @param marks What else navigation needs to know about the block: {@link #DOOR}, {@link #OPEN},
 *     {@link #HARMFUL} and {@link #SLICK} bits.
 */
public record NavCell(
        @NonNull BlockShape shape,
        @NonNull NavShape nav,
        @NonNull Medium medium,
        int climbFaces,
        int marks) {

    /** A mark: the block is a door or gate, tagged {@code door}. */
    public static final int DOOR = 1;

    /** A mark: the door is open. */
    public static final int OPEN = 2;

    /** A mark: the block hurts what is in or on it, tagged {@code harmful}. */
    public static final int HARMFUL = 4;

    /** A mark: nothing clings to the block, tagged {@code unclimbable}. */
    public static final int SLICK = 8;

    /** Every side a door's panel may lie against. */
    private static final int SIDES =
            1 << Aim.WEST | 1 << Aim.EAST | 1 << Aim.NORTH | 1 << Aim.SOUTH;

    /**
     * The deepest a box against a climbable face may be and still be a board, in 1/16 m grid steps:
     * a 0.6 m body centered in its cell stays 3.2 steps clear of each side.
     */
    public static final int BOARD_DEPTH = 3;

    /** A solid block, and anything outside the loaded chunks. */
    public static final NavCell FULL = of(BlockShape.FULL, Medium.AIR);

    /** Air. */
    public static final NavCell AIR = of(BlockShape.EMPTY, Medium.AIR);

    /**
     * A cell nothing climbs, with its summary worked out.
     *
     * @param shape The boxes.
     * @param medium The medium.
     * @return The cell.
     */
    public static NavCell of(@NonNull BlockShape shape, @NonNull Medium medium) {
        return of(shape, medium, 0);
    }

    /**
     * A cell with its summary worked out, without the boards on its climbable faces.
     *
     * @param shape The boxes, as movement sees them.
     * @param medium The medium.
     * @param climbFaces The climbable faces, a mask of {@code 1 << face}.
     * @return The cell.
     */
    public static NavCell of(@NonNull BlockShape shape, @NonNull Medium medium, int climbFaces) {
        return of(shape, medium, climbFaces, 0);
    }

    /**
     * A cell with its summary worked out, without the boards on its climbable faces, and for a
     * door, without its panels.
     *
     * @param shape The boxes, as movement sees them.
     * @param medium The medium.
     * @param climbFaces The climbable faces, a mask of {@code 1 << face}.
     * @param marks The {@link #DOOR}, {@link #OPEN} and {@link #HARMFUL} bits.
     * @return The cell.
     */
    public static NavCell of(
            @NonNull BlockShape shape, @NonNull Medium medium, int climbFaces, int marks) {
        final int open = (marks & DOOR) != 0 ? marks : marks & ~OPEN;
        final BlockShape boxes =
                withoutBoards(shape, (open & DOOR) != 0 ? climbFaces | SIDES : climbFaces);
        return new NavCell(boxes, NavShape.of(boxes), medium, climbFaces, open);
    }

    /**
     * Whether the block is a door or gate.
     *
     * @return True if it is.
     */
    public boolean door() {
        return (marks & DOOR) != 0;
    }

    /**
     * Whether the block is a door that is closed now.
     *
     * @return True if it is.
     */
    public boolean closedDoor() {
        return (marks & (DOOR | OPEN)) == DOOR;
    }

    /**
     * Whether the block hurts what is in or on it.
     *
     * @return True if it does.
     */
    public boolean harmful() {
        return (marks & HARMFUL) != 0;
    }

    /**
     * Whether something that climbs any surface can hold on to the block.
     *
     * @return True unless it is too slick.
     */
    public boolean holdable() {
        return (marks & SLICK) == 0;
    }

    /**
     * A shape without the boards on some faces.
     *
     * @param shape The shape.
     * @param faces The faces, a mask of {@code 1 << face}; only the four sides have boards.
     * @return The shape left, the same one if there were no boards.
     */
    static BlockShape withoutBoards(@NonNull BlockShape shape, int faces) {
        if (faces == 0 || shape.kind() != BlockShape.Kind.SHAPED) {
            return shape;
        }
        final int[] kept = new int[shape.boxCount() * BlockShape.BOX_SIZE];
        int count = 0;
        for (int box = 0; box < shape.boxCount(); ++box) {
            if (isBoard(shape, box, faces)) {
                continue;
            }
            for (int part = 0; part < BlockShape.BOX_SIZE; ++part) {
                kept[count * BlockShape.BOX_SIZE + part] = shape.get(box, part);
            }
            ++count;
        }
        if (count == shape.boxCount()) {
            return shape;
        }
        final int[] boxes = new int[count * BlockShape.BOX_SIZE];
        System.arraycopy(kept, 0, boxes, 0, boxes.length);
        return BlockShape.of(boxes);
    }

    /**
     * Whether a box is a board against one of some faces: touching the face and no deeper than
     * {@link #BOARD_DEPTH}.
     *
     * @param shape The shape.
     * @param box The box.
     * @param faces The faces, a mask of {@code 1 << face}.
     * @return True if it is.
     */
    private static boolean isBoard(BlockShape shape, int box, int faces) {
        final int minX = shape.get(box, BlockShape.MIN_X);
        final int maxX = shape.get(box, BlockShape.MAX_X);
        final int minZ = shape.get(box, BlockShape.MIN_Z);
        final int maxZ = shape.get(box, BlockShape.MAX_Z);
        final int far = BlockShape.CELL - BOARD_DEPTH;
        return has(faces, Aim.WEST) && minX == 0 && maxX <= BOARD_DEPTH
                || has(faces, Aim.EAST) && maxX == BlockShape.CELL && minX >= far
                || has(faces, Aim.NORTH) && minZ == 0 && maxZ <= BOARD_DEPTH
                || has(faces, Aim.SOUTH) && maxZ == BlockShape.CELL && minZ >= far;
    }

    /**
     * Whether a mask holds a face.
     *
     * @param faces The mask.
     * @param face The face.
     * @return True if it does.
     */
    private static boolean has(int faces, int face) {
        return (faces & 1 << face) != 0;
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
