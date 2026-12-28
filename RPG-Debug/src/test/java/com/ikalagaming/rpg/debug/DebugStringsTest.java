package com.ikalagaming.rpg.debug;

import static org.junit.jupiter.api.Assertions.assertFalse;

import com.ikalagaming.textcommand.Answer;
import com.ikalagaming.textcommand.Explanation;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import java.util.ResourceBundle;
import java.util.stream.Stream;

/** Tests that there are words for everything the parser can tell. */
class DebugStringsTest {

    @TestFactory
    Stream<DynamicTest> everythingHasWords() {
        final ResourceBundle bundle = ResourceBundle.getBundle("com.ikalagaming.rpg.debug.strings");
        return Stream.of(
                        keys("WHY_", Explanation.Why.values()),
                        keys("MISS_", Explanation.Miss.values()),
                        keys("ASKS_", Answer.Reason.values()))
                .flatMap(keys -> keys)
                .map(
                        key ->
                                DynamicTest.dynamicTest(
                                        key, () -> assertFalse(bundle.getString(key).isBlank())));
    }

    private static Stream<String> keys(String start, Enum<?>[] values) {
        return Stream.of(values).map(value -> start + value.name());
    }
}
