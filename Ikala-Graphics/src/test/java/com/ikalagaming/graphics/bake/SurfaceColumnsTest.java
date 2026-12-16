package com.ikalagaming.graphics.bake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.SurfaceLayer;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

/** Tests for {@link SurfaceColumns}. */
class SurfaceColumnsTest {

    /** A layer with no surface in any column. */
    private static short[] noTops() {
        final short[] tops = new short[SurfaceColumns.COLUMNS];
        Arrays.fill(tops, SurfaceColumns.NONE);
        return tops;
    }

    private static SurfaceColumns layer(short[] tops, byte[] flags) {
        return new SurfaceColumns(
                16,
                tops,
                new short[SurfaceColumns.COLUMNS],
                new int[SurfaceColumns.COLUMNS],
                null,
                flags);
    }

    /** No surface means nothing to press. */
    @Test
    void testEmptyIsNotPressable() {
        assertFalse(layer(noTops(), null).pressable());
    }

    /** Without flags, every column with a surface may be pressed. */
    @Test
    void testNoFlagsMeansPressable() {
        final short[] tops = noTops();
        tops[SurfaceColumns.index(3, 4)] = 8;
        assertTrue(layer(tops, null).pressable());
    }

    /** A column flagged not pressable doesn't count. */
    @Test
    void testFlaggedOff() {
        final short[] tops = noTops();
        final int column = SurfaceColumns.index(3, 4);
        tops[column] = 8;
        final byte[] flags = new byte[SurfaceColumns.COLUMNS];
        assertFalse(layer(tops, flags).pressable());
        flags[column] = SurfaceColumns.PRESSABLE;
        assertTrue(layer(tops, flags).pressable());
    }

    /** The ring around the section is a neighbor's, so it doesn't make the section pressable. */
    @Test
    void testRingIgnored() {
        final short[] tops = noTops();
        tops[SurfaceColumns.index(-1, 5)] = 8;
        tops[SurfaceColumns.index(SurfaceColumns.SECTION, 5)] = 8;
        assertFalse(layer(tops, null).pressable());
    }

    /** The game's flag and the baker's are the same bit. */
    @Test
    void testFlagMatchesLayer() {
        assertEquals(SurfaceLayer.PRESSABLE, SurfaceColumns.PRESSABLE);
    }
}
