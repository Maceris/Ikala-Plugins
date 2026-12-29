package com.ikalagaming.networking;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Random;

/** Tests for compressing messages. */
class TestCompression {

    private static final byte PLAIN = 1;
    private static final byte COMPRESSED = 2;

    /**
     * A message that compresses well.
     *
     * @param length How long it is after its first byte.
     * @return The message.
     */
    private static byte[] message(int length) {
        final byte[] out = new byte[1 + length];
        Arrays.fill(out, (byte) 7);
        out[0] = PLAIN;
        return out;
    }

    /** Large messages get smaller and come back without their first byte. */
    @Test
    void testCompressAndInflate() {
        for (int length : new int[] {Compression.COMPRESS_FROM, 1000, 1_000_000}) {
            final byte[] message = message(length);
            final byte[] compressed = Compression.compress(message, COMPRESSED);
            assertEquals(COMPRESSED, compressed[0]);
            assertTrue(compressed.length < message.length);
            assertArrayEquals(
                    Arrays.copyOfRange(message, 1, message.length),
                    Compression.inflate(compressed));
        }
    }

    /** Messages that are small, too large, or wouldn't get smaller stay as they are. */
    @Test
    void testLeftAlone() {
        final byte[] noise = new byte[1000];
        new Random(5).nextBytes(noise);
        for (byte[] message :
                new byte[][] {
                    message(0),
                    message(Compression.COMPRESS_FROM - 1),
                    message(Compression.MAX_INFLATED + 1),
                    noise
                }) {
            assertSame(message, Compression.compress(message, COMPRESSED));
        }
    }

    /** What is cut off, added to, or lies about its length is refused. */
    @Test
    void testDamaged() {
        final byte[] whole = Compression.compress(message(1000), COMPRESSED);
        for (int length = 1; length < whole.length; ++length) {
            assertRefused(Arrays.copyOf(whole, length));
        }
        assertRefused(Arrays.copyOf(whole, whole.length + 1));
        for (int claimed : new int[] {-1, 0, 999, 1001, Compression.MAX_INFLATED + 1}) {
            final byte[] lying = whole.clone();
            ByteBuffer.wrap(lying).putInt(1, claimed);
            assertRefused(lying);
        }
    }

    /**
     * Assert that bytes don't inflate.
     *
     * @param data The bytes.
     */
    private static void assertRefused(byte[] data) {
        assertThrows(IllegalArgumentException.class, () -> Compression.inflate(data));
    }
}
