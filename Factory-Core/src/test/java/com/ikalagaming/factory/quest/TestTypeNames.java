package com.ikalagaming.factory.quest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.ikalagaming.factory.FactoryStrings;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Arrays;
import java.util.stream.Stream;

/** Requirement and reward types are named from the real bundle, with no translation missing. */
class TestTypeNames {

    /**
     * The enums whose constants name themselves through the bundle.
     *
     * @return Each enum's name and constants.
     */
    static Stream<Arguments> types() {
        return Stream.of(
                Arguments.of("RequirementType", RequirementType.values()),
                Arguments.of("RewardType", RewardType.values()));
    }

    /**
     * Every constant of each type has a translation: a non-blank name that isn't a key of the
     * bundle (the loader gives the key back when the translation is missing), and no two constants
     * share one.
     *
     * @param type The type's name.
     * @param constants The constants of one type.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("types")
    void everyConstantHasItsOwnTranslation(String type, Enum<?>[] constants) {
        var keys = FactoryStrings.bundle().keySet();
        for (Enum<?> constant : constants) {
            final String name = constant.toString();
            assertFalse(name.isBlank(), constant.name());
            assertFalse(keys.contains(name), constant.name() + " has no translation: " + name);
        }
        assertEquals(
                constants.length,
                Arrays.stream(constants).map(Object::toString).distinct().count(),
                "Each constant is named differently");
    }
}
