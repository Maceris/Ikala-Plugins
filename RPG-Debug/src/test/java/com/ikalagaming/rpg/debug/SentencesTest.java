package com.ikalagaming.rpg.debug;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.textcommand.Answer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

/** Tests for trying out sentences, without a window. */
class SentencesTest {

    @TempDir Path folder;

    private Sentences sentences;

    @BeforeEach
    void open() {
        sentences = SmallPack.in(folder);
        assertEquals(List.of(), sentences.getProblems());
    }

    /** The speaker starts in the middle of the first room, and nothing is said yet. */
    @Test
    void startsInTheRoom() {
        assertEquals(List.of("craft", SmallPack.ID), sentences.packIds());
        assertEquals(List.of(SmallPack.MAP), sentences.maps());
        final double away = sentences.getAt().distance(new Point(4000, 3000));
        assertTrue(away > 1000 && away < 2500, "Next to the table in the middle");
        assertNull(sentences.getExplanation());
    }

    /** A pack's name is enough to open its first map. */
    @Test
    void opensPacks() {
        sentences.open(SmallPack.ID);
        assertEquals(SmallPack.MAP, sentences.getMap());
    }

    /** What is wrong is told rather than thrown. */
    @Test
    void tellsWhatIsWrong() {
        sentences.type("take the mug");
        sentences.open("nowhere:room");
        assertFalse(sentences.getProblems().isEmpty());
        assertNull(sentences.getWorld());
        assertNull(sentences.getExplanation());
    }

    /** Where the speaker stands decides which is closest. */
    @Test
    void standingElsewhereChangesWhatIsClosest() {
        sentences.type("take the mug");
        assertEquals(List.of("mug"), marked(Highlight.Look.PATIENT));
        final int version = sentences.getVersion();
        sentences.standAt(new Point(7000, 4000));
        assertEquals(List.of("far_mug"), marked(Highlight.Look.PATIENT));
        assertTrue(sentences.getVersion() > version);
    }

    /** After doing something, "it" is what it was done to, and the speaker has what they took. */
    @Test
    void carriesOut() {
        sentences.type("take the mug");
        sentences.carryOut(sentences.getExplanation().answer());
        assertEquals(List.of("mug"), names(sentences.mentioned()));
        final ThingId mug = sentences.mentioned().getFirst();
        assertEquals(sentences.getWorld().self(), sentences.getWorld().view(mug).holder());
        sentences.type("kick it");
        assertEquals(List.of("mug"), marked(Highlight.Look.PATIENT));

        sentences.startOver();
        assertEquals(List.of(), sentences.mentioned());
        assertInstanceOf(Answer.Unclear.class, sentences.getExplanation().answer());
    }

    /** Pieces are all of what was typed, and know what they are for. */
    @Test
    void takesSentencesApart() {
        assertEquals(List.of("take|verb", " |rest", "the mug|patient"), pieces("take the mug"));
        assertEquals(List.of("take the |rest", "cup|wrong"), pieces("take the cup"));
        assertEquals("the|wrong", pieces("take the mug the").getLast().strip());
    }

    /** What else a name could mean is marked as well, with the reason. */
    @Test
    void marksAlternatives() {
        sentences.type("take the mug on the table");
        final List<Highlight> marks =
                Highlight.of(
                        sentences
                                .getExplanation()
                                .readings()
                                .getFirst()
                                .steps()
                                .getFirst()
                                .choices()
                                .getFirst());
        assertEquals(
                List.of("mug", "far_mug"), names(marks.stream().map(Highlight::thing).toList()));
        assertEquals(Highlight.Look.MISS, marks.getLast().look());
        assertEquals(DebugStrings.format("MISS_PLACE"), marks.getLast().text());
    }

    /** If part of a sentence is clear, that part is marked although nothing comes of it. */
    @Test
    void marksWhatIsClear() {
        sentences.type("kick the table then take it");
        final var reading = sentences.getExplanation().readings().getFirst();
        assertEquals(
                List.of("table"),
                names(Highlight.of(reading).stream().map(Highlight::thing).toList()));
    }

    private List<String> pieces(String text) {
        sentences.type(text);
        final var out = sentences.getExplanation();
        final var pieces =
                Segment.of(text, out, out.readings().isEmpty() ? null : out.readings().getFirst());
        assertEquals(text, pieces.stream().map(Segment::text).collect(Collectors.joining()));
        return pieces.stream().map(piece -> piece.text() + "|" + use(piece)).toList();
    }

    private static String use(Segment piece) {
        if (piece.color() == Segment.VERB) {
            return "verb";
        }
        if (piece.color() == Segment.WRONG) {
            return "wrong";
        }
        return piece.color() == Segment.REST ? "rest" : "patient";
    }

    private List<String> marked(Highlight.Look look) {
        return names(
                Highlight.of(sentences.getExplanation().answer()).stream()
                        .filter(mark -> mark.look() == look)
                        .map(Highlight::thing)
                        .toList());
    }

    private static List<String> names(List<ThingId> things) {
        return things.stream().map(ThingId::id).toList();
    }
}
