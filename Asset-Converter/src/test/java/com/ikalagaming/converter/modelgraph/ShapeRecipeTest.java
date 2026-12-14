package com.ikalagaming.converter.modelgraph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.converter.modelgraph.grid.Box;
import com.ikalagaming.converter.modelgraph.grid.Part;
import com.ikalagaming.converter.modelgraph.grid.VoxelGrid;
import com.ikalagaming.converter.modelgraph.grid.Voxels;
import com.ikalagaming.converter.modelgraph.mesh.BuiltMesh;
import com.ikalagaming.converter.modelgraph.mesh.ModelMesher;
import com.ikalagaming.converter.modelgraph.recipe.ModelEvaluator;
import com.ikalagaming.converter.modelgraph.recipe.ModelLibrary;
import com.ikalagaming.converter.modelgraph.recipe.RecipeCompiler;
import com.ikalagaming.graphics.graph.MeshData;
import com.ikalagaming.graphics.ui.graph.model.Graph;

import org.joml.Vector3f;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Tests the shapes and recipe features past the basics: included parts, lathes, voxel operations,
 * seeded spots, map variants, clusters on finer grids, fields and the triangle budget.
 */
class ShapeRecipeTest {
    /** Where the example recipes sharing parts are. */
    private static final String SHARED = "fixtures/modelgraph/recipes/shared/";

    /** Floats in a vertex. */
    private static final int STRIDE = MeshData.VERTEX_SIZE_IN_FLOATS;

    /** Positions are on a 1/64 m grid, so this scale makes them whole numbers. */
    private static final float POSITION_SCALE = 1024;

    /** The node types. */
    private final ModelLibrary library = new ModelLibrary();

    /**
     * Read an example file.
     *
     * @param name Its file name.
     * @return Its text.
     */
    private static String shared(String name) {
        try (InputStream in =
                ShapeRecipeTest.class.getClassLoader().getResourceAsStream(SHARED + name)) {
            if (in == null) {
                throw new UncheckedIOException(new IOException("no " + name));
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Compile and evaluate a recipe, reading included files from the examples.
     *
     * @param name Its file name.
     * @param text Its text.
     * @return Its models.
     */
    private List<ModelEvaluator.Model> models(String name, String text) {
        final RecipeCompiler.Compiled compiled =
                RecipeCompiler.compile(library, text, name, ShapeRecipeTest::shared);
        return new ModelEvaluator(library).evaluate(compiled.graph(), compiled.defaultName());
    }

    /**
     * Compile and evaluate a recipe with one model.
     *
     * @param text Its text.
     * @return The model.
     */
    private ModelEvaluator.Model model(String text) {
        final List<ModelEvaluator.Model> models = models("test.model.yml", text);
        assertEquals(1, models.size());
        return models.getFirst();
    }

    /**
     * Mesh a model.
     *
     * @param model The model.
     * @return The mesh.
     */
    private static BuiltMesh mesh(ModelEvaluator.Model model) {
        return ModelMesher.build(model.parts(), model.slots());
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

    /**
     * A part's voxels.
     *
     * @param model The model.
     * @param name The part.
     * @return Its voxel grid.
     */
    private static VoxelGrid voxels(ModelEvaluator.Model model, String name) {
        return voxels(model.parts().parts(), name);
    }

    /**
     * A part's voxels.
     *
     * @param parts The parts.
     * @param name The part.
     * @return Its voxel grid.
     */
    private static VoxelGrid voxels(List<Part> parts, String name) {
        final Part part =
                parts.stream().filter(p -> p.name().equals(name)).findFirst().orElse(null);
        assertNotNull(part, name);
        return assertInstanceOf(VoxelGrid.class, part.shape(), "not voxels: " + part.shape());
    }

    /**
     * The parts a recipe merges on the grid, even when they make no mesh, like a field that keeps
     * nothing.
     *
     * @param text The recipe.
     * @return The parts going into its Merge on grid node.
     */
    private List<Part> parts(String text) {
        final RecipeCompiler.Compiled compiled =
                RecipeCompiler.compile(library, text, "test.model.yml", ShapeRecipeTest::shared);
        final ModelEvaluator evaluator = new ModelEvaluator(library);
        try {
            evaluator.evaluate(compiled.graph(), compiled.defaultName());
        } catch (ModelEvaluator.NodeFailure e) {
            // Merging nothing fails, but the parts were made first
        }
        for (Graph.Node node : compiled.graph().nodes()) {
            if (ModelLibrary.MERGE.equals(node.getType())) {
                final Graph.Link link = compiled.graph().linkInto(node.getId(), ModelLibrary.PARTS);
                final List<Part> parts = evaluator.cached(link.fromNode());
                assertNotNull(parts, "the parts weren't made");
                return parts;
            }
        }
        throw new AssertionError("no merge node");
    }

    /**
     * A vertex's position as a key.
     *
     * @param v The vertex data.
     * @param at The vertex's first float.
     * @return The key.
     */
    private static String position(float[] v, int at) {
        return Math.round(v[at] * POSITION_SCALE)
                + " "
                + Math.round(v[at + 1] * POSITION_SCALE)
                + " "
                + Math.round(v[at + 2] * POSITION_SCALE);
    }

    /**
     * Check a mesh is closed: every edge, by position, is used once each way. Also checks every
     * triangle winds counter-clockwise seen from where its normal points.
     *
     * @param mesh The mesh.
     */
    private static void assertWatertight(MeshData mesh) {
        assertWinding(mesh);
        final float[] v = mesh.getVertexData();
        final int[] indices = mesh.getIndices();
        final Map<String, Integer> edges = new HashMap<>();
        for (int t = 0; t < indices.length; t += 3) {
            for (int e = 0; e < 3; ++e) {
                final String a = position(v, indices[t + e] * STRIDE);
                final String b = position(v, indices[t + (e + 1) % 3] * STRIDE);
                edges.merge(a + " > " + b, 1, Integer::sum);
            }
        }
        for (Map.Entry<String, Integer> edge : edges.entrySet()) {
            final String[] ends = edge.getKey().split(" > ");
            assertEquals(
                    edge.getValue(),
                    edges.getOrDefault(ends[1] + " > " + ends[0], 0),
                    "edge " + edge.getKey() + " has no partner");
        }
    }

    /**
     * Check every triangle winds counter-clockwise seen from where its normal points.
     *
     * @param mesh The mesh.
     */
    private static void assertWinding(MeshData mesh) {
        final float[] v = mesh.getVertexData();
        final int[] indices = mesh.getIndices();
        for (int t = 0; t < indices.length; t += 3) {
            final int a = indices[t] * STRIDE;
            final int b = indices[t + 1] * STRIDE;
            final int c = indices[t + 2] * STRIDE;
            final Vector3f pa = new Vector3f(v[a], v[a + 1], v[a + 2]);
            final Vector3f ab = new Vector3f(v[b], v[b + 1], v[b + 2]).sub(pa);
            final Vector3f ac = new Vector3f(v[c], v[c + 1], v[c + 2]).sub(pa);
            final Vector3f normal = new Vector3f(v[a + 3], v[a + 4], v[a + 5]);
            assertTrue(
                    ab.cross(ac, new Vector3f()).dot(normal) > 0,
                    "triangle " + t / 3 + " winds against its normal");
        }
    }

    /**
     * A mesh's surface area.
     *
     * @param mesh The mesh.
     * @return The area in square meters.
     */
    private static double area(MeshData mesh) {
        final float[] v = mesh.getVertexData();
        final int[] indices = mesh.getIndices();
        double area = 0;
        for (int t = 0; t < indices.length; t += 3) {
            final int a = indices[t] * STRIDE;
            final int b = indices[t + 1] * STRIDE;
            final int c = indices[t + 2] * STRIDE;
            final Vector3f pa = new Vector3f(v[a], v[a + 1], v[a + 2]);
            final Vector3f ab = new Vector3f(v[b], v[b + 1], v[b + 2]).sub(pa);
            final Vector3f ac = new Vector3f(v[c], v[c + 1], v[c + 2]).sub(pa);
            area += ab.cross(ac, new Vector3f()).length() / 2.0;
        }
        return area;
    }

    /** Four recipes share one file's parts and parameters; a part's own shape replaces one. */
    @Test
    void testIncludes() {
        final ModelEvaluator.Model chair =
                models("chair.model.yml", shared("chair.model.yml")).getFirst();
        assertEquals(List.of("leg", "leg.x", "leg.z", "leg.xz", "seat"), names(chair));
        assertEquals(Box.steps(12, 0, 12, 14, 8, 14), chair.parts().get("leg.xz").shape());
        final ModelEvaluator.Model desk =
                models("desk.model.yml", shared("desk.model.yml")).getFirst();
        assertEquals(Box.steps(1, 0, 1, 3, 12, 3), desk.parts().get("leg").shape());
        assertEquals(Box.steps(13, 0, 13, 15, 12, 15), desk.parts().get("leg.xz").shape());
        final ModelEvaluator.Model ladder =
                models("ladder.model.yml", shared("ladder.model.yml")).getFirst();
        assertEquals(
                List.of("rail", "rail.x", "rung", "rung.1", "rung.2", "rung.3"), names(ladder));
        assertEquals(Box.steps(3, 14, 7, 13, 15, 9), ladder.parts().get("rung.3").shape());
        final ModelEvaluator.Model lamp =
                models("lamp.model.yml", shared("lamp.model.yml")).getFirst();
        assertEquals(List.of("body", "shade"), names(lamp));
        for (ModelEvaluator.Model model : List.of(chair, desk, ladder, lamp)) {
            final BuiltMesh mesh = mesh(model);
            assertTrue(mesh.warnings().isEmpty(), mesh.warnings().toString());
            assertWinding(mesh.mesh());
        }
    }

    /** A lathe is closed, on its half-step grid, and its hollow shade is a ring. */
    @Test
    void testLathe() {
        final ModelEvaluator.Model lamp =
                models("lamp.model.yml", shared("lamp.model.yml")).getFirst();
        final BuiltMesh mesh = mesh(lamp);
        assertWatertight(mesh.mesh());
        assertEquals(0, mesh.offGrid());
        // Half steps: 1/32 m
        assertEquals(2, mesh.finestStep());
        final VoxelGrid shade = voxels(lamp, "shade");
        // Nothing in the middle of the shade
        assertEquals(0, shade.get(shade.count(0) / 2, 0, shade.count(2) / 2));
        assertTrue(shade.filledCount() > 0);
        final VoxelGrid body = voxels(lamp, "body");
        assertTrue(body.filledCount() > 0);
    }

    /** Subtracting leaves no faces inside; subtracting a part from itself leaves nothing. */
    @Test
    void testSubtract() {
        final ModelEvaluator.Model bowl =
                model(
                        """
                        block model: 1
                        parts:
                          - name: bowl
                            subtract:
                              - box: {from: [0, 0, 0], to: [16, 16, 16]}
                              - box: {from: [4, 8, 4], to: [12, 16, 12]}
                        """);
        final BuiltMesh mesh = mesh(bowl);
        assertWatertight(mesh.mesh());
        // The cube, less the hole's top, plus its four walls and floor
        assertEquals(6 - 0.25 + 4 * 0.25 + 0.25, area(mesh.mesh()), 1e-6);
        final String none =
                """
                block model: 1
                parts:
                  - name: gone
                    subtract:
                      - box: {from: [2, 0, 2], to: [14, 8, 14]}
                      - box: {from: [2, 0, 2], to: [14, 8, 14]}
                """;
        assertEquals(0, voxels(parts(none), "gone").filledCount());
        final ModelEvaluator.NodeFailure empty =
                assertThrows(ModelEvaluator.NodeFailure.class, () -> model(none));
        assertTrue(empty.getMessage().contains("no faces"), empty.getMessage());
    }

    /** Seeded spots keep the same order, so each stage's berries are all in the next. */
    @Test
    void testSeededSpots() {
        final List<ModelEvaluator.Model> stages =
                models(
                        "bush.model.yml",
                        """
block model: 1
slots: [berry]
variants:
  stage: [1, 2, 3]
name: bush_{stage}
parts:
  - name: berry
    spots:
      size: [1, 1, 1]
      at: [[2, 2, 2], [4, 6, 2], [6, 3, 9], [9, 9, 9], [12, 4, 3], [3, 12, 12]]
      count: "stage * 2"
      seed: 7
    slot: berry
""");
        assertEquals(3, stages.size());
        for (int i = 0; i < 3; ++i) {
            assertEquals(2 * (i + 1), names(stages.get(i)).size());
            if (i > 0) {
                assertTrue(
                        names(stages.get(i)).containsAll(names(stages.get(i - 1))),
                        names(stages.get(i)) + " lacks some of " + names(stages.get(i - 1)));
            }
        }
        final List<ModelEvaluator.Model> reseeded =
                models(
                        "bush.model.yml",
                        """
block model: 1
parts:
  - name: berry
    spots:
      size: [1, 1, 1]
      at: [[2, 2, 2], [4, 6, 2], [6, 3, 9], [9, 9, 9], [12, 4, 3], [3, 12, 12]]
      count: 2
      seed: 7
""");
        assertEquals(names(stages.getFirst()), names(reseeded.getFirst()));
    }

    /** Map variants make straight, inner and outer stairs, each closed. */
    @Test
    void testStairs() {
        final List<ModelEvaluator.Model> stairs =
                models("stairs.model.yml", shared("stairs.model.yml"));
        assertEquals(
                List.of("stairs_straight", "stairs_inner", "stairs_outer"),
                stairs.stream().map(ModelEvaluator.Model::name).toList());
        assertEquals(List.of("base", "step"), names(stairs.get(0)));
        assertEquals(List.of("base", "step", "side"), names(stairs.get(1)));
        assertEquals(Box.steps(8, 8, 8, 16, 16, 16), stairs.get(2).parts().get("step").shape());
        final double[] areas = new double[3];
        for (int i = 0; i < 3; ++i) {
            final BuiltMesh mesh = mesh(stairs.get(i));
            assertWatertight(mesh.mesh());
            areas[i] = area(mesh.mesh());
        }
        // Straight: a 1 m cube less a notch along an edge, which takes 1.5 m^2 and adds 1
        assertEquals(5.5, areas[0], 1e-6);
        // Inner: less a corner notch, which takes three quarter squares and adds three
        assertEquals(6, areas[1], 1e-6);
        // Outer: a slab of 4 m^2 and a half-meter cube of 1.5, less where they meet, twice
        assertEquals(5, areas[2], 1e-6);
    }

    /** A part mirrored only in one variant still winds counter-clockwise. */
    @Test
    void testMirroredVariantWinding() {
        final List<ModelEvaluator.Model> models =
                models(
                        "arm.model.yml",
                        """
                        block model: 1
                        variants:
                          hand:
                            left:
                            right:
                              parts:
                                - name: arm
                                  box: {from: [0, 4, 2], to: [3, 8, 6]}
                                  mirror: [x]
                        name: chair_{hand}
                        parts:
                          - name: seat
                            box: {from: [0, 0, 0], to: [16, 4, 16]}
                        """);
        assertEquals(List.of("seat"), names(models.get(0)));
        assertEquals(List.of("seat", "arm", "arm.x"), names(models.get(1)));
        assertEquals(Box.steps(13, 4, 2, 16, 8, 6), models.get(1).parts().get("arm.x").shape());
        for (ModelEvaluator.Model model : models) {
            assertWinding(mesh(model).mesh());
        }
    }

    /** A cluster on the 1/64 m grid stays on it, and a stem through it hides the faces it meets. */
    @Test
    void testFineCluster() {
        final String leaves =
                """
                  - name: leaves
                    cluster:
                      in: {from: [2, 4, 2], to: [14, 14, 14]}
                      count: 40
                      size: [1.25, 1.25, 1.25]
                      seed: 3
                      resolution: 4
                    slot: leaf
                """;
        final String stem =
                """
                  - name: stem
                    box: {from: [7, 0, 7], to: [9, 12, 9]}
                    slot: stem
                """;
        final String head = "block model: 1\nslots: [stem, leaf]\nparts:\n";
        final BuiltMesh both = mesh(model(head + stem + leaves));
        assertEquals(1, both.finestStep());
        assertEquals(0, both.offGrid());
        final double alone = area(mesh(model(head + leaves)).mesh());
        final double stemAlone = area(mesh(model(head + stem)).mesh());
        assertTrue(
                area(both.mesh()) < alone + stemAlone - 1e-6,
                "the stem hid nothing: " + area(both.mesh()) + " vs " + (alone + stemAlone));
    }

    /**
     * A field recipe of one part.
     *
     * @param field The field's settings, indented under it.
     * @return The recipe.
     */
    private static String fieldRecipe(String field) {
        return
                """
                block model: 1
                slots: [stone, moss]
                fields:
                  rock: {noise: gradient, size: 0.25, octaves: 3, seed: 4}
                  cracks: {noise: cells, size: 0.5, cells: edge}
                parts:
                  - name: rock
                    field:
                """
                + field.indent(6);
    }

    /** A field is the same every run and different with another seed. */
    @Test
    void testFieldSeeds() {
        final String settings =
                """
                in: {from: [0, 0, 0], to: [16, 12, 16]}
                value: "rock - py / 24"
                threshold: 0.3
                """;
        final VoxelGrid first = voxels(parts(fieldRecipe(settings + "seed: 1")), "rock");
        final VoxelGrid again = voxels(parts(fieldRecipe(settings + "seed: 1")), "rock");
        final VoxelGrid other = voxels(parts(fieldRecipe(settings + "seed: 2")), "rock");
        assertEquals(first, again);
        assertNotEquals(first, other);
        assertTrue(first.filledCount() > 0);
        assertTrue(first.filledCount() < 16 * 12 * 16);
        final VoxelGrid cracked =
                voxels(
                        model(
                                fieldRecipe(
                                        """
                                        in: {from: [0, 0, 0], to: [16, 16, 16]}
                                        value: "cracks"
                                        threshold: 0.1
                                        """)),
                        "rock");
        assertTrue(cracked.filledCount() > 0 && cracked.filledCount() < 16 * 16 * 16);
    }

    /** A field of {@code py < 8} is the bottom half's box. */
    @Test
    void testFieldBox() {
        final VoxelGrid half =
                voxels(
                        model(
                                fieldRecipe(
                                        """
                                        in: {from: [0, 0, 0], to: [16, 16, 16]}
                                        value: "py < 8"
                                        """)),
                        "rock");
        assertEquals(
                Voxels.of(Box.steps(0, 0, 0, 16, 8, 16), 1, Box.steps(0, 0, 0, 16, 16, 16), 1),
                half);
    }

    /** Which pieces a field keeps; loose voxels go and one-voxel holes fill. */
    @Test
    void testFieldCleanup() {
        final String layers =
                """
                in: {from: [0, 0, 0], to: [16, 16, 16]}
                value: "max(py < 2, (py > 8) * (py < 9))"
                """;
        assertEquals(768, voxels(parts(fieldRecipe(layers)), "rock").filledCount());
        assertEquals(
                512, voxels(parts(fieldRecipe(layers + "keep: grounded")), "rock").filledCount());
        assertEquals(
                512, voxels(parts(fieldRecipe(layers + "keep: largest")), "rock").filledCount());
        final String raised =
                """
                in: {from: [0, 0, 0], to: [16, 16, 16]}
                value: "(py > 8) * (py < 9)"
                keep: grounded
                """;
        assertEquals(0, voxels(parts(fieldRecipe(raised)), "rock").filledCount());
        // Two voxels touching only at a corner both go
        final String corner =
                """
in: {from: [0, 0, 0], to: [4, 4, 4]}
value: "(px < 1) * (py < 1) * (pz < 1) + (px > 1) * (px < 2) * (py > 1) * (py < 2) * (pz > 1) * (pz < 2)"
""";
        assertEquals(0, voxels(parts(fieldRecipe(corner)), "rock").filledCount());
        final String hole =
                """
                in: {from: [0, 0, 0], to: [8, 8, 8]}
                value: "1 - (px > 4) * (px < 5) * (py > 4) * (py < 5) * (pz > 4) * (pz < 5)"
                """;
        assertEquals(512, voxels(parts(fieldRecipe(hole)), "rock").filledCount());
    }

    /** Two overlapping spheres in one field are one closed piece. */
    @Test
    void testFieldSpheres() {
        final String spheres =
                """
in: {from: [0, 0, 0], to: [16, 16, 16]}
value: "max(0.2 - sqrt((x - 0.35)^2 + (y - 0.5)^2 + (z - 0.5)^2), 0.2 - sqrt((x - 0.65)^2 + (y - 0.5)^2 + (z - 0.5)^2))"
threshold: 0
""";
        final ModelEvaluator.Model all = model(fieldRecipe(spheres));
        final ModelEvaluator.Model largest = model(fieldRecipe(spheres + "keep: largest"));
        assertEquals(voxels(all, "rock").filledCount(), voxels(largest, "rock").filledCount());
        final ModelEvaluator.Model one =
                model(
                        fieldRecipe(
                                """
                                in: {from: [0, 0, 0], to: [16, 16, 16]}
                                value: "0.2 - sqrt((x - 0.35)^2 + (y - 0.5)^2 + (z - 0.5)^2)"
                                threshold: 0
                                """));
        assertTrue(voxels(all, "rock").filledCount() > voxels(one, "rock").filledCount());
        assertWatertight(mesh(all).mesh());
    }

    /** Paint picks slots per voxel by name; face slots paint a field's tops. */
    @Test
    void testFieldSlots() {
        final ModelEvaluator.Model painted =
                model(
                        fieldRecipe(
                                """
                                in: {from: [0, 0, 0], to: [16, 8, 16]}
                                value: "1"
                                paint: "py >= 6 ? moss : stone"
                                """));
        final VoxelGrid grid = voxels(painted, "rock");
        assertEquals(1, grid.get(0, 5, 0));
        assertEquals(2, grid.get(0, 6, 0));
        final BuiltMesh paintedMesh = mesh(painted);
        assertTrue(paintedMesh.slots().get(1).triangleCount() > 0);
        final String head =
                """
                block model: 1
                slots: [stone, moss]
                fields:
                  rock: {noise: gradient, size: 0.25, octaves: 2, seed: 9}
                parts:
                  - name: rock
                    slots: {+y: moss}
                    field:
                      in: {from: [0, 0, 0], to: [16, 12, 16]}
                      value: "rock - py / 24"
                      threshold: 0.3
                      keep: grounded
                """;
        final BuiltMesh mossy = mesh(model(head));
        assertEquals("moss", mossy.slots().get(1).name());
        assertTrue(mossy.slots().get(1).triangleCount() > 0);
        // Only tops are moss
        final float[] v = mossy.mesh().getVertexData();
        final int[] indices = mossy.mesh().getIndices();
        final int first = mossy.slots().get(1).firstTriangle();
        for (int t = first; t < first + mossy.slots().get(1).triangleCount(); ++t) {
            assertEquals(1f, v[indices[t * 3] * STRIDE + 4], "moss triangle " + t + " isn't a top");
        }
        assertWatertight(mossy.mesh());
    }

    /** A bad field formula names the part and where in the formula. */
    @Test
    void testFieldErrors() {
        final Exception error =
                assertThrows(
                        RuntimeException.class,
                        () ->
                                model(
                                        fieldRecipe(
                                                """
                                                in: {from: [0, 0, 0], to: [16, 16, 16]}
                                                value: "rock + lichen"
                                                """)));
        assertTrue(error.getMessage().contains("No variable called lichen"), error.getMessage());
        final String negative =
                fieldRecipe(
                                """
                                in: {from: [0, 0, 0], to: [16, 16, 16]}
                                value: "rock"
                                """)
                        .replace("octaves: 3", "octaves: 2, persistence: -1");
        final Exception persistence =
                assertThrows(RuntimeException.class, () -> mesh(model(negative)));
        assertTrue(
                persistence.getMessage().contains("persistence is 0 or more"),
                persistence.getMessage());
    }

    /** A mesh over its budget warns, naming the parts that cost most. */
    @Test
    void testBudget(@TempDir Path folder) throws IOException {
        final Path recipes = Files.createDirectories(folder.resolve("recipes"));
        Files.writeString(
                recipes.resolve("posts.model.yml"),
                """
                block model: 1
                budget: 30
                parts:
                  - name: base
                    box: {from: [0, 0, 0], to: [16, 1, 16]}
                  - name: post
                    box: {from: [2, 1, 2], to: [3, 9, 3]}
                    array: {count: [3, 1, 3], step: [5, 0, 5]}
                """);
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final ByteArrayOutputStream err = new ByteArrayOutputStream();
        final int code =
                BuildModels.run(
                        List.of(recipes.toString(), folder.resolve("out").toString()),
                        new PrintStream(out, true, StandardCharsets.UTF_8),
                        new PrintStream(err, true, StandardCharsets.UTF_8));
        final String printed = out.toString(StandardCharsets.UTF_8);
        assertEquals(0, code, err.toString(StandardCharsets.UTF_8));
        assertTrue(printed.contains("over the budget of 30"), printed);
        assertTrue(printed.contains("the most are in base ("), printed);
        assertTrue(printed.contains("grid 1/16 m"), printed);
    }
}
