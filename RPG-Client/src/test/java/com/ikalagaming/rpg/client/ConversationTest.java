package com.ikalagaming.rpg.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.state.ThingId;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Collections;
import java.util.List;

/** Tests finding the answer someone typed. */
class ConversationTest {

    private static final ThingId ANN = new ThingId("inn", "ann");
    private static final ThingId COOK = new ThingId("inn", "cook");

    private static final Conversation TALK =
            new Conversation(
                    ANN,
                    COOK,
                    1,
                    List.of(),
                    List.of(
                            answer("Ask about the soup.", "soup?"),
                            answer("Ask about the oven"),
                            answer("Leave", "goodbye", "bye"),
                            answer("汤里有什么")),
                    null,
                    false);

    private static Conversation.Answer answer(String text, String... also) {
        return new Conversation.Answer(text, text, text, List.of(also), null, null);
    }

    /** The whole text of an answer, or another one for it, however it is written. */
    @ParameterizedTest
    @CsvSource({
        "ask about the soup, 0",
        "ASK ABOUT THE OVEN!, 1",
        "soup, 0",
        "Bye., 2",
        "ask about, -1",
        "'', -1"
    })
    void answersAreFound(String typed, int answer) {
        assertEquals(answer, TALK.called(typed));
    }

    /** Parts have to fit only one, and begin with a word. */
    @ParameterizedTest
    @CsvSource({
        "ask oven, 1",
        "the soup, 0",
        "ask, -1",
        "oup, -1",
        "le, 2",
        "什么, 3",
        "?, -1",
        "ask about the weather, -1"
    })
    void partsAreFound(String typed, int answer) {
        assertEquals(answer, TALK.partly(typed));
    }

    /** What was said long ago is dropped, and at the end there is nothing left to answer. */
    @Test
    void itDoesntGrowForever() {
        final Conversation much =
                TALK.with(Collections.nCopies(500, "Soup.")).with(List.of("Bye."));
        assertTrue(much.said().size() < 100);
        assertEquals("Bye.", much.said().getLast());
        assertTrue(much.over().isOver());
        assertEquals(List.of(), much.over().answers());
    }
}
