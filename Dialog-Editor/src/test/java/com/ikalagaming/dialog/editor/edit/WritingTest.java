package com.ikalagaming.dialog.editor.edit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.dialog.DialogReader;
import com.ikalagaming.dialog.Words;
import com.ikalagaming.dialog.editor.TownGame;
import com.ikalagaming.dialog.editor.Towns;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

/** Changes conversations and looks at their files. */
class WritingTest {

    private static final Entry HELLO = Entry.line("hello");

    @TempDir Path folder;

    private TownGame game;
    private Editor<String, String> editor;

    @BeforeEach
    void write() {
        game = Towns.in(folder);
        editor = new Editor<>(game);
        assertEquals(
                List.of(), editor.getProblems().stream().filter(one -> one.isError()).toList());
    }

    private boolean change(Consumer<Writing> how) {
        return editor.change("Test", draft -> how.accept(writing(draft)));
    }

    private Writing writing(Draft draft) {
        return new Writing(editor.getProject(), draft, Towns.SMITH, TownGame.ENGLISH);
    }

    private void make(Consumer<Writing> how) {
        assertTrue(change(how), () -> editor.getRefusals().toString());
    }

    private String logic() {
        return game.logic("smith");
    }

    private String words() {
        return game.wordsOf("smith", TownGame.ENGLISH);
    }

    /** What a file says after one place in it is replaced. */
    private static String with(String text, String old, String now) {
        assertTrue(text.contains(old), old);
        return text.replace(old, now);
    }

    /** A new line gets its name from its words, and both files say where it belongs. */
    @Test
    void linesAreAdded() {
        make(it -> it.addLine(Source.of(Entry.line("go_away")), "go_away", "And don't come back!"));
        assertEquals(
                with(
                        Towns.LOGIC,
                        "  go_away: {}\n",
                        "  go_away: { go: and_dont_come_back }\n  and_dont_come_back: {}\n"),
                logic());
        assertTrue(
                words().contains(
                                "go_away: Go away!\nand_dont_come_back: \"And don't come back!\"\n"),
                words());
    }

    /** A new reply comes where it is wanted, also in the file. */
    @Test
    void repliesAreAdded() {
        make(it -> assertEquals("who_are_you", it.addReply(HELLO, 1, "Who are you?")));
        assertTrue(logic().contains("replies: [ask, who_are_you, buy, beg, bye]"), logic());
        assertTrue(logic().contains("# He likes that\n  who_are_you: {}\n"), logic());
        assertTrue(
                words().contains(
                                "ask: { pick: \"What does it cost?\" }\nwho_are_you: { pick: \"Who are you?\" }\n"),
                words());
    }

    /** A line that went on by itself no longer does once it can be answered. */
    @Test
    void repliesReplaceGoingOn() {
        make(it -> it.addReply(Entry.line("prices"), 0, "Too much."));
        assertTrue(logic().contains("replies: [too_much]"), logic());
        assertFalse(logic().contains("prices:\n    go: hello"), logic());
    }

    /** A line is called something else in every file that names it. */
    @Test
    void renamingChangesAllFiles() {
        game.logic("other", "cast: { smith: smith }\nstart: [{ go: smith/hello }]\n");
        assertTrue(editor.refresh());
        make(it -> it.rename(HELLO, "greeting"));
        assertEquals(
                Towns.LOGIC.replace("go: hello", "go: greeting").replace("  hello:", "  greeting:"),
                logic());
        assertTrue(words().contains("short with everyone.\ngreeting: What do you want?"), words());
        assertTrue(game.wordsOf("smith", TownGame.GERMAN).startsWith("greeting: Was gibt es?"));
        assertTrue(
                game.logic("night").contains("start: [{ go: smith/greeting }, { go: greeting }]"),
                game.logic("night"));
        assertTrue(game.logic("other").contains("go: smith/greeting"));
    }

    /** Files that aren't conversations can lead to lines too. */
    @Test
    void renamingChangesWhatElseLeadsThere() throws Exception {
        final Path watches = folder.resolve("watches.yml");
        Files.writeString(watches, "steal: { with: smith/go_away }\n");
        make(it -> it.rename(Entry.line("go_away"), "thief"));
        // This game says the whole of it there, so that is up to it
        assertEquals("steal: { with: thief }\n", Files.readString(watches));
    }

    @Test
    void repliesAreRenamed() {
        make(it -> it.rename(Entry.reply("buy"), "pay"));
        assertEquals(
                Towns.LOGIC.replace("[ask, buy,", "[ask, pay,").replace("  buy:", "  pay:"),
                logic());
        assertTrue(words().contains("\npay: { pick: I'll take it. }"), words());
    }

    @Test
    void namesMustBeFreeAndGood() {
        assertFalse(change(it -> it.rename(HELLO, "prices")));
        assertFalse(change(it -> it.rename(HELLO, "bye")), "a parent's reply has the name");
        assertFalse(change(it -> it.rename(HELLO, "No Good")));
        assertEquals(1, editor.getRefusals().size());
        assertEquals(Towns.LOGIC, logic());
    }

    /** What led to a line that is gone ends the conversation. */
    @Test
    void deletingClearsWhatLeadsThere() {
        make(it -> it.delete(Entry.line("go_away")));
        assertEquals(
                Towns.LOGIC
                        .replace("  - { if: angry, go: go_away }\n", "")
                        .replace("bad: [{ if: rude, go: go_away }]", "bad: []")
                        .replace("  go_away: {}\n", ""),
                logic());
        assertFalse(words().contains("Go away!"));

        make(it -> it.delete(Entry.reply("ask")));
        assertTrue(logic().contains("replies: [buy, beg, bye]"), logic());
        assertFalse(logic().contains("He likes that"), logic());
    }

    @Test
    void fieldsAreChanged() {
        final Entry bow = Entry.reply("buy");
        make(it -> it.field(bow, DialogReader.KEY_ONCE, true));
        assertTrue(logic().contains("  buy:\n    once: true\n"), logic());
        make(it -> it.field(bow, DialogReader.KEY_PRICE, null));
        assertFalse(logic().contains("price:"), logic());
    }

    /** The way on is kept when something is tried from now on, and when it no longer is. */
    @Test
    void checksKeepTheWayOn() {
        final Entry ask = Entry.reply("ask");
        make(it -> it.check(ask, "talking"));
        assertTrue(
                logic().contains(
                                "ask: { check: talking, difficulty: 10, then: { good: prices, bad:"
                                        + " [] } }"),
                logic());
        make(it -> it.check(ask, null));
        assertEquals(Towns.LOGIC, logic());
    }

    @Test
    void waysAreChanged() {
        make(
                it ->
                        it.lead(
                                Source.of(Entry.line("fine")),
                                List.of(new Way("raining", "sold"), new Way(null, "hello"))));
        assertTrue(
                logic().contains("fine: { go: [{ if: raining, go: sold }, { go: hello }] }"),
                logic());
        make(it -> it.lead(new Source(Entry.reply("beg"), "bad"), List.of()));
        assertTrue(logic().contains("bad: []"), logic());
        final Writing now = writing(new Draft());
        assertEquals(
                List.of(new Way("angry", "go_away"), new Way(null, "hello")),
                now.ways(Source.START));
        assertEquals(
                List.of(new Way(null, "fine")), now.ways(new Source(Entry.reply("beg"), "good")));
    }

    /** Words are found by where the game read them, however they are written. */
    @Test
    void wordsAreChanged() {
        final List<Words.Said> grumpy = List.of(new Words.Said(null, "Well?"));
        make(it -> it.way("hello", List.of(), grumpy));
        assertTrue(words().contains("\nhello: \"Well?\"\n"), words());
        make(it -> it.say(HELLO, "You again?"));
        assertEquals(
                List.of("Well?", "You again?"),
                editor.getProject().said(Towns.SMITH, "hello", TownGame.ENGLISH).stream()
                        .map(one -> one.said().getFirst().text())
                        .toList());
        final String second =
                editor.getProject().said(Towns.SMITH, "hello", TownGame.ENGLISH).get(1).field();
        make(
                it ->
                        it.way(
                                second,
                                List.of("again"),
                                List.of(
                                        new Words.Said("smith", "You again?"),
                                        new Words.Said("actor", "Me again."))));
        final Words.Way now =
                editor.getProject().said(Towns.SMITH, "hello", TownGame.ENGLISH).get(1);
        assertEquals(List.of("again"), now.when());
        assertEquals("actor", now.said().get(1).who());
        make(it -> it.way(second, List.of(), List.of()));
        assertEquals(1, editor.getProject().said(Towns.SMITH, "hello", TownGame.ENGLISH).size());
    }

    /** What a group of words asks for isn't repeated in each of them. */
    @Test
    void groupsKeepWhatTheyAskFor() {
        game.words(
                "smith",
                TownGame.ENGLISH,
                Towns.WORDS.replace(
                        "hello: What do you want?",
                        "hello:\n  lines:\n    - when: night\n      lines: [Yawn., Go to bed.]"));
        editor.refresh();
        final Words.Way bed =
                editor.getProject().said(Towns.SMITH, "hello", TownGame.ENGLISH).get(1);
        assertEquals(List.of("night"), bed.when());
        make(it -> it.way(bed.field(), bed.when(), List.of(new Words.Said(null, "Sleep."))));
        assertTrue(words().contains("lines: [Yawn., \"Sleep.\"]"), words());
    }

    @Test
    void repliesHaveWordsForTheMenu() {
        make(it -> it.wordField(Entry.reply("ask"), Words.KEY_PICK, "How much?"));
        assertTrue(words().contains("ask: { pick: \"How much?\" }"), words());
        make(it -> it.wordField(Entry.reply("ask"), Words.KEY_ALSO, List.of("price", "cost")));
        assertTrue(words().contains("ask: { pick: \"How much?\", also: [price, cost] }"), words());
    }

    /** A whole new conversation needs no file to be made first. */
    @Test
    void conversationsBegin() {
        assertTrue(
                editor.change(
                        "New",
                        draft ->
                                new Writing(
                                                editor.getProject(),
                                                draft,
                                                "town:baker",
                                                TownGame.ENGLISH)
                                        .begin(
                                                "baker",
                                                "baker",
                                                "anyone",
                                                List.of("bye"),
                                                "Fresh bread!")),
                () -> editor.getRefusals().toString());
        assertEquals(
                """
                parent: anyone
                cast:
                  baker: baker
                start:
                  - { go: hello }
                lines:
                  hello: { replies: [bye] }
                """,
                game.logic("baker"));
        assertEquals("hello: \"Fresh bread!\"\n", game.wordsOf("baker", TownGame.ENGLISH));
        assertTrue(editor.getProject().dialogs().containsKey("town:baker"));

        assertTrue(editor.undo());
        assertFalse(Files.exists(folder.resolve("logic/baker.yml")));
    }

    @Test
    void leadingIsFound() {
        assertEquals(
                List.of(Entry.line("prices"), Entry.line("sold"), Entry.line("fine")),
                Writing.leading(editor.getProject(), Towns.SMITH, HELLO));
        assertEquals(
                List.of(HELLO, Entry.line("hm")),
                Writing.leading(editor.getProject(), Towns.SMITH, Entry.reply("bye")));
    }

    @Test
    void namesComeFromWords() {
        assertEquals(
                "cafe_for_two_please", Names.suggest("Café for two, please, sir", "x", List.of()));
        assertEquals("line", Names.suggest("...", "line", List.of()));
        assertEquals("hi_3", Names.suggest("Hi", "line", List.of("hi", "hi_2")));
        assertEquals("line", Names.suggest("你好", "line", List.of()));
    }
}
