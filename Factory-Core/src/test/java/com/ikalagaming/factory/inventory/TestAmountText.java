package com.ikalagaming.factory.inventory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Tests for reading typed amounts. */
class TestAmountText {

    /** Numbers and suffixes. */
    @ParameterizedTest
    @CsvSource(
            delimiter = ';',
            value = {
                "64; 64",
                "1,000; 1000",
                "1k; 1000",
                "1.5M; 1500000",
                " 2 b ; 2000000000",
                "3t; 3000000000000",
                "4.11qa; 4110000000000000",
                "2qi; 2000000000000000000",
                "1.9999; 1",
                "0; 0",
                "9qi; 2305843009213693952",
            })
    void testParse(String text, long expected) {
        assertEquals(expected, AmountText.parse(text).orElseThrow());
    }

    /** Text that isn't an amount. */
    @ParameterizedTest
    @ValueSource(strings = {"", "k", "-5", "+5", "abc", "1x", "1.2.3"})
    void testNotAmounts(String text) {
        assertTrue(AmountText.parse(text).isEmpty());
    }

    /** Amounts to take are at most what there is, and never none. */
    @ParameterizedTest
    @CsvSource(
            delimiter = ';',
            value = {
                "half; 7; 3",
                "HALF; 1; 1",
                "all; 7; 7",
                "64; 7; 7",
                "2; 7; 2",
                "0.5; 7; -1",
                "0; 7; -1",
                "5; 0; -1"
            })
    void testTake(String text, long available, long expected) {
        assertEquals(expected, AmountText.take(text, available).orElse(-1));
    }
}
