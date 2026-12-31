package com.ikalagaming.rpg.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.TestPacks;
import com.ikalagaming.rpg.pack.PackException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

/** Tests the numbers of things and which rule goes first. */
class RulesTest {

    @TempDir private Path folder;
    private TestPacks packs;

    @BeforeEach
    void write() {
        packs = new TestPacks(folder);
    }

    private long number(String blueprint, String name) throws PackException {
        final var loaded = packs.load("inn");
        return loaded.rules().number(loaded.blueprint(blueprint), name, Dice.MOST);
    }

    private static Rule rule(Rules rules, String name) {
        return rules.rules().stream()
                .filter(rule -> rule.id().endsWith("/" + name))
                .findFirst()
                .orElseThrow();
    }

    /** A number is a blueprint's own, or else its parent's, its material's, or the usual one. */
    @Test
    void numbersComeFromTheNearest() throws PackException {
        assertEquals(1000, number("rules:table", "toughness"));
        assertEquals(3000, number("rules:stone_table", "toughness"));
        // 7 for being big, times how tough it is
        assertEquals(21_000, number("rules:stone_table", "grit"));
        assertEquals(2000, number("rules:mug", "full_grit"));
        packs.write(
                "rules/blueprints/table.yml",
                "{ parent: rules:furniture, tags: [supporter], material: wood, size: [2, 1, 0.8],"
                        + " properties: { grit: 40 } }");
        assertEquals(40_000, number("rules:stone_table", "grit"));
        assertEquals(3000, number("rules:stone_table", "toughness"));
    }

    /** Things are measured by their outline, openings by their hole. */
    @Test
    void thingsAreMeasured() throws PackException {
        assertEquals(2000, number("rules:table", Rules.LONGEST));
        assertEquals(2000, number("rules:table", Rules.AREA));
        assertEquals(100, number("rules:mug", Rules.LONGEST));
        assertEquals(7, number("rules:mug", Rules.AREA));
        assertEquals(2000, number("rules:door", Rules.AREA));
    }

    /** A rule about less goes before one about more, unless the other says otherwise. */
    @Test
    void narrowerRulesGoFirst() throws PackException {
        Rules rules = packs.load("inn").rules();
        assertTrue(rules.goesBefore(rule(rules, "shrugs_off"), rule(rules, "hurts")));
        assertFalse(rules.goesBefore(rule(rules, "hurts"), rule(rules, "shrugs_off")));
        packs.change(
                TestPacks.RULES_FILE,
                "do: { lower: { grit: kick } }",
                "do: { lower: { grit: kick } }\n  over: shrugs_off");
        rules = packs.load("inn").rules();
        assertTrue(rules.goesBefore(rule(rules, "hurts"), rule(rules, "shrugs_off")));
        assertEquals("hurts", rules.first(rules.rules().subList(1, 3)).id().substring(14));
    }

    /** Rules can go by the clock and be about others, and actions can take a while. */
    @Test
    void rulesCanWaitAndReachOthers() throws PackException {
        packs.write(
                "rules/rules/waiting.yml",
                """
                waits:
                  on: { each_round: fire!burning }
                  when: { test: rounds >= 3 }
                  do: [{ apply: { kick: rounds }, to: [on, holder] }, { raise: { grit: 1 } }]
                walked_into:
                  on: { entered: fire!burning }
                  do: { restart: fire!burning }
                """);
        packs.change(
                "rules/actions/kick.yml",
                "check:",
                "self: also\ntakes: { rounds: 2, say: missed }\nmove: 0.5\ncheck:");
        packs.write(
                "rules/turns.yml",
                "{ round: 6, move: 9, climb: 0.25, near: 4, slowed: { mood!angry: 0.5 },"
                        + " helpless: [mood!angry], attack: kick }");
        final Rules rules = packs.load("inn").rules();
        final Rule waits = rule(rules, "waits");
        assertEquals(new Trigger(Trigger.Kind.EACH_ROUND, "fire!burning"), waits.trigger());
        final Effect.To to = (Effect.To) waits.outcome().effects().getFirst();
        assertEquals(List.of("on", Effect.HOLDER), to.targets());
        assertEquals("kick", ((Effect.Apply) to.effect()).what());
        assertEquals("grit", ((Effect.Raise) waits.outcome().effects().get(1)).stat());
        assertEquals(Trigger.Kind.ENTERED, rule(rules, "walked_into").trigger().kind());
        final ActionKind kick = rules.actions().get("rules:kick");
        assertEquals(ActionKind.Self.ALSO, kick.self());
        assertEquals(500, kick.move());
        assertEquals(List.of("rules:missed", "rules:missed"), kick.messages());
        final var turns = rules.definitions().turns();
        assertEquals(500, turns.slowed().get("mood!angry"));
        assertEquals("mood!angry", turns.helpless().getFirst().toString());
    }

    /** A campaign can have a rule for one thing, which goes before those for its kind. */
    @Test
    void oneThingCanBeSpecial() throws PackException {
        packs.write(
                "inn/rules/special.yml",
                "{ table: { on: kick, when: { patient: { thing: inn:room/table } } } }");
        final Rules rules = packs.load("inn").rules();
        final Rule special = rule(rules, "table");
        assertEquals("inn:special/table", special.id());
        assertTrue(rules.goesBefore(special, rule(rules, "hurts")));
        assertEquals(special, rules.first(List.of(rule(rules, "hurts"), special)));
    }
}
