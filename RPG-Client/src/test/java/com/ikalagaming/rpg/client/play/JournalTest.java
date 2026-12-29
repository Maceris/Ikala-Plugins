package com.ikalagaming.rpg.client.play;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.client.Floating;
import com.ikalagaming.rpg.client.Line;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;

import org.junit.jupiter.api.Test;

import java.util.List;

/** Tests what is kept of what was told and typed. */
class JournalTest {

    private final Journal journal = new Journal();

    private static Floating floating(String thing) {
        return new Floating(
                new ThingId("inn:house", thing),
                new Position("inn:house", Point.ZERO, 0, 0),
                "-1",
                Floating.PLAIN);
    }

    @Test
    void theOldestLinesGoFirst() {
        for (int i = 0; i < 1000; ++i) {
            journal.add(new Line("line " + i, Line.Kind.TOLD, List.of(), null));
        }
        assertEquals(1000, journal.getCount());
        assertTrue(journal.lines().size() < 1000);
        assertEquals("line 999", journal.lines().getLast().text());
    }

    @Test
    void whatFloatsKeepsClearAndGoesAway() {
        journal.show(floating("mug"));
        journal.show(floating("mug"));
        journal.show(floating("chair"));
        assertEquals(
                List.of(0, 1, 0),
                journal.drifting().stream().map(Journal.Drifting::getAbove).toList());
        journal.update(Journal.FLOAT_SECONDS / 2);
        assertEquals(0.5, journal.drifting().getFirst().part(), 1e-6);
        journal.update(Journal.FLOAT_SECONDS / 2);
        assertTrue(journal.drifting().isEmpty());
    }

    @Test
    void typedLinesComeBack() {
        assertEquals("", journal.recall(1));
        journal.typed("look");
        journal.typed("take the mug");
        journal.typed("take the mug");
        assertEquals("take the mug", journal.recall(1));
        assertEquals("look", journal.recall(1));
        assertEquals("look", journal.recall(1));
        assertEquals("take the mug", journal.recall(-1));
        assertEquals("", journal.recall(-1));
    }
}
