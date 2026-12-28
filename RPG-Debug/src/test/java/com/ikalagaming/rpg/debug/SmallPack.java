package com.ikalagaming.rpg.debug;

import lombok.NonNull;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** A pack with one room to say things in, for tests. */
final class SmallPack {

    /** The pack. */
    static final String ID = "hut";

    /** Its map. */
    static final String MAP = "hut:room";

    /**
     * Write the pack.
     *
     * @param folder An empty folder.
     * @return What to try sentences with, on its map.
     */
    static Sentences in(@NonNull Path folder) {
        write(
                folder,
                "hut/pack.yml",
                "{ id: hut, kind: campaign, version: 1.0.0, needs: { craft: \">=1\" },"
                        + " start: { map: hut:room, area: middle } }");
        write(folder, "craft/pack.yml", "{ id: craft, kind: ruleset, version: 1.0.0 }");
        write(folder, "craft/turns.yml", "{ round: 6, move: 9, climb: 0.25, near: 4 }");
        write(folder, "craft/tags.yml", "{ creature: , container: , supporter: , openable: }");
        write(folder, "craft/materials/wood.yml", "{ tags: [] }");
        write(folder, "craft/terrain/boards.yml", "material: wood");
        write(folder, "craft/walls/planks.yml", "{ material: wood, height: 2.5, thick: 0.2 }");
        write(
                folder,
                "craft/blueprints/table.yml",
                "{ tags: [supporter], material: wood, size: [2, 1, 0.8] }");
        write(folder, "craft/blueprints/mug.yml", "{ material: wood, round: 0.05, height: 0.1 }");
        write(folder, "craft/blueprints/door.yml", "{ tags: [openable], width: 1, height: 2 }");
        write(folder, "craft/blueprints/cook.yml", "{ tags: [creature], round: 0.3, height: 1.7 }");
        write(
                folder,
                "craft/actions/take.yml",
                "{ patient: { is: craft:mug }, do: { move: { patient: { held_by: actor } } } }");
        write(folder, "craft/actions/kick.yml", "{ patient: {} }");
        write(
                folder,
                "hut/maps/room.yml",
                """
                rooms:
                  room: { box: [0, 0, 8, 6], floor: craft:boards, walls: craft:planks }
                in_walls:
                  front: { is: craft:door, at: [8, 3] }
                areas: { middle: { box: [3, 2, 5, 4] } }
                things:
                  table: { is: craft:table, at: [4, 3], turn: 90 }
                  mug: { is: craft:mug, on: table }
                  far_mug: { is: craft:mug, at: [7, 5] }
                """);
        write(folder, "craft/states.yml", "openness: { for: openable, states: [closed, open] }");
        write(folder, "craft/lang/en/remarks.yml", "openness!open: { lines: [It gapes.] }");
        write(
                folder,
                "craft/lang/en/descriptions.yml",
                "things: { door: { description: The door. } }");
        write(folder, "craft/lang/en/game.yml", "typed.unknown: \"What is {words}?\"");
        write(folder, "craft/lang/en/verbs.yml", "{ take: [take], kick: [kick] }");
        write(folder, "craft/lang/en/words.yml", "materials: { wood: { words: [wooden] } }");
        write(
                folder,
                "craft/lang/en/names.yml",
                """
                pack: { name: Craft }
                things:
                  table: { name: table }
                  mug: { name: mug }
                  door: { name: door }
                  cook: { name: cook }
                """);
        write(
                folder,
                "craft/lang/en/language.yml",
                """
                spaces: required
                then: [then]
                sentences: ["{verb} {object} {end} {others}"]
                parts: { object: "…" }
                names: ["{article}? {adjective}* {noun}"]
                places: { on: ["{name} on {place}"] }
                article: [the, a]
                it: [it]
                me: [me]
                """);
        final Sentences out = new Sentences(List.of(folder));
        out.open(MAP);
        return out;
    }

    private static void write(@NonNull Path folder, @NonNull String file, @NonNull String text) {
        final Path path = folder.resolve(file);
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private SmallPack() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
