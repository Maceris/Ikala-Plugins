package com.ikalagaming.dialog.editor.play;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.dialog.DialogRunner;
import com.ikalagaming.dialog.editor.TownGame;
import com.ikalagaming.dialog.editor.Towns;
import com.ikalagaming.dialog.editor.edit.Entry;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

/** Plays conversations. */
class PlayTest {

    @TempDir Path folder;

    private TownGame game;
    private Play<String, String> play;

    @BeforeEach
    void write() {
        game = Towns.in(folder);
        play = new Play<>(game.load(), TownGame.ENGLISH);
    }

    private void set(String fact) {
        play.getRehearsal().settings().stream()
                .filter(one -> one.getId().equals(fact))
                .findFirst()
                .orElseThrow()
                .set(true);
    }

    private List<String> said() {
        return play.moments().stream().map(Play.Moment::text).toList();
    }

    private Play.Answer answer(String name) {
        return play.answers().stream()
                .filter(one -> one.reply().equals(name))
                .findFirst()
                .orElseThrow();
    }

    /** Lines lead on by themselves until something can be answered. */
    @Test
    void conversationsAreHeld() {
        play.start(Towns.SMITH);
        play.pick("ask");
        assertEquals(
                List.of(
                        "What do you want?",
                        "What does it cost?",
                        "Five coins: take it or leave it.",
                        "What do you want?"),
                said());
        play.pick("bye");
        assertNull(play.getPlace());
        assertEquals(List.of(), play.answers());
    }

    /** What can't be answered is there too, with why. */
    @Test
    void everythingSaysWhyItIsntOffered() {
        play.start(Towns.SMITH);
        assertEquals(DialogRunner.Why.TEST, answer("beg").why());
        assertEquals("town:too_dear", answer("buy").locked());
        assertEquals("5 coins", answer("buy").note());
        assertFalse(answer("buy").canPick());
        play.pick("buy");
        assertEquals(1, play.moments().size());
        set("rich");
        play.pick("buy");
        assertEquals("makes sold true", said().get(3));
        assertTrue(
                play.getRehearsal().settings().stream()
                        .anyMatch(one -> "sold".equals(one.getId()) && one.isOn()));
    }

    /** Whoever plays says how it goes. */
    @Test
    void whatIsTriedGoesAsWanted() {
        play.start(Towns.SMITH);
        assertEquals(2, play.untried(Towns.SMITH).size());
        set("raining");
        play.pick("beg");
        assertEquals("talking 12", play.attempt().text());
        assertEquals(List.of(), play.answers());
        play.takeBack();
        assertNull(play.attempt());
        play.pick("beg");
        play.turnOut("good");
        assertTrue(said().contains("Oh, well."));
        assertEquals("bad", play.untried(Towns.SMITH).getFirst().result());
        assertEquals(DialogRunner.Why.SETTLED, answer("beg").why());
    }

    @Test
    void anyLineCanBeTheFirst() {
        play.startAt(Towns.SMITH, "sold");
        assertEquals(List.of("There.", "makes sold true", "What do you want?"), said());
        assertTrue(play.wasSeen(Towns.SMITH, Entry.line("hello")));
        assertFalse(play.wasSeen(Towns.SMITH, Entry.line("fine")));
        play.startAt(Towns.SMITH, "gone");
        assertNull(play.getPlace());
    }

    /** Somebody has to say that a script is over, and a fight ends the conversation. */
    @Test
    void scriptsAreWaitedFor() {
        game.logic("smith", Towns.LOGIC.replace("fact: sold", "fact: script"));
        play = new Play<>(game.load(), TownGame.ENGLISH);
        play.startAt(Towns.SMITH, "sold");
        assertTrue(play.isWaiting());
        assertEquals(List.of(), play.answers());
        play.goOn();
        assertFalse(play.isWaiting());
        assertEquals("What do you want?", said().getLast());

        game.logic("smith", Towns.LOGIC.replace("fact: sold", "fact: fight"));
        play = new Play<>(game.load(), TownGame.ENGLISH);
        play.startAt(Towns.SMITH, "sold");
        assertNull(play.getPlace());
        assertFalse(play.isWaiting());
    }

    /** Changing a file doesn't start it over. */
    @Test
    void itGoesOnAfterChanges() {
        play.start(Towns.SMITH);
        set("raining");
        play.pick("beg");
        game.words(
                "smith", TownGame.ENGLISH, Towns.WORDS.replace("What does it cost?", "How much?"));
        final Play<String, String> next = new Play<>(game.load(), TownGame.ENGLISH);
        next.resume(play);
        play = next;
        assertNotNull(play.attempt());
        play.takeBack();
        assertNull(answer("beg").why());
        assertEquals("How much?", answer("ask").text());
        game.logic("smith", "cast: { smith: smith }\nstart: [{ go: hi }]\nlines: { hi: {} }\n");
        final Play<String, String> last = new Play<>(game.load(), TownGame.ENGLISH);
        last.resume(play);
        assertNull(last.getPlace());
        assertEquals(1, last.moments().size());
    }

    /** Lines that lead in circles don't go on forever. */
    @Test
    void circlesEnd() {
        game.logic(
                "smith",
                "cast: { smith: smith }\nstart: [{ go: a }]\nlines: { a: { go: b }, b: { go: a } }\n");
        play = new Play<>(game.load(), TownGame.ENGLISH);
        play.start(Towns.SMITH);
        assertFalse(play.moments().size() > 200);
    }
}
