package com.ikalagaming.factory.registry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.ikalagaming.content.ContentLoader;
import com.ikalagaming.content.kvt.KvtSchemas;
import com.ikalagaming.content.kvt.NodeType;
import com.ikalagaming.content.kvt.TreeStringSerialization;
import com.ikalagaming.util.schema.Schema;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Content files read through their schemas, and written back with only what differs. */
class TestKvtSchemas {
    /** Every kind folder of flat content that has a schema. */
    static final List<String> FOLDERS =
            List.of(
                    ContentLoader.MATERIALS_FOLDER,
                    DefinitionLoader.BLOCKS_FOLDER,
                    DefinitionLoader.ITEMS_FOLDER,
                    ContentSchemas.LOOKS_FOLDER,
                    ContentSchemas.ITEM_LOOKS_FOLDER,
                    ContentSchemas.WATER_LOOKS_FOLDER);

    private static Schema.Values read(String text, Schema schema) {
        return KvtSchemas.read(TreeStringSerialization.fromString(text).orElseThrow(), schema);
    }

    /**
     * A valid example of each kind reads without problems.
     *
     * @param folder The kind folder.
     */
    @ParameterizedTest
    @FieldSource("FOLDERS")
    void validExampleReadsWithoutProblems(String folder) throws IOException {
        final Schema schema = ContentSchemas.forFolder(folder).orElseThrow();
        final Schema.Values values =
                KvtSchemas.read(KvtFixtures.read(folder, KvtFixtures.VALID), schema);
        assertEquals(List.of(), values.problems(), folder);
        assertFalse(values.given().isEmpty(), "The example sets fields");
    }

    /**
     * An invalid example of each kind has its errors reported.
     *
     * @param folder The kind folder.
     */
    @ParameterizedTest
    @FieldSource("FOLDERS")
    void invalidExampleReportsErrors(String folder) throws IOException {
        final Schema schema = ContentSchemas.forFolder(folder).orElseThrow();
        final Schema.Values values =
                KvtSchemas.read(KvtFixtures.read(folder, KvtFixtures.INVALID), schema);
        assertFalse(values.errors().isEmpty(), folder + ": " + values.problems());
    }

    @Test
    void defaultsAreLeftOutAndTheRestKept() {
        final String text = "/* A rock */\n{material:\"stone\", tags:[T;\"solid\"], glow:3}\n";
        assertEquals(
                "/* A rock */\n"
                        + "{material:\"stone\", tags:[T;\"solid\", \"flammable\"], collision:\"none\","
                        + " glow:3}\n",
                KvtSchemas.write(
                        text,
                        ContentSchemas.BLOCK,
                        Map.of(
                                "material",
                                "stone",
                                "tags",
                                List.of("solid", "flammable"),
                                "collision",
                                "none",
                                "item",
                                true)),
                "The default item is left out, the unknown glow kept");
    }

    @Test
    void numbersKeepTheirTypes() {
        final String text = "{chlorophyll:0.05F, cdom:0.01F, sediment:0.0F}";
        final Schema.Values values = read(text, ContentSchemas.WATER_LOOK);
        final Map<String, Object> changed = new LinkedHashMap<>(values.given());
        changed.put("sediment", 2.5);
        changed.put("fetch", 500.0);
        assertEquals(
                "{chlorophyll:0.05F, cdom:0.01F, sediment:2.5F, fetch:500.0F}",
                KvtSchemas.write(text, ContentSchemas.WATER_LOOK, changed, NodeType.FLOAT),
                "Floats stay floats; new numbers take the given type");
    }
}
