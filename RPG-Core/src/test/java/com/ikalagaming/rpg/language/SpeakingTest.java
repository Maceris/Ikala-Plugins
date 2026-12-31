package com.ikalagaming.rpg.language;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.TestPacks;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** Tests which words people have for what they say, from pools and in their own voice. */
class SpeakingTest {

    private static final ThingId ANN = new ThingId(TestPacks.ROOM, "ann");
    private static final ThingId COOK = new ThingId(TestPacks.ROOM, "cook");
    private static final ThingId GOOSE = new ThingId(TestPacks.ROOM, "goose");

    private static final String POOLS = "rules/lang/en/pools/talk.yml";
    private static final String VOICE = "inn/lang/en/voices/cook.yml";

    @TempDir private Path folder;

    private TestPacks files;

    @BeforeEach
    void setUp() {
        files =
                new TestPacks(folder)
                        .change(TestPacks.DIALOG_FILE, "hello: {", "hello: { pool: rules:greeting,")
                        .change(
                                TestPacks.DIALOG_WORDS_FILE,
                                "hello: \"I need a cup, {actor}.\"\n",
                                "")
                        .change(
                                TestPacks.DIALOG_FILE,
                                "do: { set_quest: cup!found }",
                                "use: topics, go: hello");
        files.write(
                POOLS,
                """
                greeting:
                  note: Someone is spoken to.
                  lines:
                    - Hello.
                    - Good day.
                    - { when: [again, first], text: "Hello again." }
                    - { when: later, text: "What else?" }
                    - { when: manner:rude, text: "You." }
                    - { when: [manner:rude, later], text: "Is that all?" }
                weather: { note: It is spoken of., pick: The weather, lines: [It rains.] }
                """);
        files.write("rules/topics.yml", "weather: {}");
        files.write(
                "rules/manners.yml",
                "manners: [{ manner: rude, if: \"attitude(speaker, listener) < 0\" }]");
    }

    private Narration narration() {
        try {
            final LoadedPacks packs = files.load(TestPacks.INN);
            final Problems problems = new Problems();
            final PackLanguage language = PackLanguage.read(packs, "en", problems).orElseThrow();
            assertEquals(List.of(), problems.all());
            return new Narration(packs, List.of(language));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static Known known(String cook) {
        return Known.of(
                List.of(view(ANN, "rules:person"), view(COOK, cook), view(GOOSE, "rules:goose")),
                List.of(ANN));
    }

    private static ThingView view(ThingId id, String kind) {
        return new ThingView(
                id,
                kind,
                new Position(TestPacks.ROOM, Point.ZERO, 0, 0),
                null,
                null,
                List.of(),
                ThingView.IN_SIGHT,
                true);
    }

    private static ToClient.Said said(String name, int roll, String... facts) {
        return new ToClient.Said(
                ANN,
                COOK,
                "inn:cook",
                name,
                1,
                List.of(new ToClient.Part("actor", ANN), new ToClient.Part("cook", COOK)),
                List.of(facts),
                roll);
    }

    /** Everything someone could say, by having them say it often. */
    private static Set<String> all(Narration narration, String name, String... facts) {
        final Set<String> out = new TreeSet<>();
        for (int i = 0; i < 20; ++i) {
            narration
                    .speak(said(name, i, facts), known("inn:cook"))
                    .forEach(one -> out.add(one.who().id() + ": " + one.text()));
        }
        return out;
    }

    /** What is written for coming back or for being rude is never mixed with the rest. */
    @Test
    void factsDecideWhichWordsAreRight() {
        final Narration narration = narration();
        assertEquals(Set.of("cook: Hello.", "cook: Good day."), all(narration, "hello", "first"));
        assertEquals(Set.of("cook: Hello again."), all(narration, "hello", "first", "again"));
        assertEquals(Set.of("cook: What else?"), all(narration, "hello", "later", "again"));
        assertEquals(Set.of("cook: You."), all(narration, "hello", "first", "manner:rude"));
        assertEquals(Set.of("cook: Is that all?"), all(narration, "hello", "later", "manner:rude"));
    }

    @Test
    void aVoiceTakesThePlaceOfAPoolOrAddsToIt() {
        files.write(VOICE, "greeting: { note: The cook., lines: [\"Soup?\"] }");
        assertEquals(Set.of("cook: Soup?"), all(narration(), "hello", "first"));
        files.write(VOICE, "greeting: { add: true, note: The cook., lines: [\"Soup?\"] }");
        assertEquals(
                Set.of("cook: Soup?", "cook: Hello.", "cook: Good day."),
                all(narration(), "hello", "first"));
    }

    /** Someone who builds on a person speaks like them until they have words of their own. */
    @Test
    void voicesAreHandedDown() {
        files.write("inn/people/maid.yml", "parent: inn:cook");
        files.write(VOICE, "greeting: { note: The cook., lines: [\"Soup?\"] }");
        assertEquals("Soup?", greeting(narration(), "inn:maid"));
        files.write(
                "inn/lang/en/voices/maid.yml", "greeting: { note: The maid., lines: [\"Yes?\"] }");
        assertEquals("Yes?", greeting(narration(), "inn:maid"));
    }

    private static String greeting(Narration narration, String kind) {
        return narration.speak(said("hello", 0, "first"), known(kind)).getFirst().text();
    }

    /** What a dialog says itself counts more than any pool. */
    @Test
    void ownWordsGoFirst() {
        files.write(VOICE, "greeting: { note: The cook., lines: [\"Soup?\"] }");
        files.change(TestPacks.DIALOG_WORDS_FILE, "thanks:", "hello: Go away.\nthanks:");
        assertEquals(Set.of("cook: Go away."), all(narration(), "hello", "first"));
    }

    /** What two people have the same words for isn't said by both in a row. */
    @Test
    void wordsAreSharedOut() {
        final Narration narration = narration();
        final List<String> out = new ArrayList<>();
        for (int i = 0; i < 6; ++i) {
            out.add(greeting(narration, i % 2 == 0 ? "inn:cook" : "rules:person"));
        }
        for (int i = 1; i < out.size(); i += 2) {
            assertEquals(Set.of("Hello.", "Good day."), Set.of(out.get(i - 1), out.get(i)));
        }
    }

    /** The one who is asked answers, although it is a reply. */
    @Test
    void topicsAreAnsweredInTheirVoice() {
        assertEquals("The weather", narration().pick("inn:cook", "look/rules:weather"));
        assertEquals(Set.of("cook: It rains."), all(narration(), "look/rules:weather"));
        files.write(VOICE, "weather: { note: The cook., lines: [The oven is warm.] }");
        assertEquals("The weather", narration().pick("inn:cook", "look/rules:weather"));
        assertEquals(Set.of("cook: The oven is warm."), all(narration(), "look/rules:weather"));
    }

    @Test
    void remarksAreSaidByWhoeverIsInThem() {
        files.write(
                "inn/barks/room.yml",
                """
                loud:
                  on: { sees: mood!angry }
                  by: { is: cook }
                """);
        files.write(
                "inn/lang/en/barks/room.yml",
                """
                loud:
                  note: The cook sees something that is angry.
                  lines: [{ script: [{ speaker: "Quiet, {patient}!" }, { patient: Honk. }] }]
                """);
        final List<Narration.Speech> out =
                narration()
                        .remark(
                                new ToClient.Barked(
                                        "inn:room/loud",
                                        List.of(
                                                new ToClient.Part("speaker", COOK),
                                                new ToClient.Part("patient", GOOSE)),
                                        List.of(),
                                        0),
                                known("inn:cook"));
        assertEquals(List.of(COOK, GOOSE), out.stream().map(Narration.Speech::who).toList());
        assertEquals("Honk.", out.getLast().text());
    }
}
