package com.ikalagaming.rpg.debug.dialogs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.dialog.editor.Choice;
import com.ikalagaming.dialog.editor.EffectKind;
import com.ikalagaming.dialog.editor.Problem;
import com.ikalagaming.dialog.editor.Project;
import com.ikalagaming.dialog.editor.Question;
import com.ikalagaming.dialog.editor.edit.Editor;
import com.ikalagaming.dialog.editor.edit.Entry;
import com.ikalagaming.dialog.editor.edit.Writing;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.talk.Consequence;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Changes the conversations of a pack the way the window does. */
class PackProjectTest {

    @TempDir Path folder;

    private TalkPack pack;
    private Editor<Formula, Consequence> editor;

    @BeforeEach
    void open() {
        pack = new TalkPack(folder);
        editor = pack.editor();
        assertEquals(List.of(), errors());
    }

    private List<Problem> errors() {
        return editor.getProject().problems().stream().filter(Problem::isError).toList();
    }

    private void change(Consumer<Writing> how) {
        final boolean isDone =
                editor.change(
                        "Test",
                        draft ->
                                how.accept(
                                        new Writing(
                                                editor.getProject(), draft, TalkPack.BAKER, "en")));
        assertTrue(isDone, () -> "" + editor.getRefusals());
    }

    private List<String> values(String what) {
        return editor.getProject().choices(what, TalkPack.BAKER).stream()
                .map(Choice::value)
                .toList();
    }

    @Test
    void knowsTheFiles() {
        final Project<Formula, Consequence> project = editor.getProject();
        assertEquals(List.of("town", "craft"), project.places());
        assertEquals(List.of("en"), project.languages());
        assertEquals(folder.resolve("town/dialogs/baker.yml"), project.logic(TalkPack.BAKER));
        assertEquals(
                folder.resolve("town/lang/en/dialogs/new.yml"), project.words("town:new", "en"));
        assertEquals("craft:x", project.within(TalkPack.BAKER, "craft:x"));
        assertEquals("x", project.within(TalkPack.BAKER, "town:x"));
    }

    @Test
    void listsWhatThereIs() {
        assertEquals(List.of("baker", "actor"), values(Project.ROLES));
        assertEquals(List.of("ann", "baker", "bo", "craft:person"), values(Project.PEOPLE));
        assertEquals(List.of("charm"), values(Project.CHECKS));
        assertEquals(List.of("likes_bread"), values(Things.MEMORIES));
        assertEquals(List.of("craft:bread"), values(Things.ITEMS));
        assertTrue(values(Things.QUEST_STATES).contains("bread!completed"));
        assertTrue(values(Project.FACTS).contains("manner:kind"));
        assertEquals(
                List.of(new Choice("knows", "You know what they like.")),
                editor.getProject().choices(Project.MESSAGES, TalkPack.BAKER));
        assertFalse(
                editor.getProject().choices(Project.PEOPLE, "town:").isEmpty(),
                "Before there is a conversation");
    }

    @Test
    void saysThingsInWords() {
        final Project<Formula, Consequence> project = editor.getProject();
        assertEquals(
                "quest \"bread\" isn't active or the player has \"bread\"",
                project.describe(
                        Formula.parse(
                                "not quest(bread!active) or carries(actor, craft:bread)", "town")));
        final var lines = project.dialogs().get(TalkPack.BAKER).lines();
        assertEquals(
                List.of("quest \"bread\": accepted", "the player remembers \"likes bread\""),
                lines.get("wants").effects().stream().map(project::describeEffect).toList());
        assertEquals(
                "baker thinks 25 better of the player",
                project.describeEffect(lines.get("charmed").effects().getFirst()));
    }

    /** Each question can be used as it is. */
    @Test
    void questionsMakeSense() {
        final List<Question> all = editor.getProject().questions(TalkPack.BAKER);
        assertTrue(all.size() > 10);
        for (Question one : all) {
            change(it -> it.field(Entry.reply("buy"), "if", one.text()));
        }
    }

    /** What each kind of effect writes is good, and is read as the same again. */
    @Test
    void effectsAreWrittenAndRead() {
        for (EffectKind kind : editor.getProject().effects()) {
            final List<String> values = new ArrayList<>();
            for (EffectKind.Part part : kind.fields()) {
                final List<String> all =
                        part.choices() == null ? List.of() : values(part.choices());
                values.add(
                        part.usual().isEmpty() && !all.isEmpty() ? all.getFirst() : part.usual());
            }
            assertEquals(values, kind.read().apply(kind.write().apply(values)), kind.label());
            if (List.of("Trade", "Fight", "Run a script").contains(kind.label())) {
                continue; // The pack has nothing for them
            }
            change(it -> it.field(Entry.line("sold"), "do", kind.write().apply(values)));
        }
        for (var line : editor.getProject().dialogs().get(TalkPack.BAKER).lines().entrySet()) {
            for (Object one :
                    com.ikalagaming.util.schema.Nested.oneOrMore(fields(line.getKey()).get("do"))) {
                assertEquals(
                        1,
                        editor.getProject().effects().stream()
                                .filter(kind -> kind.read().apply(asMap(one)) != null)
                                .count(),
                        () -> "" + one);
            }
        }
    }

    private java.util.Map<String, Object> fields(String line) {
        final List<java.util.Map<String, Object>> out = new ArrayList<>();
        change(it -> out.add(it.fields(Entry.line(line))));
        return out.getFirst();
    }

    private static java.util.Map<String, Object> asMap(Object given) {
        return com.ikalagaming.util.schema.Nested.fields(given);
    }

    /** Quests, memories and messages can be made without leaving the window. */
    @Test
    void makesWhatIsMissing() {
        change(
                it -> {
                    final String quest =
                            it.make(
                                    maker(Things.QUEST_STATES),
                                    List.of("flour", "Flour", "Asked.", "Look.", "Done."));
                    final String memory =
                            it.make(maker(Things.MEMORIES), List.of("was_rude", "party"));
                    assertEquals("flour!mentioned", quest);
                    it.field(
                            Entry.line("sold"),
                            "do",
                            List.of(
                                    Writing.map("set_quest", quest),
                                    Writing.map("remember", memory)));
                });
        assertTrue(values(Things.QUEST_STATES).contains("flour!accepted"));
        assertTrue(pack.read("town/quests/flour.yml").contains("giver: town:baker"));
        assertTrue(pack.read("town/lang/en/quests/flour.yml").contains("Done."));
        assertTrue(pack.read("town/memory.yml").contains("likes_bread"), "The old one stays");
        change(
                it -> {
                    final String message =
                            it.make(
                                    maker(Project.MESSAGES),
                                    List.of("too_late", "{Who} {is} late."));
                    it.field(
                            Entry.reply("show"),
                            "needs",
                            List.of(
                                    java.util.Map.of(
                                            "test", "remembers(party, was_rude)", "say", message)));
                });
        assertEquals(List.of(), errors());
        assertTrue(editor.undo());
        assertFalse(pack.read("town/lang/en/messages.yml").contains("too_late"));
    }

    private com.ikalagaming.dialog.editor.Maker maker(String what) {
        final var out = editor.getProject().maker(what);
        assertNotNull(out);
        return out;
    }

    /** A name that can't be one, or that is taken, writes nothing. */
    @Test
    void refusesBadNames() {
        for (String name : List.of("Likes Bread", "likes_bread")) {
            assertFalse(
                    editor.change(
                            "Test",
                            draft ->
                                    new Writing(editor.getProject(), draft, TalkPack.BAKER, "en")
                                            .make(maker(Things.MEMORIES), List.of(name, "party"))));
            assertFalse(editor.getRefusals().isEmpty());
        }
    }

    /** Problems are told with the conversation they are about. */
    @Test
    void tellsWhereProblemsAre() {
        pack.write("town/lang/en/dialogs/baker.yml", "{ hello: Bread, nobody: What }");
        editor.refresh();
        assertTrue(
                editor.getProject().problems().stream()
                        .anyMatch(one -> TalkPack.BAKER.equals(one.dialog())));
        pack.write("town/pack.yml", "id: town");
        editor.refresh();
        assertFalse(errors().isEmpty());
        assertTrue(
                editor.getProject().dialogs().containsKey(TalkPack.BAKER),
                "What was there is still shown");
    }
}
