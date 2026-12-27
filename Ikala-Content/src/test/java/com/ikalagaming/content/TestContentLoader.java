package com.ikalagaming.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.content.kvt.KvtSchemas;
import com.ikalagaming.content.kvt.TreeStringSerialization;
import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Loading materials, and the parts games load their own kinds with. */
class TestContentLoader {
    private TagRegistry tags;
    private MaterialRegistry materials;

    @BeforeEach
    void setup() {
        tags = new TagRegistry();
        materials = new MaterialRegistry(tags);
    }

    /**
     * Write a plugin's material.
     *
     * @param data The plugin's data folder.
     * @param name The material's name.
     * @param text The file's text.
     * @throws IOException If the file can't be written.
     */
    private static void material(Path data, String name, String text) throws IOException {
        final Path folder = Files.createDirectories(data.resolve(ContentLoader.MATERIALS_FOLDER));
        Files.writeString(folder.resolve(name + ContentLoader.EXTENSION), text);
    }

    @Test
    void materialsHaveTheirParentsPropertiesAndProducts(@TempDir Path base) throws IOException {
        final Path data = base.resolve("Game/data");
        // Named so that the child is read first
        material(
                data,
                "wood",
                "{properties:{ignite_point:300.0, hardness:2},"
                        + " products:{burnt:\"game:ash\", broken:\"game:scraps\"}}");
        material(
                data,
                "oak",
                "{parent:\"wood\", properties:{hardness:3.5F, density:0.7},"
                        + " products:{broken:\"game:oak_scraps\"}}");
        ContentLoader.loadMaterials(List.of(data), materials);

        final Material oak = materials.findMaterial("oak").orElseThrow();
        assertEquals(
                Map.of("density", 0.7, "hardness", 3.5, "ignite_point", 300.0), oak.properties());
        assertEquals(Map.of("broken", "game:oak_scraps", "burnt", "game:ash"), oak.products());
        final Material wood = materials.findMaterial("wood").orElseThrow();
        assertEquals(
                Map.of("hardness", 2.0, "ignite_point", 300.0),
                wood.properties(),
                "A child changes nothing about its parent");
        assertEquals("game:scraps", wood.products().get("broken"));
    }

    @Test
    void aMaterialWithoutThemHasNone(@TempDir Path base) throws IOException {
        final Path data = base.resolve("Game/data");
        material(data, "stone", "{}");
        ContentLoader.loadMaterials(List.of(data), materials);
        final Material stone = materials.findMaterial("stone").orElseThrow();
        assertTrue(stone.properties().isEmpty());
        assertTrue(stone.products().isEmpty());
        assertThrows(
                UnsupportedOperationException.class, () -> stone.properties().put("hardness", 1.0));
    }

    @Test
    void aBadPropertyStopsOnlyItsMaterial(@TempDir Path base) throws IOException {
        final Path data = base.resolve("Game/data");
        material(data, "odd", "{properties:{hardness:\"very\"}}");
        material(data, "stone", "{properties:{hardness:5.0}}");
        ContentLoader.loadMaterials(List.of(data), materials);
        assertFalse(materials.containsKey("odd"));
        assertTrue(materials.containsKey("stone"));
    }

    @Test
    void aLaterFoldersMaterialReplacesAnEarlierOne(@TempDir Path base) throws IOException {
        final Path game = base.resolve("Game/data");
        final Path mod = base.resolve("Mod/data");
        material(game, "stone", "{properties:{hardness:5.0}}");
        material(mod, "stone", "{properties:{density:2.0}}");
        ContentLoader.loadMaterials(List.of(game, mod), materials);
        assertEquals(
                Map.of("density", 2.0),
                materials.findMaterial("stone").orElseThrow().properties(),
                "Replaced, not merged");
    }

    @Test
    void parentsComeFirstEvenInACycle() {
        final Map<String, String> parents =
                Map.of("a", "c", "b", "missing", "c", "d", "d", "", "x", "y", "y", "x");
        final Function<String, String> parentOf = parent -> parent.isEmpty() ? null : parent;
        assertEquals(
                List.of("d", "c", "a", "b", "y", "x"),
                ContentLoader.parentsFirst(parents, parentOf));
    }

    @Test
    void lenientFieldsOnlyWarn() {
        final Schema schema =
                Schema.of(
                        "thing",
                        Field.integer("count", 1, 0, 10, "How many"),
                        Field.integer("size", 2, 0, 10, "How big"));
        final Map<String, Object> raw = Map.of("count", 99L, "size", 3L);
        final Schema.Values values = schema.read(raw);
        assertEquals(3, ContentLoader.checked(values, schema, "it", "count").number("size"));
        assertThrows(
                IllegalArgumentException.class,
                () -> ContentLoader.checked(values, schema, "it", "size"));
    }

    @Test
    void materialsCanBeWrittenBack() {
        final String text = "/* Burns */\n{properties:{ignite_point:300.0}}\n";
        final Schema.Values values =
                KvtSchemas.read(
                        TreeStringSerialization.fromString(text).orElseThrow(),
                        ContentLoader.MATERIAL);
        assertEquals(List.of(), values.problems());
        assertEquals(text, KvtSchemas.write(text, ContentLoader.MATERIAL, values.given()));
    }

    @Test
    void materialsCanComeFromValuesReadElsewhere() {
        ContentLoader.addMaterials(
                Map.of(
                        "oak",
                        ContentLoader.MATERIAL.read(Map.of("parent", "wood")),
                        "wood",
                        ContentLoader.MATERIAL.read(
                                Map.of("products", Map.of("burnt", "game:ash"))),
                        "odd",
                        ContentLoader.MATERIAL.read(Map.of("properties", "none"))),
                materials);
        assertEquals(
                Map.of("burnt", "game:ash"),
                materials.findMaterial("oak").orElseThrow().products());
        assertFalse(materials.containsKey("odd"));
    }
}
