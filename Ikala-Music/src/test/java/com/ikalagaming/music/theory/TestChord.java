package com.ikalagaming.music.theory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

/** Tests chords that borrow notes. */
class TestChord {
    private static final Scale MINOR = Scale.named("minor");

    private static List<Double> pitches(Chord chord) {
        final Scale scale = chord.over(MINOR);
        return IntStream.of(chord.degrees(scale))
                .mapToObj(degree -> scale.pitch(0, degree))
                .toList();
    }

    /** The fifth chord in minor gets the raised note that leads home. */
    @Test
    void borrowsTheLeadingNote() {
        assertEquals(List.of(7.0, 11.0, 14.0, 17.0), pitches(new Chord(4, 4, true)));
        assertEquals("V7", new Chord(4, 4, true).describe(MINOR));
    }

    /** Chords that don't borrow leave the scale alone. */
    @Test
    void leavesTheScaleAlone() {
        assertSame(MINOR, new Chord(4, 4).over(MINOR));
        assertEquals(List.of(7.0, 10.0, 14.0, 17.0), pitches(new Chord(4, 4)));
    }
}
