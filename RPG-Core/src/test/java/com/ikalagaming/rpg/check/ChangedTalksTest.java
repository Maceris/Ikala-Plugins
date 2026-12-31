package com.ikalagaming.rpg.check;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.TestPacks;
import com.ikalagaming.rpg.language.PackLanguage;
import com.ikalagaming.rpg.pack.PackException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Optional;

/** Changes files while a game with them is played. */
class ChangedTalksTest {

    private static final String COOK = "inn:cook";
    private static final String TURNS = "rules/turns.yml";

    @TempDir Path folder;

    private TestPacks packs;
    private ChangedTalks changed;

    @BeforeEach
    void start() throws PackException {
        packs = new TestPacks(folder);
        changed = new ChangedTalks(packs.load("inn"), PackLanguage.SOURCE);
        assertNothing();
    }

    private void assertNothing() {
        assertEquals(Optional.empty(), changed.look());
        assertEquals(Optional.empty(), changed.look());
    }

    /** The first look after a change leaves it alone, as it may still be written. */
    private ChangedTalks.Change next() {
        assertEquals(Optional.empty(), changed.look());
        return changed.look().orElseThrow();
    }

    @Test
    void savedFilesAreRead() {
        packs.change(TestPacks.DIALOG_FILE, "leave: {}", "leave: {}\n  nod: { go: hello }");
        packs.change(TestPacks.DIALOG_FILE, "leave] }", "nod, leave] }");
        packs.write(
                TestPacks.DIALOG_WORDS_FILE,
                packs.read(TestPacks.DIALOG_WORDS_FILE) + "nod: { pick: Nod }\n");
        final ChangedTalks.Change change = next();
        assertTrue(change.problems().isEmpty(), () -> "" + change.problems());
        assertNotNull(change.language());
        assertTrue(change.talks().dialogs().get(COOK).replies().containsKey("nod"));
        assertNothing();
    }

    /** What would keep a game from starting isn't used, until it is fixed. */
    @Test
    void brokenFilesAreNot() {
        packs.change(TestPacks.DIALOG_FILE, "go: thanks }, { go: hello }]", "go: nowhere }]");
        final ChangedTalks.Change broken = next();
        assertNull(broken.talks());
        assertFalse(broken.isRestChanged());
        assertEquals(TestPacks.DIALOG_FILE, broken.problems().getFirst().file());
        assertNothing();
        packs.change(TestPacks.DIALOG_FILE, "go: nowhere }]", "go: thanks }, { go: hello }]");
        assertNotNull(next().talks());
    }

    /** A line without words can be played, but whoever writes is told. */
    @Test
    void missingWordsAreTold() {
        packs.change(TestPacks.DIALOG_WORDS_FILE, "thanks: Thanks.\n", "");
        final ChangedTalks.Change change = next();
        assertNotNull(change.talks());
        assertEquals(1, change.problems().size(), () -> "" + change.problems());
        // Not again after each change
        packs.change(TestPacks.DIALOG_WORDS_FILE, "pick: Agree", "pick: Yes");
        assertTrue(next().problems().isEmpty());
    }

    /** What the game is made of can't change while it goes on, and people may talk about it. */
    @Test
    void theRestHasToWait() {
        final String before = packs.read(TURNS);
        packs.write(TURNS, before + "# Longer\n");
        assertNothing();
        packs.change(TestPacks.DIALOG_WORDS_FILE, "Thanks.", "Thank you.");
        final ChangedTalks.Change change = next();
        assertTrue(change.isRestChanged());
        assertNull(change.talks());
        // Once is enough
        packs.change(TestPacks.DIALOG_WORDS_FILE, "Thank you.", "Many thanks.");
        assertNothing();
    }
}
