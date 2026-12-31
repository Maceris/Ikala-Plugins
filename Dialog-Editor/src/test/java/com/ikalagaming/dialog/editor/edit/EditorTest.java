package com.ikalagaming.dialog.editor.edit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.dialog.DialogReader;
import com.ikalagaming.dialog.editor.TownGame;
import com.ikalagaming.dialog.editor.Towns;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/** Changes files, takes that back, and gets along with others who change them. */
class EditorTest {

    @TempDir Path folder;

    private TownGame game;
    private Editor<String, String> editor;

    @BeforeEach
    void write() {
        game = Towns.in(folder);
        editor = new Editor<>(game);
    }

    private boolean field(String reply, String key, Object value) {
        return editor.change(
                "Change " + reply,
                draft ->
                        new Writing(editor.getProject(), draft, Towns.SMITH, TownGame.ENGLISH)
                                .field(Entry.reply(reply), key, value));
    }

    @Test
    void changesAreTakenBackAndDoneAgain() {
        assertNull(editor.lastChange());
        assertTrue(field("ask", DialogReader.KEY_ONCE, true));
        final String after = game.logic("smith");
        assertEquals("Change ask", editor.lastChange());
        assertTrue(editor.undo());
        assertEquals(Towns.LOGIC, game.logic("smith"));
        assertFalse(editor.undo());
        assertEquals("Change ask", editor.lastUndone());
        assertTrue(editor.redo());
        assertEquals(after, game.logic("smith"));
        assertTrue(editor.getProject().dialogs().get(Towns.SMITH).replies().get("ask").isOnce());
    }

    /** Nothing changes if the game couldn't be played afterwards. */
    @Test
    void mistakesAreRefused() {
        assertFalse(field("ask", DialogReader.KEY_IF, TownGame.NONSENSE));
        assertTrue(editor.getRefusals().getFirst().contains("makes no sense"));
        assertEquals(Towns.LOGIC, game.logic("smith"));
        assertNull(editor.lastChange());
        // It isn't seen as somebody else's change either
        assertFalse(editor.refresh());
        assertTrue(field("ask", DialogReader.KEY_IF, "raining"));
        assertEquals(List.of(), editor.getRefusals());
    }

    /** A mistake that was there before doesn't keep anyone from changing something else. */
    @Test
    void oldMistakesDontMatter() {
        game.logic("night", "parent: smith\ncast: { smith: smith }\nstart: [{ go: gone }]\n");
        assertTrue(editor.refresh());
        assertTrue(editor.getProblems().stream().anyMatch(one -> one.isError()));
        assertTrue(
                field("ask", DialogReader.KEY_ONCE, true), () -> editor.getRefusals().toString());
    }

    @Test
    void whatOthersChangedIsKept() {
        assertFalse(editor.refresh());
        assertTrue(field("ask", DialogReader.KEY_ONCE, true));
        final String theirs = game.logic("smith") + "# Theirs\n";
        game.logic("smith", theirs);
        assertFalse(editor.undo());
        assertEquals(1, editor.getRefusals().size());
        assertEquals(theirs, game.logic("smith"));
        assertTrue(editor.refresh());
        // Other places in the file can still be changed
        assertTrue(field("buy", DialogReader.KEY_ONCE, true));
        assertTrue(game.logic("smith").endsWith("# Theirs\n"));
    }

    @Test
    void newFilesAreNoticed() {
        game.logic(
                "baker", "cast: { baker: baker }\nstart: [{ go: hello }]\nlines: { hello: {} }\n");
        assertTrue(editor.refresh());
        assertTrue(editor.getProject().dialogs().containsKey("town:baker"));
        assertFalse(editor.refresh());
    }

    @Test
    void nothingIsLeftBehind() throws Exception {
        assertTrue(field("ask", DialogReader.KEY_ONCE, true));
        try (Stream<Path> all = Files.walk(folder)) {
            assertEquals(6, all.filter(Files::isRegularFile).count());
        }
    }
}
