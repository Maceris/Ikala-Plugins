package com.ikalagaming.factory.world;

import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.Body;
import com.ikalagaming.factory.sim.Fixed;

import lombok.NonNull;

import java.util.Locale;
import java.util.Optional;

/**
 * The body sizes navigation plans for. A creature plans with its class's box, not its own, so one
 * check serves every creature of a class. Sizes are in 1/16 m grid steps.
 *
 * <p>A box stands on its place's floor and is centered on a point of the place's cell: the cell's
 * middle for odd widths (and tiny), the corner at the cell's high x and z for even widths. So each
 * class's box holds the box of every class before it, and a place that fits one class fits all the
 * smaller ones.
 */
public enum SizeClass {
    /** Half a block every way: a rat, a frog. */
    TINY(BlockShape.CELL / 2, BlockShape.CELL / 2, BlockShape.CELL / 2),
    /** One block: a dog, a child. */
    SMALL(BlockShape.CELL, BlockShape.CELL, BlockShape.CELL / 2),
    /** One block wide, two tall: a person. */
    MEDIUM(BlockShape.CELL, 2 * BlockShape.CELL, BlockShape.CELL / 2),
    /** Two blocks every way: a bear, a horse. */
    LARGE(2 * BlockShape.CELL, 2 * BlockShape.CELL, BlockShape.CELL),
    /** Three blocks every way: a troll. */
    HUGE(3 * BlockShape.CELL, 3 * BlockShape.CELL, BlockShape.CELL / 2),
    /** Four blocks every way: a dragon. */
    GARGANTUAN(4 * BlockShape.CELL, 4 * BlockShape.CELL, BlockShape.CELL);

    /** Every class, smallest first. */
    private static final SizeClass[] ALL = values();

    /** How wide the box is along x and z, in grid steps. */
    private final int width;

    /** How tall the box is, in grid steps. */
    private final int height;

    /** Where the box's middle is along x and z, in grid steps from the cell's low corner. */
    private final int middle;

    /**
     * A class.
     *
     * @param width The box's width along x and z.
     * @param height The box's height.
     * @param middle The box's middle, from the cell's low corner.
     */
    SizeClass(int width, int height, int middle) {
        this.width = width;
        this.height = height;
        this.middle = middle;
    }

    /**
     * How wide the box is along x and z.
     *
     * @return The width, in grid steps.
     */
    public int width() {
        return width;
    }

    /**
     * How tall the box is.
     *
     * @return The height, in grid steps.
     */
    public int height() {
        return height;
    }

    /**
     * Where the box starts along x and z, from the low corner of the cell it stands in.
     *
     * @return The offset, in grid steps; negative when the box reaches into the cells below.
     */
    public int low() {
        return middle - width / 2;
    }

    /**
     * Where the box ends along x and z, from the low corner of the cell it stands in.
     *
     * @return The offset, in grid steps.
     */
    public int high() {
        return low() + width;
    }

    /**
     * Whether a body fits in this class's box: no wider and no taller.
     *
     * @param body The body.
     * @return True if it fits.
     */
    public boolean fits(@NonNull Body body) {
        return body.width() <= width * Fixed.GRID && body.height() <= height * Fixed.GRID;
    }

    /**
     * The class with an ordinal.
     *
     * @param ordinal The ordinal.
     * @return The class.
     */
    public static SizeClass of(int ordinal) {
        return ALL[ordinal];
    }

    /**
     * The class a definition names, by its lowercase name.
     *
     * @param name The name, like {@code "medium"}.
     * @return The class, or empty if the name isn't one.
     */
    public static Optional<SizeClass> named(@NonNull String name) {
        final String wanted = name.trim().toUpperCase(Locale.ROOT);
        for (SizeClass size : ALL) {
            if (size.name().equals(wanted)) {
                return Optional.of(size);
            }
        }
        return Optional.empty();
    }

    /**
     * The largest class.
     *
     * @return The class.
     */
    public static SizeClass largest() {
        return ALL[ALL.length - 1];
    }
}
