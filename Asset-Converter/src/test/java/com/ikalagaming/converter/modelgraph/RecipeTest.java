package com.ikalagaming.converter.modelgraph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import com.ikalagaming.converter.modelgraph.export.ModelExport;
import com.ikalagaming.converter.modelgraph.grid.Box;
import com.ikalagaming.converter.modelgraph.grid.Footprint;
import com.ikalagaming.converter.modelgraph.grid.Part;
import com.ikalagaming.converter.modelgraph.mesh.BuiltMesh;
import com.ikalagaming.converter.modelgraph.mesh.ModelMesher;
import com.ikalagaming.converter.modelgraph.recipe.ModelEvaluator;
import com.ikalagaming.converter.modelgraph.recipe.ModelLibrary;
import com.ikalagaming.converter.modelgraph.recipe.RecipeCompiler;
import com.ikalagaming.graphics.ui.graph.model.Graph;
import com.ikalagaming.graphics.ui.graph.model.GraphFile;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/** Tests text recipes: compiling, evaluating, the graph file round trip and the build command. */
class RecipeTest {
    /** Where the example recipes are. */
    private static final String RECIPES = "fixtures/modelgraph/recipes/";

    /** The chair recipe. */
    private static final String CHAIR = "chair.model.yml";

    /** The ladder recipe. */
    private static final String LADDER = "ladder.model.yml";

    /** The berry bush recipe. */
    private static final String BUSH = "berry_bush.model.yml";

    /** The node types. */
    private final ModelLibrary library = new ModelLibrary();

    /**
     * Read an example recipe.
     *
     * @param name Its file name.
     * @return Its text.
     */
    private static String recipe(String name) {
        try (InputStream in =
                RecipeTest.class.getClassLoader().getResourceAsStream(RECIPES + name)) {
            assertNotNull(in, name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    /**
     * Compile and evaluate a recipe.
     *
     * @param name Its file name.
     * @param text Its text.
     * @return Its models.
     */
    private List<ModelEvaluator.Model> models(String name, String text) {
        final RecipeCompiler.Compiled compiled = RecipeCompiler.compile(library, text, name);
        return new ModelEvaluator(library).evaluate(compiled.graph(), compiled.defaultName());
    }

    /**
     * The names of a model's parts.
     *
     * @param model The model.
     * @return The names, in order.
     */
    private static List<String> names(ModelEvaluator.Model model) {
        return model.parts().parts().stream().map(Part::name).toList();
    }

    /** The ladder: rails mirrored, rungs repeated, one slot. */
    @Test
    void testLadder() {
        final List<ModelEvaluator.Model> models = models(LADDER, recipe(LADDER));
        assertEquals(1, models.size());
        final ModelEvaluator.Model ladder = models.getFirst();
        assertEquals("ladder", ladder.name());
        assertEquals(List.of(ModelLibrary.DEFAULT_SLOT), ladder.slots());
        assertEquals(
                List.of("rail", "rail.x", "rung", "rung.1", "rung.2", "rung.3"), names(ladder));
        assertEquals(Box.steps(12, 0, 14, 14, 16, 16), ladder.parts().get("rail.x").shape());
        assertEquals(Box.steps(4, 14, 15, 12, 15, 16), ladder.parts().get("rung.3").shape());
        final BuiltMesh mesh = ModelMesher.build(ladder.parts(), ladder.slots());
        assertTrue(mesh.triangles() > 0);
        assertTrue(mesh.warnings().isEmpty(), mesh.warnings().toString());
    }

    /** The chair: two slots, two cells, parameters in formulas. */
    @Test
    void testChair() {
        final ModelEvaluator.Model chair = models(CHAIR, recipe(CHAIR)).getFirst();
        assertEquals(List.of("frame", "cushion"), chair.slots());
        assertEquals(new Footprint(1, 2, 1), chair.parts().getFootprint());
        assertEquals(
                List.of(
                        "leg", "leg.x", "leg.z", "leg.xz", "seat", "cushion", "post", "post.x",
                        "rail", "slat", "slat.1"),
                names(chair));
        assertEquals(Box.steps(2, 7, 2, 14, 8, 14), chair.parts().get("seat").shape());
        assertEquals(Box.steps(11, 0, 11, 13, 7, 13), chair.parts().get("leg.xz").shape());
        assertTrue(chair.parts().get("cushion").uvFromPart());
        assertEquals("cushion", chair.parts().get("cushion").slot());
        final BuiltMesh mesh = ModelMesher.build(chair.parts(), chair.slots());
        assertEquals(2, mesh.slots().size());
        assertTrue(mesh.slots().get(1).triangleCount() > 0);
    }

    /** The berry bush: four stages, conditions skipping shapes that only fit later stages. */
    @Test
    void testBerryBush() {
        final List<ModelEvaluator.Model> models = models(BUSH, recipe(BUSH));
        assertEquals(
                List.of("berry_bush_0", "berry_bush_1", "berry_bush_2", "berry_bush_3"),
                models.stream().map(ModelEvaluator.Model::name).toList());
        assertEquals(List.of("sprout", "sprout.2"), names(models.get(0)));
        assertEquals(List.of("stems", "stems.2", "leaves.1"), names(models.get(1)));
        assertEquals(
                List.of("stems", "stems.2", "leaves.1", "leaves.2", "leaves.2.x", "berry.1"),
                names(models.get(2)).subList(0, 6));
        final ModelEvaluator.Model ripe = models.get(3);
        assertTrue(names(ripe).containsAll(List.of("berry.1", "berry.6", "leaves.2.x")));
        assertEquals(Box.steps(2, 3, 2, 14, 14, 14), ripe.parts().get("leaves.1").shape());
        assertFalse(ripe.parts().get("leaves.1").hides());
        assertEquals("leaf", ripe.parts().get("leaves.2.x").slot());
        for (ModelEvaluator.Model model : models) {
            assertTrue(ModelMesher.build(model.parts(), model.slots()).triangles() > 0);
        }
    }

    /** Evaluating again uses the cache; changing one shape runs it and what is downstream. */
    @Test
    void testCache() {
        final RecipeCompiler.Compiled compiled =
                RecipeCompiler.compile(library, recipe(CHAIR), CHAIR);
        final ModelEvaluator evaluator = new ModelEvaluator(library);
        evaluator.evaluate(compiled.graph(), compiled.defaultName());
        final long first = evaluator.getRuns();
        assertTrue(first > 0);
        evaluator.evaluate(compiled.graph(), compiled.defaultName());
        assertEquals(first, evaluator.getRuns());
        String rail = null;
        for (Graph.Node node : compiled.graph().nodes()) {
            if (ModelLibrary.BOX.equals(node.getType())
                    && "rail".equals(node.getParams().get(ModelLibrary.NAME))) {
                rail = node.getId();
            }
        }
        assertNotNull(rail);
        compiled.graph().setParam(rail, ModelLibrary.TO, "11, 20, 13");
        final List<ModelEvaluator.Model> models =
                evaluator.evaluate(compiled.graph(), compiled.defaultName());
        assertEquals(
                Box.steps(5, 19, 11, 11, 20, 13), models.getFirst().parts().get("rail").shape());
        // The rail, the joins after it and the output; not the other shapes
        assertTrue(evaluator.getRuns() - first < first / 2, "ran " + (evaluator.getRuns() - first));
    }

    /** A compiled graph writes and reads back the same, and builds the same mesh. */
    @Test
    void testGraphFileRoundTrip() {
        final RecipeCompiler.Compiled compiled =
                RecipeCompiler.compile(library, recipe(BUSH), BUSH);
        final String text = GraphFile.write(compiled.graph());
        final Graph read = library.newGraph();
        final List<String> problems = GraphFile.read(text, read, (type, version, params) -> {});
        assertTrue(problems.isEmpty(), problems.toString());
        assertEquals(text, GraphFile.write(read));
        final List<ModelEvaluator.Model> before =
                new ModelEvaluator(library).evaluate(compiled.graph(), "berry_bush");
        final List<ModelEvaluator.Model> after =
                new ModelEvaluator(library).evaluate(read, "berry_bush");
        assertEquals(before.size(), after.size());
        for (int i = 0; i < before.size(); ++i) {
            assertEquals(
                    ModelExport.encode(
                            ModelMesher.build(before.get(i).parts(), before.get(i).slots()),
                            BUSH,
                            "1"),
                    ModelExport.encode(
                            ModelMesher.build(after.get(i).parts(), after.get(i).slots()),
                            BUSH,
                            "1"));
        }
    }

    /**
     * What running the build command gave.
     *
     * @param code Its exit code.
     * @param out What it printed.
     * @param err The problems it printed.
     */
    private record Run(int code, String out, String err) {}

    /**
     * Run the build command.
     *
     * @param args Its arguments.
     * @return What it gave.
     */
    private static Run build(String... args) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final ByteArrayOutputStream err = new ByteArrayOutputStream();
        final int code =
                BuildModels.run(
                        List.of(args),
                        new PrintStream(out, true, StandardCharsets.UTF_8),
                        new PrintStream(err, true, StandardCharsets.UTF_8));
        return new Run(
                code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    /**
     * Recipes with one mistake each.
     *
     * @return What is wrong, the recipe, and its error, from its line on.
     */
    static Stream<Arguments> mistakes() {
        return Stream.of(
                arguments(
                        "a slot the model doesn't list",
                        """
                        block model: 1
                        parts:
                          - name: base
                            box: {from: [0, 0, 0], to: [16, 1, 16]}
                          - name: top
                            box: {from: [0, 1, 0], to: [16, 2, 16]}
                            slot: lid
                        """,
                        "5: part top: slot lid is not one of the model's slots"),
                arguments(
                        "a box whose corners are the wrong way round",
                        """
                        block model: 1
                        parts:
                          - name: flat
                            box: {from: [0, 4, 0], to: [16, 4, 16]}
                        """,
                        "3: part flat: "),
                arguments(
                        "a copy that lands outside the footprint",
                        """
                        block model: 1
                        parts:
                          - name: step
                            box: {from: [0, 0, 0], to: [4, 4, 4]}
                            repeat: {count: 5, step: [4, 0, 0]}
                        """,
                        "3: part step.4: "),
                arguments(
                        "a division that isn't exact",
                        """
                        block model: 1
                        parameters:
                          half: 5
                        parts:
                          - name: slab
                            box: {from: [0, 0, 0], to: [16, "half / 2", 16]}
                        """,
                        "5: part slab: "),
                arguments(
                        "two variants making one mesh",
                        """
                        block model: 1
                        variants:
                          size: [1, 2]
                          color: [3, 4]
                        name: pot_{size}
                        parts:
                          - name: pot
                            box: {from: [4, 0, 4], to: [12, "size * 4", 12]}
                        """,
                        "1: variants {size=1, color=3} and {size=1, color=4} both make pot_1"),
                arguments(
                        "a key a part can't have",
                        """
                        block model: 1
                        parts:
                          - name: base
                            box: {from: [0, 0, 0], to: [16, 1, 16]}
                            colour: red
                        """,
                        "5: part base can't have colour"));
    }

    /** A mistake fails the build, naming its line and its part. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("mistakes")
    void testMistake(String what, String text, String expected, @TempDir Path folder)
            throws IOException {
        final Path recipes = Files.createDirectories(folder.resolve("recipes"));
        Files.writeString(recipes.resolve("broken.model.yml"), text);
        final Run run = build(recipes.toString(), folder.resolve("out").toString());
        assertEquals(1, run.code(), run.out() + run.err());
        assertTrue(
                run.err().startsWith("broken.model.yml:" + expected),
                "expected broken.model.yml:" + expected + " but got " + run.err());
    }

    /** Building again writes nothing; a check passes until a recipe changes. */
    @Test
    void testRebuildAndCheck(@TempDir Path folder) throws IOException {
        final Path recipes = Files.createDirectories(folder.resolve("recipes/furniture"));
        for (int i = 0; i < 20; ++i) {
            Files.writeString(
                    recipes.resolve("block" + i + RecipeCompiler.SUFFIX),
                    "block model: 1\nparts:\n  - name: body\n    box: {from: [0, 0, 0], to: [16, "
                            + (i % 16 + 1)
                            + ", 16]}\n");
        }
        final String in = folder.resolve("recipes").toString();
        final String out = folder.resolve("out").toString();
        final Run first = build(in, out);
        assertEquals(0, first.code(), first.err());
        assertTrue(first.out().contains("20 written"), first.out());
        assertTrue(Files.isRegularFile(folder.resolve("out/furniture/block7.ika")));
        final Run second = build(in, out);
        assertEquals(0, second.code(), second.err());
        assertTrue(second.out().contains("0 written, 20 unchanged"), second.out());
        assertEquals(0, build(BuildModels.CHECK, in, out).code());
        Files.writeString(
                recipes.resolve("block3" + RecipeCompiler.SUFFIX),
                "block model: 1\n"
                        + "parts:\n"
                        + "  - name: body\n"
                        + "    box: {from: [0, 0, 0], to: [16, 9, 16]}\n");
        final Run check = build(BuildModels.CHECK, in, out);
        assertEquals(1, check.code());
        assertTrue(check.err().contains("block3.ika"), check.err());
        assertFalse(check.err().contains("block4.ika"), check.err());
        final Run one = build(in, out, "block3");
        assertTrue(one.out().contains("1 written, 0 unchanged"), one.out());
    }

    /** The report gives sizes, slots and collision boxes. */
    @Test
    void testReport(@TempDir Path folder) throws IOException {
        final Path recipes = Files.createDirectories(folder.resolve("recipes"));
        Files.writeString(recipes.resolve(CHAIR), recipe(CHAIR));
        final Run run = build(recipes.toString(), folder.resolve("out").toString());
        assertEquals(0, run.code(), run.err());
        assertTrue(run.out().contains("Wrote chair.ika from chair.model.yml"), run.out());
        assertTrue(run.out().contains("slots frame "), run.out());
        assertTrue(run.out().contains("collision [0, 0, 0]: [2, 0, 2] to [14, 16, 14]"), run.out());
        assertTrue(
                run.out().contains("collision [0, 1, 0]: [3, 16, 11] to [13, 22, 13]"), run.out());
    }

    /** Bad arguments give 2. */
    @Test
    void testUsage() {
        assertEquals(2, build().code());
        assertEquals(2, build("--fast", "a", "b").code());
        assertEquals(2, build("no such folder", "b").code());
    }
}
