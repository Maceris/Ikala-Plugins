package com.ikalagaming.converter.modelgraph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.converter.modelgraph.grid.Box;
import com.ikalagaming.converter.modelgraph.grid.GridException;
import com.ikalagaming.converter.modelgraph.grid.Part;
import com.ikalagaming.converter.modelgraph.grid.Round;
import com.ikalagaming.converter.modelgraph.grid.Transform;
import com.ikalagaming.converter.modelgraph.grid.Vec;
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

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;

/**
 * Tests the recipe features that make authoring easier: variant part names scoped to their value,
 * replacing and removing base parts, joins of many inputs, smooth round lathes, and preview
 * pictures.
 */
class AuthoringRecipeTest {
    /** Floats in a vertex. */
    private static final int STRIDE = MeshData.VERTEX_SIZE_IN_FLOATS;

    /** Positions rounded to this many parts of a meter to compare them. */
    private static final float POSITION_SCALE = 1 << 16;

    /** A fence whose values reuse part names, replace the post and remove it. */
    private static final String FENCE =
            """
            block model: 1
            slots: [wood]
            name: fence_{form}
            variants:
              form:
                post: {}
                end:
                  parts:
                  - {name: north_low, box: {from: [7, 6, 0], to: [9, 8, 6]}}
                  - {name: north_high, box: {from: [7, 12, 0], to: [9, 14, 6]}}
                straight:
                  parts:
                  - {name: north_low, box: {from: [7, 6, 0], to: [9, 8, 6]}}
                  - {name: south_low, box: {from: [7, 6, 10], to: [9, 8, 16]}}
                  - {name: post, box: {from: [6, 0, 6], to: [10, 12, 10]}}
                gap:
                  remove: [post]
                  parts:
                  - {name: rail, box: {from: [7, 6, 0], to: [9, 8, 16]}}
            parts:
              - name: post
                box: {from: [6, 0, 6], to: [10, 16, 10]}
              - name: cap
                box: {from: [5, 14, 5], to: [11, 16, 11]}
                if: form != gap
            """;

    /** A barrel of smooth staves and hoops in two slots. */
    private static final String BARREL =
            """
            block model: 1
            slots: [staves, hoops]
            parts:
              - name: staves
                lathe:
                  center: [8, 8]
                  sides: 16
                  layers:
                    - {from: 0, to: 2, radius: 5}
                    - {from: 3, to: 13, radius: 6}
                    - {from: 14, to: 16, radius: 5}
                slot: staves
              - name: hoops
                lathe:
                  center: [8, 8]
                  sides: 16
                  layers:
                    - {from: 2, to: 3, radius: 6}
                    - {from: 13, to: 14, radius: 6}
                slot: hoops
            """;

    /** The node types. */
    private final ModelLibrary library = new ModelLibrary();

    /**
     * Compile and evaluate a recipe.
     *
     * @param text Its text.
     * @return Its models, by name.
     */
    private Map<String, ModelEvaluator.Model> models(String text) {
        final RecipeCompiler.Compiled compiled =
                RecipeCompiler.compile(library, text, "test.model.yml");
        final Map<String, ModelEvaluator.Model> out = new HashMap<>();
        for (ModelEvaluator.Model model :
                new ModelEvaluator(library).evaluate(compiled.graph(), compiled.defaultName())) {
            out.put(model.name(), model);
        }
        return out;
    }

    /**
     * A recipe's only model.
     *
     * @param text Its text.
     * @return The model.
     */
    private ModelEvaluator.Model model(String text) {
        final Map<String, ModelEvaluator.Model> models = models(text);
        assertEquals(1, models.size());
        return models.values().iterator().next();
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
     * Mesh a model.
     *
     * @param model The model.
     * @return The mesh.
     */
    private static BuiltMesh mesh(ModelEvaluator.Model model) {
        return ModelMesher.build(model.parts(), model.slots());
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
     * Check a mesh is closed, every edge used once each way, and that each triangle winds
     * counter-clockwise seen from where its vertices' normals point on average.
     *
     * @param mesh The mesh.
     */
    private static void assertWatertight(MeshData mesh) {
        final float[] v = mesh.getVertexData();
        final int[] indices = mesh.getIndices();
        final Map<String, Integer> edges = new HashMap<>();
        for (int t = 0; t < indices.length; t += 3) {
            final Vector3f normal = new Vector3f();
            for (int e = 0; e < 3; ++e) {
                final int at = indices[t + e] * STRIDE;
                normal.add(v[at + 3], v[at + 4], v[at + 5]);
                final String a = position(v, at);
                final String b = position(v, indices[t + (e + 1) % 3] * STRIDE);
                edges.merge(a + " > " + b, 1, Integer::sum);
            }
            final int a = indices[t] * STRIDE;
            final int b = indices[t + 1] * STRIDE;
            final int c = indices[t + 2] * STRIDE;
            final Vector3f pa = new Vector3f(v[a], v[a + 1], v[a + 2]);
            final Vector3f ab = new Vector3f(v[b], v[b + 1], v[b + 2]).sub(pa);
            final Vector3f ac = new Vector3f(v[c], v[c + 1], v[c + 2]).sub(pa);
            assertTrue(
                    ab.cross(ac, new Vector3f()).dot(normal) > 0,
                    "triangle " + t / 3 + " winds against its normals");
        }
        for (Map.Entry<String, Integer> edge : edges.entrySet()) {
            final String[] ends = edge.getKey().split(" > ");
            assertEquals(
                    edge.getValue(),
                    edges.getOrDefault(ends[1] + " > " + ends[0], 0),
                    "edge " + edge.getKey() + " has no partner");
        }
    }

    /** Each value's parts have names of their own, which other values may use too. */
    @Test
    void testVariantNamesAreScoped() {
        final Map<String, ModelEvaluator.Model> fences = models(FENCE);
        assertEquals(4, fences.size());
        assertEquals(List.of("post", "cap"), names(fences.get("fence_post")));
        assertEquals(
                List.of("post", "cap", "north_low", "north_high"), names(fences.get("fence_end")));
        assertTrue(names(fences.get("fence_straight")).contains("north_low"));
    }

    /** A value's top-level part named like a base part replaces it; remove leaves one out. */
    @Test
    void testVariantReplacesAndRemoves() {
        final Map<String, ModelEvaluator.Model> fences = models(FENCE);
        final ModelEvaluator.Model straight = fences.get("fence_straight");
        assertEquals(List.of("cap", "north_low", "south_low", "post"), names(straight));
        final Part post = straight.parts().get("post");
        assertEquals(12 * 4, post.shape().bounds().high().y(), "The value's own, shorter post");
        assertEquals(
                16 * 4,
                fences.get("fence_end").parts().get("post").shape().bounds().high().y(),
                "Other values keep the base post");
        assertEquals(List.of("rail"), names(fences.get("fence_gap")));
    }

    /** Names clash within a value, nested names can't replace, and removing needs a base part. */
    @Test
    void testVariantNameErrors() {
        final RecipeCompiler.RecipeException twice =
                assertThrows(
                        RecipeCompiler.RecipeException.class,
                        () ->
                                models(
                                        FENCE.replace(
                                                "{name: north_high, box",
                                                "{name: north_low, box")));
        assertTrue(twice.getMessage().contains("of form: end"), twice.getMessage());
        final RecipeCompiler.RecipeException removed =
                assertThrows(
                        RecipeCompiler.RecipeException.class,
                        () -> models(FENCE.replace("remove: [post]", "remove: [pole]")));
        assertTrue(removed.getMessage().contains("removes pole"), removed.getMessage());
        assertEquals(17, removed.line());
        final String nested =
                """
                block model: 1
                variants:
                  form:
                    a:
                      parts:
                      - name: g
                        group:
                        - {name: leg, box: {from: [0, 0, 0], to: [1, 1, 1]}}
                    b: {}
                parts:
                  - name: base
                    group:
                    - {name: leg, box: {from: [0, 0, 0], to: [2, 2, 2]}}
                """;
        final RecipeCompiler.RecipeException clash =
                assertThrows(RecipeCompiler.RecipeException.class, () -> models(nested));
        assertTrue(clash.getMessage().contains("only a top-level part"), clash.getMessage());
    }

    /** A join takes eight inputs in order; the compiler joins parts with as few as it can. */
    @Test
    void testJoinOfManyInputs() {
        final StringBuilder text = new StringBuilder("block model: 1\nparts:\n");
        for (int i = 0; i < 10; ++i) {
            text.append("  - {name: p")
                    .append(i)
                    .append(", box: {from: [")
                    .append(i)
                    .append(", 0, 0], to: [")
                    .append(i + 1)
                    .append(", 1, 1]}}\n");
        }
        final RecipeCompiler.Compiled compiled =
                RecipeCompiler.compile(library, text.toString(), "test.model.yml");
        final long joins =
                compiled.graph().nodes().stream()
                        .map(Graph.Node::getType)
                        .filter(ModelLibrary.JOIN::equals)
                        .count();
        assertEquals(2, joins, "Eight inputs, then the first join and two more");
        final ModelEvaluator.Model model =
                new ModelEvaluator(library)
                        .evaluate(compiled.graph(), compiled.defaultName())
                        .getFirst();
        assertEquals(
                List.of("p0", "p1", "p2", "p3", "p4", "p5", "p6", "p7", "p8", "p9"), names(model));
    }

    /** A lathe with sides is smooth: no stairs, nothing off the grid by mistake, and closed. */
    @Test
    void testRoundLathe() {
        final ModelEvaluator.Model barrel = model(BARREL);
        assertInstanceOf(Round.class, barrel.parts().get("staves").shape());
        final BuiltMesh mesh = mesh(barrel);
        // Staves: 3 bands of 32, discs of 14 at each end; hoops: 2 bands of 32, each with one
        // ring of 32 where it stands out of the narrower staves
        assertEquals(3 * 32 + 2 * 14, mesh.slots().get(0).triangleCount());
        assertEquals(2 * 32 + 2 * 32, mesh.slots().get(1).triangleCount());
        assertEquals(0, mesh.offGrid(), "Round vertices are off the grid by design");
        assertWatertight(mesh.mesh());
        // The flat sides facing along the axes lie on the layers' boxes
        assertEquals(2 / 16f, mesh.mesh().getAabbMin().x, 1e-6f);
        assertEquals(14 / 16f, mesh.mesh().getAabbMax().z, 1e-6f);
        // Fewer triangles than the voxel lathe of the same layers
        final BuiltMesh voxels = mesh(model(BARREL.replace("      sides: 16\n", "")));
        assertTrue(mesh.triangles() < voxels.triangles(), mesh.triangles() + " smooth");
    }

    /** Touching layers of one radius and slot join; a hollow lathe is closed too. */
    @Test
    void testRoundMergesAndHollows() {
        final String column =
                """
                block model: 1
                parts:
                  - name: low
                    lathe: {center: [8, 8], sides: 8, layers: [{from: 0, to: 4, radius: 4}]}
                  - name: high
                    lathe: {center: [8, 8], sides: 8, layers: [{from: 4, to: 16, radius: 4}]}
                """;
        final BuiltMesh joined = mesh(model(column));
        assertEquals(8 * 2 + 2 * 6, joined.triangles(), "One band and two caps");
        assertWatertight(joined.mesh());
        final BuiltMesh hollow =
                mesh(model(column.replace("sides: 8, layers", "sides: 8, wall: 1, layers")));
        assertEquals(8 * 2 * 2 + 2 * 8 * 2, hollow.triangles(), "Two sides and two rings");
        assertWatertight(hollow.mesh());
    }

    /** A lathe about another axis, turned and mirrored copies, stay closed and outward. */
    @Test
    void testRoundAxesAndCopies() {
        final String log =
                """
                block model: 1
                parts:
                  - name: log
                    lathe:
                      center: [8, 8]
                      sides: 12
                      axis: x
                      layers: [{from: 0, to: 16, radius: 6}]
                  - name: peg
                    lathe:
                      center: [3, 3]
                      sides: 8
                      layers: [{from: 0, to: 4, radius: 1}]
                    mirror: [x, z]
                    turn: 5
                """;
        final ModelEvaluator.Model model = model(log);
        final Round round = (Round) model.parts().get("log").shape();
        assertEquals(0, round.axis());
        assertWatertight(mesh(model).mesh());
        final Round turned =
                round.transformed(Transform.turn(5).then(Transform.mirror(true, false, false)));
        assertEquals(round.layers().size(), turned.layers().size());
    }

    /** Side counts, overlaps and voxel operations on round shapes are errors. */
    @Test
    void testRoundErrors() {
        assertThrows(
                GridException.class,
                () -> new Round(1, List.of(new Box(Vec.ZERO, new Vec(4, 4, 4))), 0, 6));
        assertThrows(
                GridException.class,
                () -> new Round(1, List.of(new Box(Vec.ZERO, new Vec(4, 4, 8))), 0, 8),
                "Not square across the axis");
        final String overlapping =
                """
                block model: 1
                parts:
                  - name: a
                    lathe: {center: [8, 8], sides: 8, layers: [{from: 0, to: 8, radius: 4}]}
                  - name: b
                    lathe: {center: [8, 8], sides: 8, layers: [{from: 4, to: 16, radius: 3}]}
                """;
        final ModelEvaluator.NodeFailure overlap =
                assertThrows(ModelEvaluator.NodeFailure.class, () -> model(overlapping));
        assertTrue(overlap.getMessage().contains("overlaps round part a"), overlap.getMessage());
        final String combined =
                """
                block model: 1
                parts:
                  - name: both
                    union:
                    - lathe: {center: [8, 8], sides: 8, layers: [{from: 0, to: 8, radius: 4}]}
                    - box: {from: [0, 0, 0], to: [2, 2, 2]}
                """;
        assertThrows(RuntimeException.class, () -> model(combined));
        assertThrows(
                RuntimeException.class,
                () ->
                        model(
                                """
block model: 1
parts:
  - name: a
    lathe: {center: [8, 8], axis: x, layers: [{from: 0, to: 8, radius: 4}]}
"""),
                "An axis needs sides");
    }

    /** The build draws each mesh with its slots' picks, and flat colors where a slot has none. */
    @Test
    void testPreviewPictures(@TempDir Path folder) throws IOException {
        final Path recipes = Files.createDirectories(folder.resolve("recipes"));
        final BufferedImage red = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 16; ++y) {
            for (int x = 0; x < 16; ++x) {
                red.setRGB(x, y, 0xFFFF0000);
            }
        }
        ImageIO.write(red, "png", recipes.resolve("red.png").toFile());
        Files.writeString(
                recipes.resolve("barrel.model.yml"),
                BARREL.replace(
                        "slots: [staves, hoops]\n",
                        "slots: [staves, hoops]\n"
                                + "preview:\n"
                                + "  staves: red.png\n"
                                + "  hoops: none.png\n"));
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final ByteArrayOutputStream err = new ByteArrayOutputStream();
        final Path previews = folder.resolve("previews");
        final int code =
                BuildModels.run(
                        List.of(
                                "--preview",
                                previews.toString(),
                                "--preview-size",
                                "64",
                                recipes.toString(),
                                folder.resolve("out").toString()),
                        new PrintStream(out, true, StandardCharsets.UTF_8),
                        new PrintStream(err, true, StandardCharsets.UTF_8));
        final String printed = out.toString(StandardCharsets.UTF_8);
        assertEquals(0, code, err.toString(StandardCharsets.UTF_8));
        assertTrue(printed.contains("slot hoops: there is no none.png"), printed);
        final BufferedImage picture = ImageIO.read(previews.resolve("barrel.png").toFile());
        assertNotNull(picture);
        assertEquals(64, picture.getWidth());
        assertEquals(0, picture.getRGB(0, 0) >>> 24, "Clear around the model");
        final int middle = picture.getRGB(32, 36);
        assertEquals(0xFF, middle >>> 24);
        assertTrue(((middle >> 16) & 0xFF) > 2 * ((middle >> 8) & 0xFF), "Staves drawn red-ish");
        assertNull(RecipeCompiler.compile(library, FENCE, "f.model.yml").preview().get("wood"));
        assertFalse(Files.exists(previews.resolve("none.png")));
    }
}
