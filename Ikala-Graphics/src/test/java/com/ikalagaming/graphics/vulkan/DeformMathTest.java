package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The deformation field's packing, refill and footprints. */
class DeformMathTest {

    /**
     * A press packs and unpacks to the tenth of a millimeter, a deeper press packs larger whatever
     * the surface, so atomicMax keeps it, and a rim packs below an untouched-looking press but
     * above zero.
     */
    @Test
    void testPacking() {
        final int press = DeformMath.pack(0.12, 1.25);
        assertEquals(0.12, DeformMath.depth(press), 1e-4);
        assertEquals(DeformMath.heightKey(1.25), press & 0xFFFF);
        assertTrue(Integer.compareUnsigned(DeformMath.pack(0.13, 0), press) > 0);
        final int rim = DeformMath.pack(-0.02, 1.25);
        assertEquals(-0.02, DeformMath.depth(rim), 1e-4);
        assertTrue(Integer.compareUnsigned(rim, 0) > 0);
        assertTrue(Integer.compareUnsigned(rim, press) < 0);
        assertEquals(0, DeformMath.depth(0));
        // Wrapping keeps neighbors apart
        assertEquals(
                DeformMath.index(DeformMath.SIZE + 5, -1),
                DeformMath.index(5, DeformMath.SIZE - 1));
    }

    /** Refill moves a press and a rim toward nothing, then clears the texel. */
    @Test
    void testRefill() {
        final int press = DeformMath.pack(0.01, 0);
        final int halfway = DeformMath.refill(press, 0.01, 0.5);
        assertEquals(0.005, DeformMath.depth(halfway), 1e-4);
        assertEquals(0, DeformMath.refill(press, 0.01, 2));
        final int rim = DeformMath.pack(-0.01, 0);
        assertEquals(-0.005, DeformMath.depth(DeformMath.refill(rim, 0.01, 0.5)), 1e-4);
        assertEquals(press, DeformMath.refill(press, 0, 1));
    }

    /** A wall keeps its own start unless that leaves it under two texels wide. */
    @Test
    void testWallEdge() {
        assertEquals(0.6, DeformMath.wallEdge(0.6, 0.5), 1e-9);
        // A 0.3 m box's 0.85 start leaves 4.5 cm; two texels are 6.25 cm
        assertEquals(1 - 0.0625 / 0.3, DeformMath.wallEdge(0.85, 0.3), 1e-9);
        assertEquals(0, DeformMath.wallEdge(0.6, 0.05), 1e-9);
    }

    /** An easing top starts all the way from its new height and eases out to it smoothly. */
    @Test
    void testEaseLeft() {
        assertEquals(1, DeformMath.easeLeft(0, 2), 1e-9);
        assertEquals(0.5, DeformMath.easeLeft(1, 2), 1e-9);
        assertEquals(0, DeformMath.easeLeft(2, 2), 1e-9);
        assertEquals(0, DeformMath.easeLeft(0, 0), 1e-9);
        // Slow at both ends
        assertTrue(1 - DeformMath.easeLeft(0.1, 2) < 0.1 / 2);
    }

    /** A footprint is flat in its middle, eases to nothing at its edge, then rises in a rim. */
    @Test
    void testProfile() {
        assertEquals(0.1, DeformMath.profile(0.3, 0.6, 0.1, 0.5, 0.02));
        assertEquals(0.05, DeformMath.profile(0.8, 0.6, 0.1, 0.5, 0.02), 1e-9);
        assertEquals(0, DeformMath.profile(1, 0.6, 0.1, 0.5, 0.02), 1e-9);
        assertEquals(-0.02, DeformMath.profile(1.25, 0.6, 0.1, 0.5, 0.02), 1e-9);
        assertEquals(0, DeformMath.profile(1.6, 0.6, 0.1, 0.5, 0.02));
    }
}
