package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ikalagaming.graphics.graph.VolumeVoxelizer;

import org.junit.jupiter.api.Test;

/** The bounds of a brick's solid cells, which rays' boxes around volume bricks are made from. */
class VolumeBricksRayBoundsTest {

    /**
     * Cell masks with some cells solid.
     *
     * @param cells Each solid cell's x, y and z, three values a cell.
     * @return The masks: solid in the first two ints, the same cells holding something in the last
     *     two.
     */
    private static int[] masks(int... cells) {
        final int side = VolumeVoxelizer.CELLS;
        final int[] masks = new int[4];
        for (int i = 0; i < cells.length; i += 3) {
            final int index = cells[i] + side * (cells[i + 1] + side * cells[i + 2]);
            masks[index / Integer.SIZE] |= 1 << (index % Integer.SIZE);
            masks[2 + index / Integer.SIZE] |= 1 << (index % Integer.SIZE);
        }
        return masks;
    }

    /**
     * One bound of packed bounds.
     *
     * @param bounds The packed bounds.
     * @param which 0 to 2 for the least x, y and z, 3 to 5 for one past the greatest.
     * @return The bound, in cells.
     */
    private static int bound(int bounds, int which) {
        return bounds >> (which * VolumeBricks.BOUND_BITS) & VolumeBricks.BOUND_MASK;
    }

    /** A brick with nothing solid, even with cells holding something, gives rays no box. */
    @Test
    void nothingSolid() {
        assertEquals(VolumeBricks.NO_SOLID_CELLS, VolumeBricks.solidCellBounds(new int[4]));
        assertEquals(
                VolumeBricks.NO_SOLID_CELLS,
                VolumeBricks.solidCellBounds(new int[] {0, 0, 0x00F0_0F00, 0x1234}));
    }

    /** One solid cell bounds just that cell. */
    @Test
    void oneCell() {
        final int bounds = VolumeBricks.solidCellBounds(masks(1, 2, 3));
        assertEquals(1, bound(bounds, 0));
        assertEquals(2, bound(bounds, 1));
        assertEquals(3, bound(bounds, 2));
        assertEquals(2, bound(bounds, 3));
        assertEquals(3, bound(bounds, 4));
        assertEquals(4, bound(bounds, 5));
    }

    /** Cells in both halves of the masks, at the brick's corners, bound the whole brick. */
    @Test
    void oppositeCorners() {
        final int last = VolumeVoxelizer.CELLS - 1;
        final int bounds = VolumeBricks.solidCellBounds(masks(0, 0, 0, last, last, last));
        for (int axis = 0; axis < 3; ++axis) {
            assertEquals(0, bound(bounds, axis));
            assertEquals(VolumeVoxelizer.CELLS, bound(bounds, axis + 3));
        }
    }

    /** Two cells apart along each axis bound only the span between them. */
    @Test
    void span() {
        final int bounds = VolumeBricks.solidCellBounds(masks(0, 3, 1, 2, 1, 1));
        assertEquals(0, bound(bounds, 0));
        assertEquals(1, bound(bounds, 1));
        assertEquals(1, bound(bounds, 2));
        assertEquals(3, bound(bounds, 3));
        assertEquals(4, bound(bounds, 4));
        assertEquals(2, bound(bounds, 5));
    }
}
