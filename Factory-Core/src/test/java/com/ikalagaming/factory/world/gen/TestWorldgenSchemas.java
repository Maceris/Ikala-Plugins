package com.ikalagaming.factory.world.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.content.kvt.KvtSchemas;
import com.ikalagaming.content.kvt.Node;
import com.ikalagaming.content.kvt.TreeStringSerialization;
import com.ikalagaming.factory.registry.KvtFixtures;
import com.ikalagaming.factory.world.gen.data.Kind;
import com.ikalagaming.factory.world.gen.data.TypeRegistry;
import com.ikalagaming.factory.world.gen.data.WorldgenSchemas;
import com.ikalagaming.factory.world.gen.data.WorldgenTypes;
import com.ikalagaming.util.schema.Schema;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** World generation's schemas: every type has one, and every kind's files read through them. */
class TestWorldgenSchemas {
    /**
     * Read a kind's fixture through its schema.
     *
     * @param kind The kind.
     * @param file {@link KvtFixtures#VALID} or {@link KvtFixtures#INVALID}.
     * @return The values read.
     * @throws IOException If the fixture can't be read.
     */
    private static Schema.Values readFixture(Kind kind, String file) throws IOException {
        WorldgenTypes.ensureRegistered();
        final Node root = KvtFixtures.read(KvtFixtures.WORLDGEN + "/" + kind.getFolder(), file);
        return Schema.of("file", WorldgenSchemas.root(kind))
                .read(Map.of(kind.getFolder(), KvtSchemas.raw(root)));
    }

    @Test
    void everyRegisteredTypeHasASchema() {
        WorldgenTypes.ensureRegistered();
        for (TypeRegistry<?> registry :
                List.of(
                        WorldgenTypes.DENSITY,
                        WorldgenTypes.NOISE,
                        WorldgenTypes.CONDITION,
                        WorldgenTypes.FLUIDS)) {
            for (String type : registry.names()) {
                assertTrue(registry.schemaOf(type).isPresent(), registry.name() + " " + type);
            }
        }
    }

    @Test
    void misspelledNestedFieldsAreFoundByPath() {
        WorldgenTypes.ensureRegistered();
        final Node root =
                TreeStringSerialization.fromString(
                                "{type:\"add\", args:[N;{type:\"constant\", value:2.0},"
                                        + " {type:\"constant\", valu:1.0}]}")
                        .orElseThrow();
        final Schema.Values values =
                Schema.of("file", WorldgenSchemas.root(Kind.DENSITY))
                        .read(Map.of("density", KvtSchemas.raw(root)));
        assertEquals(
                List.of("density.args[1].valu", "density.args[1].value"),
                values.problems().stream().map(Schema.Problem::field).sorted().toList(),
                values.problems().toString());
    }

    /**
     * A valid example of every kind reads through its schema without problems.
     *
     * @param kind The kind.
     */
    @ParameterizedTest
    @EnumSource(Kind.class)
    void validExampleReadsWithoutProblems(Kind kind) throws IOException {
        final Schema.Values values = readFixture(kind, KvtFixtures.VALID);
        assertEquals(List.of(), values.problems(), kind.getFolder());
        assertFalse(values.given().isEmpty(), "The example sets fields");
    }

    /**
     * An invalid example of every kind has its errors reported.
     *
     * @param kind The kind.
     */
    @ParameterizedTest
    @EnumSource(Kind.class)
    void invalidExampleReportsErrors(Kind kind) throws IOException {
        final Schema.Values values = readFixture(kind, KvtFixtures.INVALID);
        assertFalse(values.errors().isEmpty(), kind.getFolder() + ": " + values.problems());
    }
}
