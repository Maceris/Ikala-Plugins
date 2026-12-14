package com.ikalagaming.converter.modelgraph;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.converter.modelgraph.export.ModelExport;
import com.ikalagaming.converter.modelgraph.mesh.BuiltMesh;
import com.ikalagaming.converter.modelgraph.mesh.ModelMesher;
import com.ikalagaming.converter.modelgraph.recipe.ModelEvaluator;
import com.ikalagaming.converter.modelgraph.recipe.ModelLibrary;
import com.ikalagaming.converter.modelgraph.recipe.RecipeCompiler;
import com.ikalagaming.converter.scene.ImportedScene;
import com.ikalagaming.converter.scene.PreviewShapes;
import com.ikalagaming.converter.workbench.ModelSketch;
import com.ikalagaming.graphics.asset.SlotSection;
import com.ikalagaming.graphics.graph.MeshData;
import com.ikalagaming.graphics.ui.graph.model.Graph;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tests model graph files: writing and reading them, building them as the recipes they came from
 * build, and the editor's previews of their models.
 */
class ModelGraphFileTest {
    /** Where the example recipes are. */
    private static final String RECIPES = "fixtures/modelgraph/recipes/";

    /** The examples, relative to {@link #RECIPES}. */
    private static final List<String> EXAMPLES =
            List.of(
                    "berry_bush.model.yml",
                    "chair.model.yml",
                    "ladder.model.yml",
                    "shared/chair.model.yml",
                    "shared/desk.model.yml",
                    "shared/ladder.model.yml",
                    "shared/lamp.model.yml",
                    "shared/stairs.model.yml");

    /** The source name both builds of an example are encoded with, so only the meshes differ. */
    private static final String SOURCE = "example";

    /** The node types. */
    private final ModelLibrary library = new ModelLibrary();

    /**
     * Read a fixture.
     *
     * @param path Its path under the fixtures.
     * @return Its text.
     */
    private static String fixture(String path) {
        try (InputStream in = ModelGraphFileTest.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new UncheckedIOException(new IOException("no " + path));
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Compile an example recipe, reading its includes beside it.
     *
     * @param example The example, relative to {@link #RECIPES}.
     * @return The compiled graph.
     */
    private RecipeCompiler.Compiled compile(String example) {
        final int slash = example.lastIndexOf('/');
        final String folder = RECIPES + example.substring(0, slash + 1);
        return RecipeCompiler.compile(
                library,
                fixture(RECIPES + example),
                example.substring(slash + 1),
                include -> fixture(folder + include));
    }

    /**
     * Encode every model of a graph.
     *
     * @param graph The graph.
     * @param defaultName Its meshes' default name.
     * @return Each model's name and encoded mesh.
     */
    private Map<String, java.nio.ByteBuffer> encode(Graph graph, String defaultName) {
        final Map<String, java.nio.ByteBuffer> out = new LinkedHashMap<>();
        for (ModelEvaluator.Model model :
                new ModelEvaluator(library).evaluate(graph, defaultName)) {
            out.put(
                    model.name(),
                    ModelExport.encode(
                            ModelMesher.build(model.parts(), model.slots()), SOURCE, "1"));
        }
        return out;
    }

    /** Each example saved as a graph and read back builds byte for byte the meshes it did. */
    @Test
    void testExamplesBuildTheSame() {
        for (String example : EXAMPLES) {
            final RecipeCompiler.Compiled recipe = compile(example);
            final String text = ModelGraphFile.write(recipe.graph(), Map.of());
            final String fileName = recipe.defaultName() + ModelGraphFile.SUFFIX;
            final RecipeCompiler.Compiled graph = ModelGraphFile.compile(library, text, fileName);
            assertEquals(recipe.defaultName(), graph.defaultName(), example);
            final Map<String, java.nio.ByteBuffer> before =
                    encode(recipe.graph(), recipe.defaultName());
            final Map<String, java.nio.ByteBuffer> after =
                    encode(graph.graph(), graph.defaultName());
            assertFalse(before.isEmpty(), example);
            assertEquals(before, after, example);
            // Saving again changes nothing
            assertEquals(text, ModelGraphFile.write(graph.graph(), Map.of()), example);
        }
    }

    /**
     * A format 1 file, whose output took parts, is read with Merge on grid before a block output,
     * builds as it did, and is saved as format 2.
     */
    @Test
    void testFormatOneUpgrades() {
        final String old =
                """
                model graph: 1
                nodes:
                  box1:
                    type: model/box
                    version: 1
                    at: [0, 0]
                    set:
                      from: '0, 0, 0'
                      name: slab
                      to: '16, 8, 16'
                  merge:
                    type: model/join
                    version: 1
                    at: [160, 0]
                  output1:
                    type: model/output
                    version: 1
                    at: [320, 0]
                    set:
                      name: slab
                links:
                  - box1.parts > merge.first
                  - merge.parts > output1.parts
                """;
        final ModelGraphFile.Read read = ModelGraphFile.read(library, old);
        assertTrue(read.problems().isEmpty(), read.problems().toString());
        final Graph graph = read.graph();
        final Graph.Node output = graph.node("output1");
        assertEquals(ModelLibrary.OUTPUT, output.getType());
        // The join already holds the ID merge, so the new node takes the next
        assertEquals(ModelLibrary.MERGE, graph.node("merge1").getType());
        assertEquals("merge1", graph.linkInto("output1", ModelLibrary.MESH).fromNode());
        assertEquals("merge", graph.linkInto("merge1", ModelLibrary.PARTS).fromNode());
        final List<ModelEvaluator.Model> models = new ModelEvaluator(library).evaluate(graph, "x");
        assertEquals(1, models.size());
        assertEquals("slab", models.getFirst().name());
        assertEquals(12, models.getFirst().mesh().triangles());
        final String saved = ModelGraphFile.write(graph, Map.of());
        assertTrue(saved.startsWith(ModelGraphFile.FORMAT_KEY + ": 2\n"), saved);
        final ModelGraphFile.Read again = ModelGraphFile.read(library, saved);
        assertTrue(again.problems().isEmpty(), again.problems().toString());
        assertEquals(saved, ModelGraphFile.write(again.graph(), Map.of()));
    }

    /** The preview picks are kept, quotes and all, in order. */
    @Test
    void testPreviewRoundTrip() {
        final Map<String, String> picks = new LinkedHashMap<>();
        picks.put("stem", "bark.texgraph.yml");
        picks.put("leaf", "../leaves/it's green.material.yml");
        picks.put("berry: red", "berry.texgraph.yml");
        final String text = ModelGraphFile.write(compile(EXAMPLES.getFirst()).graph(), picks);
        final ModelGraphFile.Read read = ModelGraphFile.read(library, text);
        assertTrue(read.problems().isEmpty(), read.problems().toString());
        assertEquals(List.copyOf(picks.entrySet()), List.copyOf(read.preview().entrySet()));
        assertEquals(text, ModelGraphFile.write(read.graph(), read.preview()));
    }

    /** Names drop either suffix. */
    @Test
    void testStem() {
        assertEquals("chair", ModelGraphFile.stem("chair" + ModelGraphFile.SUFFIX));
        assertEquals("chair", ModelGraphFile.stem("chair" + RecipeCompiler.SUFFIX));
        assertEquals("chair.yml", ModelGraphFile.stem("chair.yml"));
    }

    /** A recipe or other YAML isn't a model graph; unknown node types are refused. */
    @Test
    void testRefused() {
        assertThrows(
                IllegalArgumentException.class,
                () -> ModelGraphFile.read(library, fixture(RECIPES + "chair.model.yml")));
        final String text =
                ModelGraphFile.write(compile("chair.model.yml").graph(), Map.of())
                        .replace(ModelLibrary.BOX, "model/no-such-shape");
        assertThrows(
                IllegalArgumentException.class,
                () -> ModelGraphFile.compile(library, text, "x" + ModelGraphFile.SUFFIX));
        final ModelGraphFile.Read newer =
                ModelGraphFile.read(
                        library,
                        ModelGraphFile.write(compile("chair.model.yml").graph(), Map.of())
                                .replace(
                                        ModelGraphFile.FORMAT_KEY + ": " + ModelGraphFile.FORMAT,
                                        ModelGraphFile.FORMAT_KEY + ": 99"));
        assertEquals(1, newer.problems().size(), newer.problems().toString());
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

    /** The build reads model graph files beside recipes, and names a broken one. */
    @Test
    void testBuild(@TempDir Path folder) throws IOException {
        final Path recipes = Files.createDirectories(folder.resolve("recipes"));
        Files.writeString(
                recipes.resolve("seat" + ModelGraphFile.SUFFIX),
                ModelGraphFile.write(
                        compile("chair.model.yml").graph(), Map.of("frame", "wood.texgraph.yml")));
        Files.writeString(
                recipes.resolve("berry_bush.model.yml"), fixture(RECIPES + "berry_bush.model.yml"));
        final Run run = build(recipes.toString(), folder.resolve("out").toString());
        assertEquals(0, run.code(), run.err());
        assertTrue(run.out().contains("seat.ika from seat" + ModelGraphFile.SUFFIX), run.out());
        assertTrue(Files.isRegularFile(folder.resolve("out/seat.ika")));
        assertTrue(Files.isRegularFile(folder.resolve("out/berry_bush_3.ika")));

        Files.writeString(recipes.resolve("broken" + ModelGraphFile.SUFFIX), "model graph: [");
        final Run broken = build(recipes.toString(), folder.resolve("out").toString());
        assertEquals(1, broken.code(), broken.out() + broken.err());
        assertTrue(
                broken.err().startsWith("broken" + ModelGraphFile.SUFFIX + ":1: "), broken.err());
    }

    /** Evaluating with a variant last keeps the models' order, and each node keeps its parts. */
    @Test
    void testVariantLast() {
        final RecipeCompiler.Compiled recipe = compile("berry_bush.model.yml");
        final ModelEvaluator evaluator = new ModelEvaluator(library);
        final List<String> names =
                evaluator.evaluate(recipe.graph(), recipe.defaultName()).stream()
                        .map(ModelEvaluator.Model::name)
                        .toList();
        assertEquals(4, names.size());
        final List<ModelEvaluator.Model> last =
                evaluator.evaluate(recipe.graph(), recipe.defaultName(), 1);
        assertEquals(names, last.stream().map(ModelEvaluator.Model::name).toList());
        for (Map.Entry<String, String> part : recipe.nodeParts().entrySet()) {
            assertNotNull(evaluator.cached(part.getKey()), part.getValue());
        }
        evaluator.clear();
        assertNull(evaluator.cached(recipe.nodeParts().keySet().iterator().next()));
    }

    /**
     * Mesh an example's first model.
     *
     * @param example The example.
     * @return Its mesh.
     */
    private BuiltMesh mesh(String example) {
        final RecipeCompiler.Compiled recipe = compile(example);
        final ModelEvaluator.Model model =
                new ModelEvaluator(library)
                        .evaluate(recipe.graph(), recipe.defaultName())
                        .getFirst();
        return ModelMesher.build(model.parts(), model.slots());
    }

    /** The 3D preview has a mesh per slot with triangles, named after it, and none lost. */
    @Test
    void testSlotScene() {
        final BuiltMesh built = mesh("berry_bush.model.yml");
        final ImportedScene scene = PreviewShapes.slotScene("bush", built.mesh(), built.slots());
        final List<String> filled =
                built.slots().stream()
                        .filter(slot -> slot.triangleCount() > 0)
                        .map(SlotSection.Slot::name)
                        .toList();
        final List<ImportedScene.Mesh> slotMeshes =
                scene.meshes().stream().filter(mesh -> filled.contains(mesh.name())).toList();
        assertEquals(filled, slotMeshes.stream().map(ImportedScene.Mesh::name).toList());
        assertEquals(
                built.triangles(),
                slotMeshes.stream().mapToInt(ImportedScene.Mesh::triangles).sum());
    }

    /** A run of triangles becomes a mesh of only the vertices it uses, the same triangles. */
    @Test
    void testTriangles() {
        final BuiltMesh built = mesh("chair.model.yml");
        final SlotSection.Slot slot = built.slots().getFirst();
        final MeshData part =
                PreviewShapes.triangles(built.mesh(), slot.firstTriangle(), slot.triangleCount());
        assertEquals(slot.triangleCount() * 3, part.getIndices().length);
        final float[] from = built.mesh().getVertexData();
        final float[] to = part.getVertexData();
        final int stride = MeshData.VERTEX_SIZE_IN_FLOATS;
        final java.util.Set<Integer> used = new java.util.HashSet<>();
        for (int i = 0; i < part.getIndices().length; ++i) {
            final int a = built.mesh().getIndices()[slot.firstTriangle() * 3 + i];
            final int b = part.getIndices()[i];
            used.add(b);
            assertArrayEquals(
                    Arrays.copyOfRange(from, a * stride, a * stride + stride),
                    Arrays.copyOfRange(to, b * stride, b * stride + stride),
                    "vertex " + i + " moved");
        }
        assertEquals(to.length / stride, used.size(), "unused vertices kept");
    }

    /** A node's picture is the same each time and shows something. */
    @Test
    void testSketch() {
        final BuiltMesh built = mesh("chair.model.yml");
        final int[] footprint = {1, 2, 1};
        final float[] first = ModelSketch.draw(built.mesh(), built.slots(), footprint, 32);
        final float[] again = ModelSketch.draw(built.mesh(), built.slots(), footprint, 32);
        assertArrayEquals(first, again);
        assertEquals(32 * 32 * 4, first.length);
        final float background = first[0];
        boolean drawn = false;
        for (int i = 0; i < first.length; i += 4) {
            drawn |= first[i] != background;
        }
        assertTrue(drawn);
    }
}
