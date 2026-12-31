package com.ikalagaming.rpg.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import lombok.NonNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

/** Tests reading and working out formulas. */
class FormulaTest {

    /** What only conversations can ask is understood there, and nowhere else. */
    @Test
    void conversationsAskMore() {
        final String text =
                "quest(ring!accepted) and remembers(party, inn:secret) and carries(actor, inn:mug)";
        final Formula formula = Formula.parse(text, "road");
        assertEquals(
                List.of(
                        new Formula.Question(Formula.Asked.QUEST, null, "road:ring", "accepted"),
                        new Formula.Question(Formula.Asked.REMEMBERS, "party", "inn:secret", null),
                        new Formula.Question(Formula.Asked.CARRIES_KIND, "actor", "inn:mug", null)),
                formula.questions());
        assertThrows(IllegalArgumentException.class, () -> Formula.parse(text));
        final String money = "can_pay(actor, 2 * 3)";
        assertThrows(IllegalArgumentException.class, () -> Formula.parse(money));
        assertTrue(Formula.parse(money, "inn").value(purse(6000), Dice.MOST) > 0);
        assertEquals(0, Formula.parse(money, "inn").value(purse(5999), Dice.MOST));
        assertNotEquals(
                Formula.parse("quest(ring!accepted)", "inn"),
                Formula.parse("quest(ring!accepted)", "road"));
        assertEquals(
                List.of(new Formula.CarryUse("actor", "patient")),
                Formula.parse("carries(actor, patient)", "road").carries());
        for (String bad :
                List.of("quest(ring)", "quest()", "remembers(party)", "remembers(party, 2)")) {
            assertThrows(
                    IllegalArgumentException.class, () -> Formula.parse(bad, "road"), () -> bad);
        }
    }

    /** Someone with so much money, in thousandths. */
    private static Scope purse(long has) {
        return new Scope() {
            @Override
            public long number(@NonNull Formula.Name name, @NonNull Dice dice) {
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
            public boolean holds(@NonNull String holder, @NonNull String role) {
                return false;
            }

            @Override
            public boolean carries(@NonNull String holder, @NonNull String role) {
                return false;
            }

            @Override
            public boolean canPay(@NonNull String who, long amount) {
                return "actor".equals(who) && amount <= has;
            }
        };
    }

    /** Everything is 2.5 and only flammable. */
    private static final Scope SCOPE =
            new Scope() {
                @Override
                public long number(@NonNull Formula.Name name, @NonNull Dice dice) {
                    return 2500;
                }

                @Override
                public boolean has(@NonNull String role, @NonNull String tag) {
                    return "flammable".equals(tag);
                }

                @Override
                public boolean is(@NonNull String role, @NonNull String state) {
                    return "fire!burning".equals(state);
                }

                @Override
                public boolean holds(@NonNull String holder, @NonNull String role) {
                    return "actor".equals(holder) && "instrument".equals(role);
                }

                @Override
                public boolean carries(@NonNull String holder, @NonNull String role) {
                    return "actor".equals(holder);
                }
            };

    /**
     * Formulas give what they should, in thousandths.
     *
     * @param text The formula.
     * @param expected The result.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "1 + 2 * 3 | 7000",
                "(1 + 2) * 3 | 9000",
                "10 - 2 - 3 | 5000",
                "-2 * -0.5 | 1000",
                "ceil(1.8 / 0.6) | 3000",
                "ceil(1.85 / 0.6) | 4000",
                "floor(-0.5) | -1000",
                "7 / 0 | 0",
                "min(3, 1, 2) + max(4, 5) | 6000",
                "patient.hp * 2 | 5000",
                "patient.hp >= 2.5 and not (1 == 2) | 1000",
                "0 or 1 > 2 | 0",
                "if(has(patient, flammable), 3, 4) | 3000",
                "if(has(patient, wet), 3, 4) | 4000",
                "2d6 + 1 | 13000",
                "is(patient, fire!burning) | 1000",
                "is(patient, fire!unlit) | 0",
                "holds(actor, instrument) | 1000",
                "holds(actor, patient) | 0",
                "not carries(actor, patient) | 0",
                "carries(patient, actor) | 0",
                "2.5!=patient.hp | 0",
                "999999 * 999999 | 1000000000",
            })
    void formulasGiveNumbers(String text, long expected) {
        assertEquals(expected, Formula.parse(text).value(SCOPE, Dice.MOST));
    }

    /**
     * Nonsense is noticed when it is read.
     *
     * @param text What isn't a formula.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "1 +",
                "+ 1",
                "(1",
                "1)",
                "1 2",
                "a..b",
                "$",
                "0d6",
                "1d0",
                "101d6",
                "1d20x",
                "sqrt(4)",
                "floor(1, 2)",
                "if(1, 2)",
                "has(patient)",
                "is(patient, burning)",
                "carries(actor)",
                "fire!",
                "and",
                "1 = 1",
                "1 < 2 < 3"
            })
    void nonsenseIsNoticed(String text) {
        assertThrows(IllegalArgumentException.class, () -> Formula.parse(text));
    }

    /** What a formula uses can be checked without working it out. */
    @Test
    void formulasListWhatTheyUse() {
        final Formula formula =
                Formula.parse("self.size.hp + total * if(has(actor, person), 1, 2)");
        assertEquals(
                List.of(new Formula.Name("self", "size.hp"), new Formula.Name(null, "total")),
                formula.names());
        assertEquals(List.of(new Formula.TagUse("actor", "person")), formula.tags());
        final Formula questions = Formula.parse("is(patient, a!b) and carries(actor, patient)");
        assertEquals(List.of(new Formula.StateUse("patient", "a!b")), questions.states());
        assertEquals(List.of(new Formula.CarryUse("actor", "patient")), questions.carries());
    }
}
