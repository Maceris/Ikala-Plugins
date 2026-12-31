package com.ikalagaming.rpg.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.state.ThingId;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Tests finding the answer someone typed. */
class ConversationTest {

    private static final ThingId ANN = new ThingId("inn", "ann");
    private static final ThingId COOK = new ThingId("inn", "cook");

    private static final Conversation TALK =
            Conversation.begin(ANN, COOK)
                    .answered(
                            1,
                            List.of(
                                    answer("", "Ask about the soup.", "soup?"),
                                    answer("", "Ask about the oven"),
                                    answer("", "Leave", "goodbye", "bye"),
                                    answer("", "汤里有什么")),
                            Map.of("", menu("", "Never mind")),
                            null);

    private static final Conversation MENU =
            Conversation.begin(ANN, COOK)
                    .answered(
                            1,
                            List.of(
                                    answer("ask", "The soup"),
                                    answer("ask", "The oven"),
                                    answer("", "Leave")),
                            Map.of("", menu("", "Never mind"), "ask", menu("ask", "Ask about")),
                            null);

    private static Conversation.Answer answer(String menu, String text, String... also) {
        return new Conversation.Answer(text, text, text, List.of(also), null, null, menu, false);
    }

    private static Conversation.Answer menu(String name, String text) {
        return new Conversation.Answer(name, text, text, List.of(), null, null, "", true);
    }

    private static List<String> texts(Conversation talk) {
        return talk.answers().stream().map(Conversation.Answer::text).toList();
    }

    private static Conversation.Answer at(int answer) {
        return answer < 0 ? null : TALK.answers().get(answer);
    }

    /** A menu takes the place of the rest until it is closed or something else is said. */
    @Test
    void menusOpenAndClose() {
        assertEquals(List.of("Ask about", "Leave"), texts(MENU));
        final Conversation open = MENU.open("ask");
        assertEquals(List.of("The soup", "The oven", "Never mind"), texts(open));
        assertEquals(List.of("Ask about", "Leave"), texts(open.open("")));
        final Conversation same = open.answered(1, open.offered(), open.menus(), null);
        assertEquals(texts(open), texts(same));
        final Conversation later = open.answered(2, open.offered(), open.menus(), null);
        assertEquals(texts(MENU), texts(later));
        final Conversation gone =
                open.answered(1, List.of(answer("", "Leave")), open.menus(), null);
        assertEquals(List.of("Leave"), texts(gone));
    }

    /** What is in a menu can be typed without opening it. */
    @Test
    void menusNeedNotBeOpened() {
        assertEquals("The oven", MENU.called("the oven").text());
        assertEquals("The soup", MENU.partly("soup").text());
        assertEquals("The soup", MENU.open("ask").partly("soup").text());
        assertTrue(MENU.called("ask about").isMenu());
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
        assertEquals(at(answer), TALK.called(typed));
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
        assertEquals(at(answer), TALK.partly(typed));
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
