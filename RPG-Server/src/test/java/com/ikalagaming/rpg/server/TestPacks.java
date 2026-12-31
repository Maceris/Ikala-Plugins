package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.pack.PackException;
import com.ikalagaming.rpg.pack.PackLibrary;
import com.ikalagaming.rpg.pack.PackSet;

import lombok.NonNull;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Two small packs. The campaign's first map has a west and an east room with a door between them,
 * and a yard to the south with a step in it.
 */
public final class TestPacks {

    /** The first map. */
    public static final String HOUSE = "trip:house";

    /** The map the yard leads to. */
    public static final String FIELD = "trip:field";

    /** The folder with the packs. */
    private final Path folder;

    /**
     * Write the packs.
     *
     * @param folder An empty folder.
     */
    public TestPacks(@NonNull Path folder) {
        this.folder = folder;
        write("rules/pack.yml", "{ id: rules, kind: ruleset, version: 1.0.0 }");
        write(
                "rules/tags.yml",
                "{ creature: , container: , openable: , see_through: , solid: , supporter: , bog: }");
        write(
                "rules/states.yml",
                """
                openness: { for: openable, states: [closed, open] }
                mood: { for: creature, states: [calm, angry] }
                shape: { for: solid, states: [whole, bent, ruined] }
                paint: { for: solid, states: [plain, red] }
                glow: { for: [solid, bog], states: [dull, glowing] }
                nerve: { for: creature, states: [steady, shaky, frozen] }
                """);
        write(
                "rules/turns.yml",
                "{ round: 6, move: 9, climb: 0.25, near: 4, actions: 3,"
                        + " slowed: { nerve!shaky: 0.4 }, helpless: [nerve!frozen] }");
        write("rules/materials/wood.yml", "{ tags: [solid], products: { ruined: rules:rubble } }");
        write("rules/materials/rock.yml", "{ tags: [solid], properties: { stubborn: 9 } }");
        // As unlike the shipped ruleset as can be
        write(
                "rules/stats.yml",
                "{ bulk: 1, room: 3, stubborn: 0, strength: 2, charisma: 1, grit: { pool: true, usual: 6 * self.longest } }");
        write(
                "rules/checks/try.yml",
                "{ total: 2d6, against: 5, degrees: { well: total >= against, badly: otherwise } }");
        write(
                "rules/actions/shove.yml",
                """
                patient: { tag: solid }
                until: shape!ruined
                check: rules:try
                then:
                  well: { do: { apply: { shove: actor.strength + instrument.stubborn } }, say: well }
                  badly: { say: badly }
                """);
        write(
                "rules/checks/ask.yml",
                "{ total: 2d6, adds: { strength: actor.strength }, asked: true, against: 12,"
                        + " degrees: { well: total >= against, badly: otherwise } }");
        write(
                "rules/actions/tug.yml",
                """
                patient: { tag: solid }
                until: shape!ruined
                check: rules:ask
                then:
                  well: { do: { set_state: shape!ruined }, say: well }
                  badly: { say: badly }
                """);
        write(
                "rules/actions/heave.yml",
                "{ patient: { tag: solid }, cost: 3, do: { set_state: paint!red } }");
        write(
                "rules/rules/shoving.yml",
                """
                wears_down:
                  on: shove
                  do: { lower: { grit: shove } }
                too_stubborn:
                  on: shove
                  when: { test: shove < patient.stubborn }
                  do: { stop: true }
                  say: too_stubborn
                bends:
                  on: { lowered: grit }
                  when: { patient: { state: shape!whole } }
                  do: { set_state: shape!bent }
                falls_apart:
                  on: { lowered: grit }
                  when: { test: patient.grit <= 0 }
                  over: bends
                  do: { set_state: shape!ruined }
                rubble:
                  on: { becomes: shape!ruined }
                  when: { patient: { has_product: ruined } }
                  do: { replace: { with: ruined, count: 2, keep: paint } }
                  say: ruined
                gate:
                  on: { becomes: shape!ruined }
                  when: { patient: { has_product: ruined, opening: true } }
                  do: [{ set_state: openness!open }, { spawn: { what: ruined } }]
                echo:
                  on: { becomes: paint!red }
                  do: { apply: { echo: 1 } }
                echoes:
                  on: echo
                  do: { apply: { echo: echo } }
                """);
        write(
                "rules/rules/glowing.yml",
                """
                glows:
                  on: { each_round: glow!glowing }
                  do:
                    - { lower: { grit: 1 } }
                    - { apply: { warmth: 2 }, to: [on, holder] }
                    - { apply: { warmth: 3 }, to: touching }
                fades:
                  on: { each_round: glow!glowing }
                  when: { patient: { tag: solid }, test: rounds >= 3 }
                  do: { set_state: glow!dull }
                  say: fades
                warms:
                  on: warmth
                  do: { lower: { grit: warmth } }
                steps_in:
                  on: { entered: glow!glowing }
                  when: { patient: { tag: bog } }
                  do: { apply: { warmth: 1 }, to: actor }
                calms_down:
                  on: { each_round: nerve!frozen }
                  when: { test: rounds >= 2 }
                  do: [{ set_state: nerve!steady }, { raise: { grit: 100 } }]
                still_red:
                  on: { becomes: glow!dull }
                  do: { restart: glow!dull }
                """);
        write(
                "rules/actions/polish.yml",
                "{ patient: { tag: solid }, takes: { rounds: 4, say: starts },"
                        + " do: { set_state: glow!glowing }, say: glows }");
        write(
                "rules/actions/buff.yml",
                "{ patient: { tag: solid }, takes: { rounds: 2 }, move: 0.5,"
                        + " do: { set_state: glow!glowing } }");
        write(
                "rules/actions/tremble.yml",
                "{ patient: { tag: creature }, self: only, cost: 0, do: { set_state: nerve!shaky } }");
        write(
                "rules/actions/calm.yml",
                "{ patient: { tag: creature }, self: also, cost: 0, move: 0.5,"
                        + " do: { set_state: nerve!steady } }");
        write(
                "rules/actions/shut.yml",
                "{ patient: { tag: openable }, cost: 0, do: { set_state: openness!closed } }");
        write("rules/info.yml", "{ health: { pool: grit, say: lost } }");
        write(
                "rules/actions/toss.yml",
                """
                patient: {}
                instrument: { tag: solid }
                aim: { near: 2, far: 4, lands: true, place: { do: { set_state: glow!glowing }, say: lands } }
                do: { apply: { warmth: 2 } }
                say: tossed
                """);
        write("rules/blueprints/bog.yml", "{ tags: [bog], round: 0.8, height: 0.01 }");
        write(
                "rules/actions/grab.yml",
                """
                patient: {}
                cost: 0
                needs:
                  - test: actor.carried_bulk + patient.bulk + patient.carried_bulk <= actor.room
                    say: full
                do: { move: { patient: { held_by: actor } } }
                """);
        write(
                "rules/actions/leave.yml",
                "{ patient: {}, cost: 0, do: { move: { patient: floor } } }");
        write(
                "rules/actions/store.yml",
                "{ patient: {}, instrument: {}, cost: 0, do: { move: { instrument: { in: patient } } } }");
        write(
                "rules/actions/hand.yml",
                "{ patient: {}, instrument: {}, cost: 0,"
                        + " do: { move: { instrument: { held_by: patient } } } }");
        write(
                "rules/actions/unlid.yml",
                "{ patient: { tag: openable }, cost: 0, do: { set_state: openness!open } }");
        write(
                "rules/blueprints/chest.yml",
                "{ tags: [container, openable], blocks: true, size: [1, 0.5, 0.5] }");
        write("rules/blueprints/rubble.yml", "{ tags: [solid], round: 0.2, height: 0.1 }");
        write(
                "rules/blueprints/boulder.yml",
                "{ material: rock, blocks: true, round: 0.5, height: 1 }");
        write("rules/terrain/grass.yml", "");
        write("rules/ceilings/beams.yml", "material: wood");
        write("rules/walls/planks.yml", "{ material: wood, height: 2.5, thick: 0.2 }");
        write("rules/walls/fence.yml", "{ material: wood, height: 1, thick: 0.1 }");
        write(
                "rules/blueprints/table.yml",
                "{ tags: [supporter], material: wood, blocks: true, size: [2, 1, 0.8] }");
        write(
                "rules/blueprints/crate.yml",
                "{ tags: [container, supporter], blocks: true, size: [1, 1, 1] }");
        write("rules/blueprints/mug.yml", "{ tags: [container], round: 0.05, height: 0.1 }");
        write("rules/blueprints/person.yml", "{ tags: [creature], round: 0.3, height: 1.7 }");
        write("rules/blueprints/goose.yml", "{ tags: [creature], round: 0.2, height: 0.8 }");
        write(
                "rules/blueprints/door.yml",
                "{ tags: [openable], material: wood, width: 1, height: 2 }");
        write(
                "rules/blueprints/window.yml",
                "{ tags: [openable, see_through], width: 1, height: 1, up: 1 }");

        write(
                "trip/pack.yml",
                """
                id: trip
                kind: campaign
                version: 0.1.0
                needs: { rules: "1.0" }
                start: { map: trip:house, area: start }
                """);
        write(
                "trip/maps/house.yml",
                """
                rooms:
                  west: { box: [0, 0, 8, 8], floor: rules:grass, walls: rules:planks, ceiling: rules:beams }
                  east: { box: [8, 0, 20, 8], floor: rules:grass, walls: rules:planks, ceiling: rules:beams }
                ground:
                  from: [0, 8]
                  legend: { ",": { terrain: rules:grass }, "^": { terrain: rules:grass, height: 0.5 } }
                  rows: |
                    ,,,,,,,,,,,,,,,,,,,,
                    ,,,,,,,,,,,,,,,,,,,,
                    ,,,,,,,,,^^^^,,,,,,,
                    ,,,,,,,,,^^^^,,,,,,,
                in_walls:
                  middle: { is: rules:door, at: [8, 4] }
                  front: { is: rules:door, at: [4, 8] }
                areas:
                  start: { box: [0.5, 0.5, 3, 3] }
                  gate: { box: [18, 9, 20, 11] }
                things:
                  table: { is: rules:table, at: [4, 4] }
                  mug: { is: rules:mug, on: table }
                  crate: { is: rules:crate, at: [18, 2] }
                  hidden_mug: { is: rules:mug, in: crate }
                  east_mug: { is: rules:mug, on: crate }
                  goose: { is: rules:goose, at: [14, 6] }
                links:
                  way_out: { area: gate, to: trip:field, arrive: edge }
                """);
        write(
                "rules/skills.yml",
                """
                check: rules:skill
                bonus: "ability + trained * 2"
                passive: 10 + bonus
                skills: { charm: { uses: charisma } }
                """);
        write(
                "rules/checks/skill.yml",
                """
                total: "if(helped and not hurt, max(1d20, 1d20), if(hurt and not helped, min(1d20, 1d20), 1d20))"
                adds: { skill: bonus }
                asked: true
                against: difficulty
                degrees: { good: total >= against, bad: otherwise }
                """);
        write("trip/blueprints/smith.yml", "{ tags: [creature], round: 0.3, height: 1.7 }");
        write("trip/memory.yml", "{ saw_crumbs: { of: party }, was_bitten: { of: character } }");
        write(
                "trip/quests/crumbs.yml",
                """
                of: party
                giver: rules:goose
                introduces: [rules:goose]
                steps: [asked_twice]
                achieved: "carries(party, rules:mug)"
                """);
        write(
                "trip/dialogs/goose.yml",
                """
                cast:
                  goose: rules:goose
                  smith: { who: smith, optional: true }
                start:
                  - { if: "quest(crumbs!completed)", go: content }
                  - { go: honk }
                lines:
                  honk: { replies: [ask, ask_smith, annoy, coax, plead, boast, show, leave] }
                  wants_crumbs:
                    do: { set_quest: crumbs!accepted }
                    go: honk
                  rumbles:
                    by: smith
                    do: [{ remember: saw_crumbs }, { set_quest: crumbs!asked_twice }, { introduce: smith }]
                    go: honk
                  bites:
                    do: [{ remember: was_bitten }, { set_state: mood!angry }]
                    go: honk
                  thanks:
                    do: { set_quest: crumbs!completed }
                    go: content
                  content: {}
                replies:
                  ask: { if: "quest(crumbs!unknown)", go: wants_crumbs }
                  ask_smith:
                    if: "quest(crumbs!accepted) and not remembers(party, saw_crumbs)"
                    with: [smith]
                    go: rumbles
                  annoy: { once: true, go: bites }
                  show:
                    if: "quest(crumbs!active)"
                    needs: [{ test: "carries(actor, rules:mug)", say: empty }]
                    go: thanks
                  coax:
                    if: "is(actor, mood!angry)"
                    check: charm
                    difficulty: goose.passive_charm
                    helps: [{ test: "quest(crumbs!active)", say: empty }]
                    hurts: [{ test: "is(actor, mood!angry)", say: empty }]
                    then: { good: content, bad: honk }
                  plead:
                    if: "is(actor, mood!angry)"
                    check: charm
                    difficulty: 100
                    retry: true
                    then: { good: content, bad: honk }
                  boast:
                    if: "is(actor, mood!angry)"
                    check: charm
                    difficulty: 1
                    then: { good: content, bad: honk }
                  leave: {}
                """);
        write(
                "trip/maps/field.yml",
                """
                ground:
                  from: [0, 0]
                  legend: { ",": { terrain: rules:grass } }
                  rows: |
                    ,,,,,
                    ,,,,,
                    ,,,,,
                areas: { edge: { box: [0, 0, 3, 3] } }
                """);
    }

    /**
     * Write a file.
     *
     * @param file Where, from the folder with the packs.
     * @param text What to write.
     */
    private void write(@NonNull String file, @NonNull String text) {
        final Path path = folder.resolve(file);
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Find the packs.
     *
     * @return The packs.
     */
    public PackLibrary library() {
        return PackLibrary.find(List.of(folder));
    }

    /**
     * Load the campaign.
     *
     * @return What the packs hold.
     */
    public LoadedPacks load() {
        try {
            return LoadedPacks.load(PackSet.resolve(library(), List.of("trip")));
        } catch (PackException e) {
            throw new IllegalStateException(e);
        }
    }
}
