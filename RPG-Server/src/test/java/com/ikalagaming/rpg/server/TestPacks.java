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
                "{ creature: , container: , openable: , see_through: , supporter: }");
        write(
                "rules/states.yml",
                """
                openness: { for: openable, states: [closed, open] }
                mood: { for: creature, states: [calm, angry] }
                """);
        write("rules/turns.yml", "{ round: 6, move: 9, climb: 0.25, near: 4 }");
        write("rules/materials/wood.yml", "");
        write("rules/terrain/grass.yml", "");
        write("rules/ceilings/beams.yml", "material: wood");
        write("rules/walls/planks.yml", "{ material: wood, height: 2.5, thick: 0.2 }");
        write("rules/walls/fence.yml", "{ material: wood, height: 1, thick: 0.1 }");
        write(
                "rules/blueprints/table.yml",
                "{ tags: [supporter], blocks: true, size: [2, 1, 0.8] }");
        write(
                "rules/blueprints/crate.yml",
                "{ tags: [container, supporter], blocks: true, size: [1, 1, 1] }");
        write("rules/blueprints/mug.yml", "{ tags: [container], round: 0.05, height: 0.1 }");
        write("rules/blueprints/person.yml", "{ tags: [creature], round: 0.3, height: 1.7 }");
        write("rules/blueprints/goose.yml", "{ tags: [creature], round: 0.2, height: 0.8 }");
        write("rules/blueprints/door.yml", "{ tags: [openable], width: 1, height: 2 }");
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
