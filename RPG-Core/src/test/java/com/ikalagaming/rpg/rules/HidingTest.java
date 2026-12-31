package com.ikalagaming.rpg.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.map.Point;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Tests what is in front of someone. */
class HidingTest {

    private static final Point HERE = new Point(1000, 2000);

    private static final Hiding HIDING =
            new Hiding(
                    new State("mood", "sly"),
                    new State("mood", "plain"),
                    "rules:hide",
                    "rules:stop",
                    "rules:luck",
                    "good",
                    5000,
                    120_000);

    /** Turning is clockwise from above, and starts out looking down the map. */
    @ParameterizedTest
    @CsvSource({
        "0, 1000, 0",
        "-1000, 1000, 45000",
        "-1000, 0, 90000",
        "0, -1000, 180000",
        "1000, 0, 270000",
        "1000, 1000, 315000"
    })
    void turnsMatchHowThingsAreTurned(int x, int y, int turn) {
        final Point there = new Point(HERE.x() + x, HERE.y() + y);
        assertEquals(turn, HERE.turnTo(there));
        final Point step = new Point(0, (int) Math.rint(HERE.distance(there))).turned(turn);
        assertTrue(HERE.plus(step).distance(there) < 2, () -> step + " isn't " + x + ", " + y);
    }

    @ParameterizedTest
    @CsvSource({
        "0, 0, 4000, true",
        "0, 0, 5000, true",
        "0, 0, 5001, false",
        "0, 0, -100, false",
        "0, 3000, 1800, true",
        "0, 3000, 1700, false",
        "0, -3000, 1800, true",
        "0, -3000, 1700, false",
        "350000, 0, 3000, true",
        "350000, 3000, 1500, true",
        "350000, -3000, 1800, false",
        "180000, 0, -3000, true",
        "180000, 0, 3000, false"
    })
    void onlyWhatIsInFrontCounts(int turn, int x, int y, boolean isInFront) {
        assertEquals(
                isInFront, HIDING.isInFront(HERE, turn, new Point(HERE.x() + x, HERE.y() + y)));
    }

    @Test
    void someoneRightThereIsInFront() {
        assertTrue(HIDING.isInFront(HERE, 90_000, HERE));
        assertFalse(HIDING.isInFront(HERE, 90_000, new Point(HERE.x() + 1, HERE.y())));
    }
}
