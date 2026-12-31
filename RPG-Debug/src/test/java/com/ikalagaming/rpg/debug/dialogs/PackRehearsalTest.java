package com.ikalagaming.rpg.debug.dialogs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.dialog.editor.play.Play;
import com.ikalagaming.dialog.editor.play.Setting;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.talk.Consequence;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

/** Plays the conversation of a small pack. */
class PackRehearsalTest {

    @TempDir Path folder;

    private Play<Formula, Consequence> play;

    @BeforeEach
    void open() {
        play = new Play<>(new TalkPack(folder).game().load(), "en");
        play.start(TalkPack.BAKER);
    }

    private Setting setting(String label) {
        final List<Setting> all = play.getRehearsal().settings();
        return all.stream()
                .filter(one -> one.getLabel().equals(label))
                .findFirst()
                .orElseThrow(
                        () ->
                                new AssertionError(
                                        label
                                                + " in "
                                                + all.stream().map(Setting::getLabel).toList()));
    }

    private String last() {
        return play.moments().getLast().text();
    }

    private Play.Answer answer(String name) {
        return play.answers().stream()
                .filter(one -> one.reply().equals(name))
                .findFirst()
                .orElseThrow();
    }

    /** What is said comes with who says it, and changes the settings. */
    @Test
    void changesSettings() {
        assertEquals("Bread?", last());
        assertEquals("Baker", play.moments().getLast().who());
        assertEquals("unknown", setting("bread").getValue());
        play.pick("ask");
        assertEquals("accepted", setting("bread").getValue());
        assertTrue(setting("Ann remembers \"likes bread\"").isOn());
        assertEquals("More bread?", last());
        assertFalse(answer("ask").canPick(), "It is offered once");
    }

    /** What the player can't pay is locked, and what they pay goes to whom they talk to. */
    @Test
    void paysAndGets() {
        assertFalse(answer("buy").canPick());
        setting("Ann's money").set(12);
        assertTrue(answer("buy").canPick());
        play.pick("buy");
        assertEquals(2, setting("Ann's money").number());
        assertEquals(15, setting("Baker's money").number());
        assertTrue(setting("Ann has \"bread\"").isOn());
    }

    /** What another conversation asks about isn't in the way. */
    @Test
    void showsWhatMatters() {
        final TalkPack pack = new TalkPack(folder);
        pack.write(
                "town/dialogs/bo.yml",
                "{ cast: { bo: bo }, start: [{ go: hm }], lines: { hm: {} } }");
        pack.write("town/lang/en/dialogs/bo.yml", "hm: Hm.");
        final var rehearsal = pack.game().load().rehearse("en");
        rehearsal.on(TalkPack.BAKER);
        assertEquals(
                List.of("Who talks", "They have met Bo before", "Bo of Ann"),
                rehearsal.settings("town:bo").stream().map(Setting::getLabel).toList());
        assertTrue(rehearsal.settings().size() > 5);
    }

    /** Someone else has other things and memories. */
    @Test
    void someoneElseCanTalk() {
        play.pick("ask");
        assertTrue(setting("Who talks").set("town:bo"));
        assertEquals(50, setting("Bo's money").number());
        assertFalse(setting("Bo remembers \"likes bread\"").isOn());
        assertTrue(answer("ask").canPick(), "Bo hasn't asked");
        assertTrue(answer("buy").canPick());
    }

    /** What would come of it further on has to be possible, too. */
    @Test
    void looksAhead() {
        play.pick("ask");
        assertFalse(answer("show").canPick(), "There is no bread to hand over");
        setting("Ann has \"bread\"").set(true);
        assertTrue(setting("bread").getNote().startsWith("Achieved"));
        assertTrue(answer("show").canPick());
        play.pick("show");
        assertEquals("completed", setting("bread").getValue());
        assertFalse(setting("Ann has \"bread\"").isOn());
    }

    /** Both ways a check can go can be tried, with the chances the rules have. */
    @Test
    void triesThings() {
        play.pick("charm");
        assertEquals(0.55, play.attempt().chances().get("won"), 0.001);
        play.takeBack();
        play.pick("ask");
        play.pick("charm");
        assertEquals(1 - 0.45 * 0.45, play.attempt().chances().get("won"), 0.001);
        assertTrue(play.attempt().text().contains("You know what they like."));
        play.turnOut("won");
        assertEquals(25, setting("Baker of Ann").number());
        assertEquals("warm", setting("Baker of Ann").getNote());
        assertEquals("Bread, my friend?", last());
        assertFalse(answer("charm").canPick(), "It is tried once");
    }

    /** After files changed, it goes on as it was. */
    @Test
    void goesOnAfterChanges() {
        play.pick("charm");
        play.turnOut("lost");
        assertEquals("angry", setting("Baker's mood").getValue());
        final Play<Formula, Consequence> before = play;
        play = new Play<>(new PackDialogs(List.of(folder), TalkPack.ID).load(), "en");
        play.resume(before);
        assertEquals("angry", setting("Baker's mood").getValue());
        assertFalse(answer("charm").canPick());
    }
}
