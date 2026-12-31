package com.ikalagaming.rpg.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import lombok.NonNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SequencedMap;

/** Tests what it is called that people think of each other. */
class MannersTest {

    private static final Manners MANNERS =
            new Manners(
                    steps(),
                    List.of(
                            new Manners.Manner(
                                    "rude",
                                    Formula.parseAboutPeople("attitude(speaker, listener) < 0")),
                            new Manners.Manner("plain", null)));

    private static SequencedMap<String, Integer> steps() {
        final SequencedMap<String, Integer> out = new LinkedHashMap<>();
        out.put("cold", -100);
        out.put("plain", -19);
        out.put("warm", 20);
        return out;
    }

    /** Has the speaker think something of the listener, and nothing the other way round. */
    private static Scope thinking(int attitude) {
        return new Scope() {
            @Override
            public long number(Formula.@NonNull Name name, @NonNull Dice dice) {
                return 0;
            }

            @Override
            public boolean has(@NonNull String role, @NonNull String tag) {
                return false;
            }

            @Override
            public boolean is(@NonNull String role, @NonNull String state) {
                return false;
            }

            @Override
            public boolean carries(@NonNull String holder, @NonNull String thing) {
                return false;
            }

            @Override
            public boolean holds(@NonNull String holder, @NonNull String thing) {
                return false;
            }

            @Override
            public long attitude(@NonNull String who, @NonNull String whom) {
                return Manners.SPEAKER.equals(who) && Manners.LISTENER.equals(whom)
                        ? attitude * (long) Formula.ONE
                        : 0;
            }
        };
    }

    @ParameterizedTest
    @CsvSource({"-100, cold", "-20, cold", "-19, plain", "0, plain", "20, warm", "100, warm"})
    void wordsStartAtTheirNumber(int attitude, String word) {
        assertEquals(word, MANNERS.attitude(attitude));
        assertNull(Manners.NONE.attitude(attitude));
    }

    @Test
    void theFirstMannerThatFitsCounts() {
        assertEquals("rude", MANNERS.manner(thinking(-1)));
        assertEquals("plain", MANNERS.manner(thinking(0)));
        assertNull(Manners.NONE.manner(thinking(0)));
    }

    /** Only what is about people can ask what they think. */
    @Test
    void otherFormulasCantAsk() {
        final String text = "10 - 0.1 * attitude(speaker, listener)";
        assertEquals(
                13 * (long) Formula.ONE,
                Formula.parseAboutPeople(text).value(thinking(-30), Dice.MOST));
        assertEquals(
                List.of(new Formula.Question(Formula.Asked.ATTITUDE, "speaker", "listener", null)),
                List.copyOf(Formula.parseAboutPeople(text).questions()));
        assertThrows(IllegalArgumentException.class, () -> Formula.parse(text));
    }

    @Test
    void nobodyThinksMoreThanThereIs() {
        assertEquals(
                Map.of(-100, 100, 5, 5),
                Map.of(Manners.clamp(-300), Manners.clamp(101), 5, Manners.clamp(5)));
    }
}
