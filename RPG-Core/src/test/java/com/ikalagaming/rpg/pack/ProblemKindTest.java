package com.ikalagaming.rpg.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.ResourceBundle;

/** Tests the messages of problems. */
class ProblemKindTest {

    /**
     * Every kind has a message.
     *
     * @param kind The kind.
     */
    @ParameterizedTest
    @EnumSource(ProblemKind.class)
    void everyKindHasAMessage(ProblemKind kind) {
        assertTrue(
                ResourceBundle.getBundle("com.ikalagaming.rpg.strings").containsKey(kind.name()));
    }

    /** Problems say where they are, then what is wrong and how to fix it. */
    @Test
    void problemsReadWell() {
        final Problem problem =
                new Problem(
                        "inn/maps/room.yml", "areas.room", ProblemKind.AREA_TWICE, List.of("room"));
        assertEquals(
                "error: inn/maps/room.yml, areas.room: room is already a room, a fence or an area."
                        + " Each room is an area too, so give this one another name",
                problem.toString());
    }
}
