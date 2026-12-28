package com.ikalagaming.graphics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Tests for {@link Srgb}. */
class SrgbTest {
    /** Decoding a byte and encoding it again gives the same byte. */
    @Test
    void testBytesRoundTrip() {
        for (int i = 0; i <= Srgb.MAX_BYTE; ++i) {
            assertEquals(i, Srgb.encodeByte(Srgb.decodeByte(i)));
        }
    }

    /** Known points of the curve, on both sides of where it stops being a line. */
    @Test
    void testKnownValues() {
        assertEquals(0.214, Srgb.decode(0.5f), 1e-3);
        assertEquals(0.214, Srgb.toLinear(0.5), 1e-3);
        assertEquals(0.01 / 12.92, Srgb.toLinear(0.01), 1e-12);
        assertEquals(0.735, Srgb.fromLinear(0.5), 1e-3);
        assertEquals(0, Srgb.decode(0));
        assertEquals(1, Srgb.decode(1), 1e-6);
    }

    /** Encoding floats undoes decoding them. */
    @Test
    void testFloatsRoundTrip() {
        for (int i = 0; i <= 100; ++i) {
            final float encoded = i / 100f;
            assertEquals(encoded, Srgb.encode(Srgb.decode(encoded)), 1e-5, "At " + i);
        }
    }

    /** Values out of range are clamped, except the bright ones that are asked for. */
    @Test
    void testOutOfRange() {
        assertEquals(0, Srgb.decode(-1));
        assertEquals(1, Srgb.decode(2), 1e-6);
        assertEquals(0, Srgb.encode(-1));
        assertEquals(Srgb.encode(1), Srgb.encode(2));
        assertEquals(0, Srgb.encodeByte(-1));
        assertEquals(Srgb.MAX_BYTE, Srgb.encodeByte(2));
        assertEquals(0, Srgb.encodeBright(-1));
        assertTrue(Srgb.encodeBright(2) > 1);
        assertEquals(Srgb.encode(0.3f), Srgb.encodeBright(0.3f));
    }
}
