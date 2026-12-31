package com.ikalagaming.rpg.language;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.TestPacks;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.rules.Fact;
import com.ikalagaming.rpg.rules.Info;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.textcommand.Answer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SequencedMap;
import java.util.Set;

/** Tests putting what happens and what there is into words. */
class NarrationTest {

    private static final Position HERE = new Position(TestPacks.ROOM, Point.ZERO, 0, 0);
    private static final ThingId COOK = new ThingId(TestPacks.ROOM, "cook");
    private static final ThingId GOOSE = new ThingId(TestPacks.ROOM, "goose");
    private static final ThingId MUG = new ThingId(TestPacks.ROOM, "mug");
    private static final ThingId TABLE = new ThingId(TestPacks.ROOM, "table");

    private static final String MISSED = "rules:missed";
    private static final String MESSAGES = "rules/lang/en/messages.yml";

    @TempDir private Path folder;

    private TestPacks files;

    @BeforeEach
    void setUp() {
        files = new TestPacks(folder);
    }

    private LoadedPacks load() {
        try {
            return files.load(TestPacks.INN);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** A narrator that speaks these languages. */
    private Narration narration(String... codes) {
        final LoadedPacks packs = load();
        final List<PackLanguage> languages = new ArrayList<>();
        for (String code : codes) {
            final Problems problems = new Problems();
            languages.add(PackLanguage.read(packs, code, problems).orElseThrow());
            assertEquals(List.of(), problems.all());
        }
        return new Narration(packs, languages);
    }

    /** Money is told in the pack's coins, the biggest first, and things by their kinds. */
    @Test
    void moneyAndGoodsAreCounted() {
        files.write(
                TestPacks.GAME_FILE,
                MessageIds.PURSE
                        + ": \"{money}\"\n"
                        + MessageIds.TRADE_GOT
                        + ": \"{Who} got {a_things}.\"");
        final Narration narration = narration("en");
        for (Map.Entry<Integer, String> one :
                Map.of(30, "2 dozen and 6 bits", 24, "2 dozen", 5, "5 bits", 0, "0 bits")
                        .entrySet()) {
            assertEquals(
                    one.getValue(),
                    narration.say(
                            MessageIds.PURSE,
                            known(),
                            Map.of(MessageIds.MONEY, new Narration.Money(one.getKey()))));
        }
        final SequencedMap<String, Integer> kinds = new LinkedHashMap<>();
        kinds.put("rules:mug", 1);
        kinds.put("rules:goose", 2);
        final ToClient.Value goods = MessageIds.goods(kinds);
        assertEquals(kinds, MessageIds.goods(goods.value()));
        assertEquals(
                "The cook got a mug and 2 geese.",
                narration.tell(
                        new ToClient.Told(
                                MessageIds.TRADE_GOT,
                                List.of(new ToClient.Value(MessageIds.WHO, COOK.toString()), goods),
                                0),
                        known(view(COOK, "inn:cook"))));
    }

    private static ThingView view(ThingId id, String kind, String... states) {
        return new ThingView(
                id,
                kind,
                HERE,
                null,
                null,
                List.of(states).stream().map(State::parse).map(Optional::orElseThrow).toList(),
                ThingView.IN_SIGHT,
                true);
    }

    private static ThingView on(ThingView view, Relation relation, ThingId holder) {
        return new ThingView(
                view.id(),
                view.blueprint(),
                view.at(),
                relation,
                holder,
                view.states(),
                view.lostAt(),
                view.undisturbed());
    }

    private static Known known(ThingView... views) {
        return Known.of(List.of(views), Set.of());
    }

    private static ToClient.Told told(String message, int roll, Object... values) {
        final List<ToClient.Value> all = new ArrayList<>();
        for (int i = 0; i < values.length; i += 2) {
            all.add(new ToClient.Value((String) values[i], values[i + 1].toString()));
        }
        return new ToClient.Told(message, all, roll);
    }

    /** The one character a player has is "you", and any of several is called by name. */
    @Test
    void messagesAreAboutYouOrThem() {
        files.change("inn/lang/en/names.yml", "name: cook }", "name: cook, proper_name: Ada }");
        final Narration narration = narration("en");
        final ThingView cook = view(COOK, "inn:cook");
        final ThingView goose = view(GOOSE, "rules:goose");
        final ToClient.Told missed = told(MISSED, 0, "who", COOK);
        assertEquals("The cook misses.", narration.tell(missed, known(cook, goose)));
        assertEquals("You miss.", narration.tell(missed, Known.of(List.of(cook), Set.of(COOK))));
        assertEquals(
                "Ada misses.",
                narration.tell(missed, Known.of(List.of(cook, goose), Set.of(COOK, GOOSE))));
        assertEquals(
                "Ada misses.",
                narration.tell(missed, known(cook, goose).introducedTo(List.of(COOK))));
    }

    /**
     * A proper name is of the same gender as the usual one, and what is wrong with a name is told
     * once, however many kinds of things are called by it.
     */
    @Test
    void properNamesKeepWhatTheyAre() {
        files.change(TestPacks.LANGUAGE_FILE, "{ plural: text,", "{ gender: text, plural: text,")
                .change(TestPacks.LANGUAGE_FILE, "{ one: {},", "{ \"{gender}.one\": {},")
                .change(
                        "inn/lang/en/names.yml",
                        "name: cook }",
                        "name: cook, gender: f, proper_name: Ada }");
        final Problems problems = new Problems();
        PackLanguage.read(load(), "en", problems).orElseThrow();
        final List<String> told = problems.all().stream().map(Object::toString).toList();
        assertFalse(told.isEmpty(), "The other names have no gender");
        assertTrue(told.stream().noneMatch(problem -> problem.contains("cook")), told::toString);
        assertEquals(new HashSet<>(told).size(), told.size(), told::toString);
    }

    /** What a player doesn't know of isn't named to them. */
    @Test
    void unknownThingsAreOnlySomething() {
        assertEquals(
                "Something misses.", narration("en").tell(told(MISSED, 0, "who", GOOSE), known()));
    }

    /** Doing something to oneself has lines of its own. */
    @Test
    void selfIsKnown() {
        files.write(
                MESSAGES,
                """
                missed:
                  - "{Who} {kicks} {the_thing}."
                  - { when: ["thing:self"], text: "{Who} {kicks} {self_thing}." }
                refused: No.
                """);
        final Narration narration = narration("en");
        final Known known =
                Known.of(List.of(view(COOK, "inn:cook"), view(GOOSE, "rules:goose")), Set.of(COOK));
        assertEquals(
                "You kick the goose.",
                narration.tell(told(MISSED, 0, "who", COOK, "thing", GOOSE), known));
        assertEquals(
                "You kick yourself.",
                narration.tell(told(MISSED, 0, "who", COOK, "thing", COOK), known));
        assertEquals(
                "The goose kicks itself.",
                narration.tell(told(MISSED, 0, "who", GOOSE, "thing", GOOSE), known));
    }

    /** All ways to say something are used before one comes again. */
    @Test
    void messagesRepeatAsLittleAsTheyCan() {
        files.write(MESSAGES, "{ missed: [One., Two., Three.], refused: No. }");
        final Narration narration = narration("en");
        final Set<String> heard = new HashSet<>();
        for (int i = 0; i < 3; ++i) {
            heard.add(narration.tell(told(MISSED, 5), known()));
        }
        assertEquals(Set.of("One.", "Two.", "Three."), heard);
    }

    /** A message nobody wrote shows as its ID, and never as nothing. */
    @Test
    void missingMessagesShowTheirId() {
        assertEquals("rules:lost", narration("en").tell(told("rules:lost", 0), known()));
    }

    /** What is seen of a thing is told by its line, or by a remark after it. */
    @Test
    void statesAreTold() {
        final Narration narration = narration("en");
        assertEquals(
                "A wooden mug. It is on fire.",
                narration.look(MUG, known(view(MUG, "rules:mug", "fire!burning")), List.of()));
        assertEquals(
                "A wooden mug. It has burnt out.",
                narration.look(MUG, known(view(MUG, "rules:mug", "fire!burnt_out")), List.of()));
        assertEquals(
                "Just a table. It is on fire.",
                narration.look(
                        TABLE, known(view(TABLE, "rules:table", "fire!burning")), List.of()));
    }

    /** A line about what is new wins, and leaves nothing for remarks. */
    @Test
    void changesAreNoticed() {
        final Narration narration = narration("en");
        final ThingView goose = view(GOOSE, "rules:goose", "mood!angry");
        final ThingView mug = on(view(MUG, "rules:mug"), Relation.WORN_BY, GOOSE);
        assertEquals("A goose. It is angry.", narration.look(GOOSE, known(goose), List.of()));
        assertEquals(
                "A goose with a mug, and views on it.",
                narration.look(GOOSE, known(goose, mug), List.of()));
        assertEquals("A goose. It is angry.", narration.look(GOOSE, known(goose, mug), List.of()));
    }

    /** Facts from outside work like states do. */
    @Test
    void otherFactsCanBeGiven() {
        files.write(
                "rules/lang/en/remarks.yml",
                "{ smelly: { rank: 5, lines: [\"{It} {smells}.\"] },"
                        + " mood!angry: { lines: [\"{It} {is} angry.\"] } }");
        assertEquals(
                "A goose. It smells. It is angry.",
                narration("en")
                        .look(
                                GOOSE,
                                known(view(GOOSE, "rules:goose", "mood!angry")),
                                List.of("smelly")));
    }

    /** Nobody is told of a thing they don't know. */
    @Test
    void unknownThingsCannotBeLookedAt() {
        final Narration narration = narration("en");
        final Known nothing = known();
        final List<String> none = List.of();
        assertThrows(IllegalArgumentException.class, () -> narration.look(GOOSE, nothing, none));
        assertThrows(IllegalArgumentException.class, () -> narration.card(GOOSE, nothing, none));
    }

    /** Maps have texts too, and those without are only named. */
    @Test
    void mapsAreDescribed() {
        final Narration narration = narration("en");
        assertEquals("A room.", narration.arrive(TestPacks.ROOM, known(), List.of()));
        files.write(TestPacks.DESCRIPTIONS_FILE, "");
        assertEquals("Just the inn.", narration("en").arrive(TestPacks.ROOM, known(), List.of()));
    }

    /** Coming back can be told shorter, but looking around is always told in full. */
    @Test
    void lookingAroundIsTheWholeText() {
        files.change(
                TestPacks.DESCRIPTIONS_FILE,
                "description: A room.",
                "description: [A room., { when: [again], text: That room. }]");
        final Narration narration = narration("en");
        assertEquals("A room.", narration.arrive(TestPacks.ROOM, known(), List.of()));
        assertEquals("That room.", narration.arrive(TestPacks.ROOM, known(), List.of()));
        assertEquals("A room.", narration.lookAround(TestPacks.ROOM, known(), List.of()));
    }

    /** What else is there is listed, without the scenery, and what is in or on someone. */
    @Test
    void otherThingsAreListed() {
        files.change(TestPacks.INFO_FILE, "texts:", "listed: not has(self, supporter)\ntexts:");
        final ThingView mug = view(MUG, "rules:mug");
        final ThingView small = view(new ThingId(TestPacks.ROOM, "small_mug"), "rules:mug");
        final Known known =
                Known.of(
                        List.of(
                                view(COOK, "inn:cook"),
                                view(GOOSE, "rules:goose"),
                                view(TABLE, "rules:table"),
                                on(mug, Relation.ON, TABLE),
                                on(small, Relation.IN, MUG),
                                view(new ThingId(TestPacks.ROOM, "front"), "rules:door").lost(5)),
                        Set.of(COOK));
        assertEquals(
                "A room. Also a goose and a mug.",
                narration("en").arrive(TestPacks.ROOM, known, List.of()));
    }

    /** A thing nobody moved can have a text in that of its room. Then it isn't listed. */
    @Test
    void untouchedThingsHaveTheirOwnText() {
        files.change(
                TestPacks.DESCRIPTIONS_FILE,
                "maps:",
                "on_maps: { room: { mug: { initial: [{ when: [fire!burning], text: A mug burns"
                        + " here. }] } } }\nmaps:");
        final Narration narration = narration("en");
        final ThingView mug = view(MUG, "rules:mug", "fire!burning");
        assertEquals(
                "A room. A mug burns here.",
                narration.arrive(TestPacks.ROOM, known(mug), List.of()));
        // Without a line for how it is now
        assertEquals(
                "A room. Also a mug.",
                narration.arrive(TestPacks.ROOM, known(view(MUG, "rules:mug")), List.of()));
        final ThingView moved =
                new ThingView(
                        MUG,
                        mug.blueprint(),
                        HERE,
                        null,
                        null,
                        mug.states(),
                        ThingView.IN_SIGHT,
                        false);
        assertEquals(
                "A room. Also a mug.", narration.arrive(TestPacks.ROOM, known(moved), List.of()));
    }

    /** A pack has its own names and messages for what is in the packs it needs. */
    @Test
    void themesHaveTheirOwnWords() {
        files.withTheme();
        final Narration narration = narration("en");
        assertEquals("Tin cup", narration.card("rules:mug").title());
        assertEquals("Stone table", narration.card("rules:stone_table").title());
        assertEquals(
                "The goose misses, partner.",
                narration.tell(told(MISSED, 0, "who", GOOSE), known(view(GOOSE, "rules:goose"))));
        assertEquals("No.", narration.tell(told("rules:refused", 0), known()));
    }

    /** A pack's own thing isn't mixed up with one of the same name in a pack it needs. */
    @Test
    void ownThingsComeFirst() {
        files.withTheme()
                .write("inn/blueprints/mug.yml", "{ parent: rules:mug }")
                .change("inn/lang/en/names.yml", "things: {", "things: { mug: { name: stein },");
        final Narration narration = narration("en");
        assertEquals("Stein", narration.card("inn:mug").title());
        assertEquals("Tin cup", narration.card("rules:mug").title());
    }

    /** Each kind of text can be had by itself, with the thing's state only where it belongs. */
    @Test
    void textsCanBeHadByKind() {
        final Narration narration = narration("en");
        final Known known =
                known(view(MUG, "rules:mug", "fire!burning"), view(TABLE, "rules:table"));
        assertEquals(
                Optional.of("A wooden mug. It is on fire."),
                narration.text(MUG, "description", known, List.of()));
        assertEquals(
                Optional.of("The handle is getting warm."),
                narration.text(MUG, "smell", known, List.of()));
        assertEquals(
                Optional.of("Not for soup."), narration.text(MUG, "flavor_text", known, List.of()));
        assertEquals(Optional.empty(), narration.text(TABLE, "flavor_text", known, List.of()));
    }

    /** A card has the facts and the texts, and tells each state once. */
    @Test
    void cardsHaveEverything() {
        final Narration narration = narration("en");
        final ItemCard card =
                narration.card(MUG, known(view(MUG, "rules:mug", "fire!burnt_out")), List.of());
        assertEquals("Mug", card.title());
        assertEquals("rules:mug", card.blueprint());
        assertNull(card.picture());
        assertEquals(
                List.of(
                        new ItemCard.Text(
                                "description", Info.Style.PLAIN, "A wooden mug. It has burnt out."),
                        new ItemCard.Text("smell", Info.Style.PLAIN, "It has been dropped before."),
                        new ItemCard.Text("flavor_text", Info.Style.FLAVOR, "Not for soup.")),
                card.texts());
        final ItemCard.Entry grit = card.at(Info.Place.FOOTER).getFirst();
        assertEquals("Grit", grit.name());
        assertEquals("2 bits", grit.text());
        assertEquals(List.of(new Fact.Count("bit", 2)), grit.fact().amounts().get("grit").units());
        // Asking for it again gives the same, so that a card on screen doesn't flicker
        assertEquals(
                card,
                narration.card(MUG, known(view(MUG, "rules:mug", "fire!burnt_out")), List.of()));
    }

    /** Dice are shown with what they can come to, and tags have a line each. */
    @Test
    void numbersCanBeDice() {
        files.change(
                        TestPacks.INFO_FILE,
                        "facts:",
                        "facts:\n  bite: { place: main, numbers: { bite: bite } }")
                .change("rules/stats.yml", "toughness: 1", "toughness: 1\nbite: 0")
                .change(
                        TestPacks.INFO_WORDS_FILE,
                        "facts: {",
                        "facts: { bite: \"{bite_least} to {bite_most}, {bite}\", ")
                .write(
                        "rules/blueprints/mug.yml",
                        "{ tags: [container, fancy], material: wood, round: 0.05, height: 0.1,"
                                + " properties: { bite: 2d6 + 1 } }");
        final ItemCard card = narration("en").card("rules:mug");
        assertEquals("3 to 13, 2d6 + 1", card.at(Info.Place.MAIN).getFirst().text());
        assertEquals("Fancy", card.at(Info.Place.SUBTITLE).getFirst().text());
        final Fact.Amount bite = card.at(Info.Place.MAIN).getFirst().fact().amounts().get("bite");
        assertEquals(3000, bite.least());
        assertEquals(13_000, bite.most());
        assertEquals("0 to 0, 0", narration("en").card("rules:goose").entries().getFirst().text());
    }

    /**
     * A picture can come from any pack that may change the thing, and goes for what builds on it.
     */
    @Test
    void picturesAreFound() throws IOException {
        final Path picture = folder.resolve("rules/pictures/things/table.png");
        Files.createDirectories(picture.getParent());
        Files.write(picture, new byte[0]);
        assertEquals(picture, narration("en").card("rules:stone_table").picture());
    }

    /** Trying out words doesn't tell what there is elsewhere. */
    @Test
    void unknownWordsAndThingsReadAlike() {
        final Narration narration = narration("en");
        final Optional<String> word = narration.answer(new Answer.Unknown<>("goose"));
        final Optional<String> thing =
                narration.answer(
                        new Answer.Unclear<>(
                                Answer.Reason.NOTHING_CALLED,
                                "rules:kick",
                                "patient",
                                "goose",
                                List.of()));
        assertEquals(Optional.of("No goose here."), word);
        assertEquals(word, thing);
        assertTrue(narration.answer(new Answer.Senseless<>()).isPresent());
    }

    /** What a language lacks comes from the next one. */
    @Test
    void otherLanguagesFillGaps() {
        files.write(
                        "rules/lang/de/language.yml",
                        TestPacks.LANGUAGE
                                .replace("a {name}", "ein {name}")
                                .replace("the {name}", "der {name}"))
                .write("rules/lang/de/verbs.yml", "{ kick: [treten], grab: [greifen] }")
                .write(
                        "rules/lang/de/names.yml",
                        "things: { mug: { name: Becher }, goose: { name: Gans } }")
                .write(MESSAGES.replace("/en/", "/de/"), "missed: \"{Who} trifft nicht.\"");
        files.write(TestPacks.GAME_FILE.replace("/en/", "/de/"), "card.title: \"{Name_thing}\"");
        final Narration narration = narration("de", "en");
        final Known known = known(view(GOOSE, "rules:goose"), view(MUG, "rules:mug"));
        assertEquals(
                "Der Gans trifft nicht.", narration.tell(told(MISSED, 0, "who", GOOSE), known));
        assertEquals("No.", narration.tell(told("rules:refused", 0), known));
        assertEquals("A wooden mug.", narration.look(MUG, known, List.of()));
        assertEquals("Becher", narration.card(MUG, known, List.of()).title());
    }

    /** Ways to say something don't come in a pattern as time goes by. */
    @Test
    void rollsComeFromTheTime() {
        final ToClient.Told one = ToClient.Told.at(MISSED, List.of(), 1);
        assertEquals(one, ToClient.Told.at(MISSED, List.of(), 1));
        assertNotEquals(one, ToClient.Told.at(MISSED, List.of(), 2));
        assertTrue(one.roll() >= 0);
    }

    /** Options that read the same are told apart by how far away they are. */
    @Test
    void questionsListWhatItCouldBe() {
        final Narration narration = narration("en");
        final ThingView far =
                new ThingView(
                        GOOSE,
                        "rules:goose",
                        new Position(
                                HERE.map(), new Point(HERE.at().x() + 2500, HERE.at().y()), 0, 0),
                        null,
                        null,
                        List.of(),
                        ThingView.IN_SIGHT,
                        true);
        final ThingId second = new ThingId(HERE.map(), "second");
        final Known known =
                Known.of(
                        List.of(view(COOK, "inn:cook"), far, view(second, "rules:goose")),
                        Set.of(COOK));
        final Narration.Question question =
                narration
                        .ask(
                                new Answer.Unclear<>(
                                        Answer.Reason.WHICH,
                                        "rules:kick",
                                        "patient",
                                        "goose",
                                        List.of(GOOSE, second)),
                                known,
                                COOK)
                        .orElseThrow();
        assertEquals(2, question.options().size());
        assertNotEquals(question.options().getFirst(), question.options().getLast());
        assertTrue(question.options().getFirst().contains("2.5"), question::toString);
    }
}
