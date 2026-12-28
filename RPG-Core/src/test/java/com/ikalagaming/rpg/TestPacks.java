package com.ikalagaming.rpg;

import com.ikalagaming.rpg.pack.PackException;
import com.ikalagaming.rpg.pack.PackLibrary;
import com.ikalagaming.rpg.pack.PackSet;

import lombok.NonNull;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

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
                grit: { pool: true, usual: self.size.grit * self.toughness }
                """);
        write(
                "rules/checks/luck.yml",
                "{ total: 2d6, against: 7, degrees: { good: total >= against, bad: otherwise } }");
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
        write("rules/terrain/boards.yml", "material: wood");
        write("rules/terrain/grass.yml", "");
        write("rules/turns.yml", "{ round: 6, move: 9, climb: 0.25, near: 4 }");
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
        write("inn/people/cook.yml", "{ tags: [creature], round: 0.3, height: 1.7 }");
        write(
                "inn/lang/en/names.yml",
                """
                pack: { name: The Inn }
                maps: { room: { name: the inn } }
                areas: { room: { room: { name: the room }, corner: { name: the corner } } }
                things: { cook: { name: cook } }
                on_maps: { room: { front: { name: front door } } }
                """);
        write(DESCRIPTIONS_FILE, DESCRIPTIONS);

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

    /** The file with {@link #LANGUAGE}. */
    public static final String LANGUAGE_FILE = "rules/lang/en/language.yml";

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
            parts: { object: "…", tool: "with …" }
            names: ["{article}? {adjective}* {noun}"]
            places: { on: ["{name} on {place}"], carried: ["my {name}", "{place} 's {name}"] }
            article: [the, a]
            all: [all]
            it: [it]
            me: [me]
            name_fields: { plural: text, plural_only: { only: many }, uncountable: { only: one } }
            name_forms: { one: {}, many: { field: plural, endings: { "": s } } }
            several: [many]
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

    /** The file with {@link #DESCRIPTIONS}. */
    public static final String DESCRIPTIONS_FILE = "inn/lang/en/descriptions.yml";

    /** The campaign's descriptions. */
    public static final String DESCRIPTIONS =
            """
            thing.goose:
              note: Looking at the goose.
              lines:
                - "A goose."
                - { when: [mood!angry, "new:wears"], text: "A goose with a new hat, and views on it." }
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
