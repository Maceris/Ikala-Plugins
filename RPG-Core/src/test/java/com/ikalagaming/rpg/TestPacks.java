package com.ikalagaming.rpg;

import com.ikalagaming.rpg.language.GameCommand;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.pack.PackException;
import com.ikalagaming.rpg.pack.PackLibrary;
import com.ikalagaming.rpg.pack.PackSet;

import lombok.NonNull;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** A few small packs, written to a folder, that tests can change. */
public final class TestPacks {

    /** The ruleset. */
    public static final String RULES = "rules";

    /** The campaign, which has nothing wrong with it. */
    public static final String INN = "inn";

    /** An expansion of the campaign. */
    public static final String ROAD = "road";

    /** The campaign's map. */
    public static final String ROOM = "inn:room";

    /** The expansion's map. */
    public static final String LANE = "road:lane";

    /** The folder with the packs. */
    private final Path folder;

    /**
     * Write the packs.
     *
     * @param folder An empty folder.
     */
    public TestPacks(@NonNull Path folder) {
        this.folder = folder;
        write("rules/pack.yml", "{ id: rules, kind: ruleset, version: 1.2.3 }");
        write(
                "rules/tags.yml",
                """
                creature:
                container:
                flammable:
                openable:
                solid:
                  brittle:
                sort:
                  fancy:
                  plain:
                supporter:
                """);
        write(
                "rules/states.yml",
                """
                fire: { for: flammable, states: [unlit, burning, burnt_out] }
                openness: { for: openable, states: [closed, open] }
                mood: { for: [creature], states: [calm, angry] }
                """);
        write(
                "rules/materials/wood.yml",
                "{ tags: [solid, flammable], products: { burnt: rules:ash } }");
        write("rules/materials/stone.yml", "{ tags: [solid], properties: { toughness: 3 } }");
        write("rules/sizes.yml", "{ small: { up_to: 0.5, grit: 2 }, big: { grit: 7 } }");
        write(
                "rules/stats.yml",
                """
                toughness: 1
                purse: 0
                grit: { pool: true, usual: self.size.grit * self.toughness }
                """);
        write(
                SKILLS_FILE,
                """
                check: rules:skill
                bonus: "ability + trained * 2"
                passive: 10 + bonus
                skills: { charm: { uses: toughness } }
                """);
        write(SKILL_CHECK_FILE, SKILL_CHECK);
        write(
                "rules/checks/luck.yml",
                "{ total: 2d6, against: 7, degrees: { good: total >= against, bad: otherwise } }");
        write(
                "rules/checks/effort.yml",
                """
                total: "if(has(instrument, solid), max(1d20, 1d20), min(1d20, 1d20))"
                adds: { toughness: patient.toughness, luck: 2 }
                asked: true
                against: 10
                degrees: { good: total >= against, bad: otherwise }
                """);
        write(
                "rules/actions/kick.yml",
                """
                patient: { tag: solid }
                check: rules:luck
                then: { good: { do: { apply: { kick: 2 } } }, bad: { say: missed } }
                """);
        write(
                "rules/actions/grab.yml",
                """
                patient: { tag: solid }
                instrument: {}
                needs:
                  - { test: "not is(patient, fire!burning)", say: refused }
                  - { test: "actor.carried_toughness < 9 or carries(actor, patient)", say: refused }
                do: { move: { instrument: { on: patient } } }
                """);
        write(RULES_FILE, RULES_TEXT);
        write(
                "rules/lang/en/messages.yml",
                "{ missed: { note: A kick that missed., lines: [\"{Who} {misses}.\"] },"
                        + " refused: { note: It can't be grabbed., lines: [\"No.\"] } }");
        write(INFO_FILE, INFO);
        write(INFO_WORDS_FILE, INFO_WORDS);
        write(TEXTS_FILE, TEXTS);
        final StringBuilder game = new StringBuilder();
        MessageIds.GAME
                .keySet()
                .forEach(
                        id ->
                                game.append(id)
                                        .append(": \"")
                                        .append(GAME.getOrDefault(id, "No."))
                                        .append("\"\n"));
        write(GAME_FILE, game.toString());
        final StringBuilder commands = new StringBuilder();
        for (GameCommand command : GameCommand.values()) {
            commands.append(command.getId())
                    .append(": [\"")
                    .append(command.getId().replace('_', ' '))
                    .append("\"]\n");
        }
        write(COMMANDS_FILE, commands.toString());
        write(ACTIONS_FILE, ACTIONS);
        write("rules/terrain/boards.yml", "material: wood");
        write("rules/terrain/grass.yml", "");
        write("rules/turns.yml", "{ round: 6, move: 9, climb: 0.25, near: 4, attack: kick }");
        write("rules/walls/planks.yml", "{ material: wood, height: 2.5, thick: 0.2 }");
        write("rules/walls/bricks.yml", "{ material: stone, height: 2.5, thick: 0.2 }");
        write("rules/ceilings/beams.yml", "material: wood");
        write("rules/blueprints/ash.yml", "{ round: 0.2, height: 0.02 }");
        write("rules/blueprints/furniture.yml", "{ abstract: true, blocks: true }");
        write(
                "rules/blueprints/table.yml",
                "{ parent: rules:furniture, tags: [supporter], material: wood, size: [2, 1, 0.8] }");
        write("rules/blueprints/stone_table.yml", "{ parent: rules:table, material: stone }");
        write(
                "rules/blueprints/mug.yml",
                "{ tags: [container], material: wood, round: 0.05, height: 0.1 }");
        write("rules/blueprints/goose.yml", "{ tags: [creature], round: 0.2, height: 0.8 }");
        write(
                "rules/blueprints/door.yml",
                "{ tags: [openable], material: wood, width: 1, height: 2 }");
        write("rules/blueprints/window.yml", "{ width: 1, height: 1, up: 1 }");
        write(
                "rules/lang/en/names.yml",
                """
                pack: { name: Rules }
                things:
                  ash: { name: ash, uncountable: true }
                  table: { name: table }
                  stone_table: { name: stone table }
                  mug: { name: mug }
                  goose: { name: goose, plural: geese }
                  door: { name: door }
                  window: { name: window }
                """);
        write(LANGUAGE_FILE, LANGUAGE);
        write(VERBS_FILE, "{ kick: [kick, \"give … a kick\"], grab: [grab, pick up] }");
        write(
                WORDS_FILE,
                """
                states: { fire!burning: { words: [burning], called: [fire] } }
                materials: { wood: { words: [wooden] } }
                tags: { creature: { called: [creature] } }
                """);
        write(
                "rules/lang/en/remarks.yml",
                """
                fire!burning: { rank: 10, lines: ["{It} {is} on fire."] }
                fire!burnt_out: { lines: ["{It} {has} burnt out."] }
                openness!open: { lines: ["{It} {is} open."] }
                mood!angry: { lines: ["{It} {is} angry."] }
                """);

        write(
                "inn/pack.yml",
                """
                id: inn
                kind: campaign
                version: 0.1.0
                needs: { rules: ">=1 <2" }
                start: { map: inn:room, area: corner }
                """);
        write(ROOM_FILE, ROOM_MAP);
        write("rules/art/models/table.ika", "a model");
        write("rules/art/textures/boards.ika", "a texture");
        write("inn/art/drawings/cook.png", "a drawing");
        write("rules/looks/paints/boards.yml", "{ texture: rules:boards, size: 1 }");
        write("rules/looks/paints/flame.yml", "{ color: \"#ffcc88\", glow: 400 }");
        write("rules/looks/terrain/boards.yml", "paint: rules:boards");
        write("rules/looks/materials/wood.yml", "paint: rules:boards");
        write("rules/looks/walls/planks.yml", "{ paint: rules:boards, trim: rules:flame }");
        write("rules/looks/ceilings/beams.yml", "{ paint: rules:boards, beams: rules:boards }");
        write(LOOK_FILE, LOOK);
        write("inn/looks/things/cook.yml", "drawing: inn:cook");
        write(
                "inn/people/cook.yml",
                "{ tags: [creature], round: 0.3, height: 1.7, properties: { purse: 100 } }");
        write(
                "inn/lang/en/names.yml",
                """
                pack: { name: The Inn }
                maps: { room: { name: the inn } }
                areas: { room: { room: { name: room }, corner: { name: corner } } }
                things: { cook: { name: cook } }
                on_maps: { room: { front: { name: front door } } }
                """);
        write(DESCRIPTIONS_FILE, DESCRIPTIONS);
        write(MEMORY_FILE, "{ asked: { of: character }, told: { of: party } }");
        write(QUEST_FILE, QUEST);
        write(DIALOG_FILE, DIALOG);
        write(SCRIPT_FILE, SCRIPT);
        write(QUEST_WORDS_FILE, QUEST_WORDS);
        write(DIALOG_WORDS_FILE, DIALOG_WORDS);

        write(
                "road/pack.yml",
                "{ id: road, kind: expansion, version: 0.1.0, needs: { inn: \">=0.1 <0.2\" } }");
        write(
                "road/links.yml",
                "inn:room: { way_out: { anchor: street, to: road:lane, arrive: verge } }");
        write(
                "road/maps/lane.yml",
                """
                ground:
                  from: [-2, 0]
                  legend: { ",": { terrain: rules:grass }, "^": { terrain: rules:grass, height: 0.5 } }
                  rows: |
                    ,,,,
                    ,.^^
                areas: { verge: { box: [-2, 0, 2, 1] } }
                """);
        write(
                "road/lang/en/names.yml",
                """
                pack: { name: The Road }
                maps: { lane: { name: the lane } }
                areas: { lane: { verge: { name: the verge } } }
                """);
    }

    /** The file with what can be remembered. */
    public static final String MEMORY_FILE = "inn/memory.yml";

    /** The file with a quest. */
    public static final String QUEST_FILE = "inn/quests/cup.yml";

    private static final String QUEST =
            """
            giver: cook
            steps: [found]
            achieved: "carries(party, rules:mug) and is(giver, mood!calm)"
            botched: "is(giver, mood!angry)"
            """;

    /** The file with what players read about the quest. */
    public static final String QUEST_WORDS_FILE = "inn/lang/en/quests/cup.yml";

    private static final String QUEST_WORDS =
            """
            name: The cup
            mentioned: The cook wants a cup.
            accepted: Find a cup.
            found: There is one on the table.
            achieved: Bring it.
            completed: Done.
            botched: The cook is angry.
            """;

    /** The file with a conversation. */
    public static final String DIALOG_FILE = "inn/dialogs/cook.yml";

    private static final String DIALOG =
            """
            cast: { cook: cook }
            start: [{ if: "quest(cup!completed)", go: thanks }, { go: hello }]
            lines:
              hello: { do: { set_quest: cup!mentioned }, replies: [agree, look, flatter, give, buy, sell, wait, insult, leave] }
              thanks: { do: { set_state: mood!calm, to: cook } }
            replies:
              agree: { do: [{ set_quest: cup!accepted }, { remember: asked }], go: thanks }
              look: { if: "remembers(actor, asked)", do: { set_quest: cup!found } }
              give:
                needs: [{ test: "carries(actor, rules:mug)", say: rules:refused }]
                do: { set_quest: cup!completed }
              flatter:
                check: charm
                difficulty: cook.passive_charm
                helps: [{ test: "remembers(actor, asked)", say: rules:refused }]
                hurts: [{ test: "is(cook, mood!angry)", say: rules:missed }]
                then: { good: thanks, bad: [{ go: hello }] }
              buy: { price: "if(is(cook, mood!angry), 24, 12)", do: { give: { actor: { rules:mug: 2 } } } }
              sell:
                if: "can_pay(cook, 5)"
                do: [{ move: { rules:mug: { held_by: cook } } }, { pay: { from: cook, to: actor, amount: 5 } }]
              wait: { do: { run: "cook.iks#stirs" }, go: thanks }
              insult: { if: "is(cook, mood!angry)", do: { fight: [cook] } }
              leave: {}
            """;

    /** The file with a script. */
    public static final String SCRIPT_FILE = "inn/scripts/cook.iks";

    private static final String SCRIPT =
            """
            // What the cook does while people wait
            exit;
            stirs:
            await(game.seconds(2));
            game.say("cook", "rules:missed");
            exit;
            """;

    /** The file with what is said in it. */
    public static final String DIALOG_WORDS_FILE = "inn/lang/en/dialogs/cook.yml";

    private static final String DIALOG_WORDS =
            """
            hello: "I need a cup, {actor}."
            thanks: Thanks.
            agree: { pick: Agree }
            look: { pick: Look around, lines: [Hm.] }
            give: { pick: Give the cup }
            flatter: { pick: Praise the soup }
            buy: { pick: Buy two cups }
            sell: { pick: Sell a cup }
            wait: { pick: Wait for the soup }
            insult: { pick: Call it dishwater }
            leave: { pick: Leave }
            """;

    /** The file with what there is to tell. */
    public static final String INFO_FILE = "rules/info.yml";

    /** How a table looks. */
    public static final String LOOK_FILE = "rules/looks/things/table.yml";

    /** What is in {@link #LOOK_FILE}. */
    private static final String LOOK =
            """
            model: rules:table
            paints: { flame: none }
            states:
              fire!burning:
                paints: { flame: rules:flame }
                light: { at: [0.1, 0.2, 0.8], candela: 60, reach: 14 }
            """;

    private static final String INFO =
            """
            items: has(self, container)
            texts:
              description: { needed: true, remarks: true }
              smell: { remarks: true }
              flavor_text: { style: flavor }
            money: { number: purse, units: { dozen: 12, bit: 1 } }
            facts:
              sort: { place: subtitle, tag: sort, otherwise: plain }
              grit: { place: footer, numbers: { grit: { number: grit, units: { dozen: 12, bit: 1 } } } }
            """;

    /** The file with what there is to do is called. */
    public static final String ACTIONS_FILE = "rules/lang/en/actions.yml";

    private static final String ACTIONS =
            """
            actions:
              kick: { name: Kick, text: Kick it. }
              grab: { name: Grab, text: Grab it. }
            commands:
              play_as: { name: Play, text: Play them. }
              leave: { name: Leave, text: Go there. }
              talk: { name: Talk, text: Talk to them. }
              trade: { name: Trade, text: Trade with them. }
              look_in: { name: Look inside, text: See what is in it. }
              go_to: { name: Go there, text: Walk to it. }
              follow: { name: Follow, text: Follow them. }
              inspect: { name: Examine, text: Find out about it. }
            degrees: { bad: Missed }
            adds: { toughness: Tough, luck: Good luck, skill: Skill }
            skills: { charm: Charm }
            """;

    /** The file with the skills. */
    public static final String SKILLS_FILE = "rules/skills.yml";

    /** The file with how they are rolled. */
    public static final String SKILL_CHECK_FILE = "rules/checks/skill.yml";

    private static final String SKILL_CHECK =
            """
            total: "if(helped and not hurt, max(1d20, 1d20), if(hurt and not helped, min(1d20, 1d20), 1d20))"
            adds: { skill: bonus }
            asked: true
            against: difficulty
            degrees: { good: total >= against, bad: otherwise }
            """;

    /** The file with how to say it. */
    public static final String INFO_WORDS_FILE = "rules/lang/en/info.yml";

    private static final String INFO_WORDS =
            """
            facts: { sort: "{Tag}", grit: { name: Grit, text: "{grit}" } }
            tags: { fancy: { name: fancy }, plain: { name: plain } }
            units: { dozen: { name: dozen, plural: dozen }, bit: { name: bit } }
            """;

    /** The file with the ruleset's texts about things. */
    public static final String TEXTS_FILE = "rules/lang/en/descriptions.yml";

    private static final String TEXTS =
            """
            things:
              mug:
                description: A wooden mug.
                smell:
                  - It has been dropped before.
                  - { when: [fire!burning], text: The handle is getting warm. }
                flavor_text: Not for soup.
            """;

    /** The file with what the game itself says. */
    public static final String GAME_FILE = "rules/lang/en/game.yml";

    /** What the game says that isn't just a refusal. */
    private static final Map<String, String> GAME =
            Map.of(
                    MessageIds.LOOK_PLAIN, "Just {a_thing}.",
                    MessageIds.LOOK_OTHERS, "Also {a_things}.",
                    MessageIds.CARD_TITLE, "{Name_thing}",
                    MessageIds.TYPED_UNKNOWN, "No {words} here.",
                    MessageIds.OPTION_AWAY, "{A_thing}, {meters} m.");

    /** The file with {@link #LANGUAGE}. */
    public static final String LANGUAGE_FILE = "rules/lang/en/language.yml";

    /** The file with ways to say what isn't an action, each of which is just its ID in words. */
    public static final String COMMANDS_FILE = "rules/lang/en/commands.yml";

    /** The file with ways to say each action. */
    public static final String VERBS_FILE = "rules/lang/en/verbs.yml";

    /** The file with words for states, materials and tags. */
    public static final String WORDS_FILE = "rules/lang/en/words.yml";

    /** A little English. */
    public static final String LANGUAGE =
            """
            spaces: required
            then: [then]
            sentences: ["{verb} {object} {end} {others}"]
            parts: { object: "…", tool: "with …", from: "from …", receiver: "to …" }
            names: ["{article}? {adjective}* {noun}"]
            places: { on: ["{name} on {place}"], carried: ["my {name}", "{place} 's {name}"] }
            article: [the, a]
            all: [all]
            it: [it]
            me: [me]
            name_fields: { plural: text, plural_only: { only: many }, uncountable: { only: one } }
            name_forms: { one: {}, many: { field: plural, endings: { "": s } } }
            several: [many]
            wording:
              usual: the
              ways:
                the: [{ for: [you], say: you, as: [many] }, { for: [amount], say: "{count} {name}" }, { for: [proper], say: "{name}" }, { say: "the {name}" }]
                a: [{ for: [proper], say: "{name}" }, { for: [many], say: "{count} {name}" }, { say: "a {name}" }]
                name: "{name}"
                it: [{ for: [you], say: you, as: [many] }, { for: [many], say: they }, { say: it }]
                self: [{ for: [you], say: yourself }, { say: itself }]
              agree: { many: { words: { is: are, has: have }, endings: { s: "", sses: ss } } }
              lists: { between: ", ", last: " and ", two: " and " }
              unknown: something
            """;

    /** The file with {@link #RULES_TEXT}. */
    public static final String RULES_FILE = "rules/rules/kicking.yml";

    /** The rules. */
    public static final String RULES_TEXT =
            """
            hurts:
              on: kick
              when: { patient: { tag: solid } }
              do: { lower: { grit: kick } }
            shrugs_off:
              on: kick
              when: { patient: { tag: solid }, test: kick < patient.toughness }
            crumbles:
              on: { lowered: grit }
              when: { patient: { has_product: burnt }, test: patient.grit <= 0 }
              do: { replace: { with: burnt, keep: fire } }
            """;

    /** The file of {@link #ROOM}. */
    public static final String ROOM_FILE = "inn/maps/room.yml";

    /** The map {@link #ROOM}. */
    public static final String ROOM_MAP =
            """
            rooms:
              room: { box: [0, 0, 8, 6], floor: rules:boards, walls: rules:planks, ceiling: rules:beams }
            in_walls:
              front: { is: rules:door, at: [8, 3] }
              pane: { is: rules:window, at: [2, 0] }
            areas:
              corner: { box: [0, 0, 2, 2] }
            things:
              table: { is: rules:table, at: [4, 3], turn: 90 }
              mug: { is: rules:mug, on: table, offset: [0.5, 0.25], state: [fire!burning] }
              small_mug: { is: rules:mug, in: mug }
              goose: { is: rules:goose, at: [6.35, 1.205] }
              cook: { is: inn:cook, at: [1, 5] }
            anchors:
              street: { area: room, through: front }
            """;

    /** The ruleset between {@link #RULES} and the campaign, after {@link #withTheme}. */
    public static final String THEME = "west";

    /**
     * Put a ruleset between the first one and the campaign, which has other words for its things.
     *
     * @return These packs.
     */
    public TestPacks withTheme() {
        write(
                "west/pack.yml",
                "{ id: west, kind: ruleset, version: 0.1.0, needs: { rules: \">=1 <2\" } }");
        write(
                "west/lang/en/names.yml",
                "{ pack: { name: West }, things: { mug: { name: tin cup }, table: { name: plank } } }");
        write("west/lang/en/messages.yml", "missed: \"{Who} {misses}, partner.\"");
        return change("inn/pack.yml", "rules: \">=1 <2\"", "west: \">=0.1 <0.2\"");
    }

    /** The file with {@link #DESCRIPTIONS}. */
    public static final String DESCRIPTIONS_FILE = "inn/lang/en/descriptions.yml";

    /** The campaign's descriptions. */
    public static final String DESCRIPTIONS =
            """
            things:
              goose:
                description:
                  note: Looking at the goose.
                  lines:
                    - "A goose."
                    - { when: [mood!angry, "new:wears"], text: "A goose with {a_worn}, and views on it." }
            maps: { room: { description: A room. } }
            """;

    /**
     * Write a file.
     *
     * @param file Where, from the folder with the packs.
     * @param text What to write.
     * @return These packs.
     */
    public TestPacks write(@NonNull String file, @NonNull String text) {
        final Path path = folder.resolve(file);
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return this;
    }

    /**
     * Read a file.
     *
     * @param file Which, from the folder with the packs.
     * @return What it says.
     */
    public String read(@NonNull String file) {
        try {
            return Files.readString(folder.resolve(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Take a file away.
     *
     * @param file Which, from the folder with the packs.
     * @return These packs.
     */
    public TestPacks remove(@NonNull String file) {
        try {
            Files.delete(folder.resolve(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return this;
    }

    /**
     * Change part of a file.
     *
     * @param file Which, from the folder with the packs.
     * @param from What to replace, which has to be there.
     * @param to What with.
     * @return These packs.
     */
    public TestPacks change(@NonNull String file, @NonNull String from, @NonNull String to) {
        try {
            final String text = Files.readString(folder.resolve(file));
            if (!text.contains(from)) {
                throw new IllegalArgumentException(file + " doesn't have " + from);
            }
            return write(file, text.replace(from, to));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Find the packs as they are now.
     *
     * @return The packs.
     */
    public PackLibrary library() {
        return PackLibrary.find(List.of(folder));
    }

    /**
     * Load packs as they are now.
     *
     * @param ids Which, with what they need.
     * @return What they hold.
     * @throws PackException If they are broken.
     */
    public LoadedPacks load(@NonNull String... ids) throws PackException {
        return LoadedPacks.load(PackSet.resolve(library(), List.of(ids)));
    }
}
