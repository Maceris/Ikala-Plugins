package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SharedBufferTest {

    @ParameterizedTest
    @CsvSource({"-10, 0", "0, 0", "1, 16", "15, 16", "16, 16", "17, 32"})
    void testAlignBytes(final long bytes, final long expected) {
        long aligned = SharedBuffer.align(bytes);
        assertEquals(expected, aligned);
    }

    @ParameterizedTest
    @CsvSource({
        "-10, 4, 0",
        "0, 4, 0",
        "44, -10, 0",
        "44, 0, 0",
        "0, 0, 0",
        "1, 16, 16",
        "5, 7, 16",
        "18, 7, 32",
        "29, 30, 32"
    })
    void testAlignBytesAndAlignment(final long bytes, final long alignment, final long expected) {
        long aligned = SharedBuffer.align(bytes, alignment);
        assertEquals(expected, aligned);
    }

    @ParameterizedTest
    @CsvSource({
        "-10, 4, 0",
        "0, 4, 0",
        "44, -10, 0",
        "44, 0, 0",
        "0, 0, 0",
        "1, 16, 16",
        "56, 25, 75",
        "5, 7, 7",
        "29, 30, 30"
    })
    void testAlignWithoutPadding(final long bytes, final long alignment, final long expected) {
        long aligned = SharedBuffer.alignWithoutPadding(bytes, alignment);
        assertEquals(expected, aligned);
    }
}
