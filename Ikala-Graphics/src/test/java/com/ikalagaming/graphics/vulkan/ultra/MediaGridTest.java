package com.ikalagaming.graphics.vulkan.ultra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Tests for {@link MediaGrid}'s layout and choices. */
class MediaGridTest {

    /** The layout matches {@code RtGrid} in {@code ultra/media_grid.glsl}. */
    @Test
    void layout() {
        assertEquals(80, MediaGrid.HEADER_SIZE);
        assertEquals(16 * 16 * 16, MediaGrid.BRICKS);
        assertEquals(80 + 3 * 4096 * 4, MediaGrid.VOXELS_OFFSET);
        assertEquals(0, MediaGrid.VOXELS_OFFSET % 16, "voxels start on 16 bytes");
        assertEquals(
                MediaGrid.VOXELS_OFFSET + 3L * 64 * 64 * 64 * 3 * 4,
                MediaGrid.GRID_SIZE,
                "three levels of 64^3 voxels of three channels");
    }

    /** The grid turns on above its line and off only well below it. */
    @Test
    void hysteresis() {
        assertFalse(MediaGrid.wanted(MediaGrid.ON_ABOVE, false));
        assertTrue(MediaGrid.wanted(MediaGrid.ON_ABOVE + 1, false));
        assertTrue(MediaGrid.wanted(MediaGrid.OFF_BELOW, true));
        assertFalse(MediaGrid.wanted(MediaGrid.OFF_BELOW - 1, true));
        assertFalse(MediaGrid.wanted(0, true));
    }

    /** Each level doubles the last's voxels. */
    @Test
    void voxelSizes() {
        assertEquals(0.5, MediaGrid.voxelSize(0));
        assertEquals(1, MediaGrid.voxelSize(1));
        assertEquals(2, MediaGrid.voxelSize(2));
    }

    /** A level's corner keeps to the world's grid and has the camera near its middle. */
    @Test
    void cornerSnapsToTheWorld() {
        for (int level = 0; level < MediaGrid.LEVELS; ++level) {
            final double size = MediaGrid.voxelSize(level);
            for (double camera : new double[] {0, 0.3, -0.3, 10.75, -1234.6, 98_765.25}) {
                final double world = MediaGrid.corner(camera, level) + camera;
                assertEquals(0, Math.IEEEremainder(world, size), 1e-6, "on the world's grid");
                final double into = (camera - world) / size;
                assertTrue(
                        into >= MediaGrid.SIZE / 2.0 && into < MediaGrid.SIZE / 2.0 + 1,
                        "camera in the middle voxel, was " + into);
            }
        }
    }
}
