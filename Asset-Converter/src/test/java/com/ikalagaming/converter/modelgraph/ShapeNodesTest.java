package com.ikalagaming.converter.modelgraph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.converter.modelgraph.grid.Box;
import com.ikalagaming.converter.modelgraph.grid.Part;
import com.ikalagaming.converter.modelgraph.grid.Vec;
import com.ikalagaming.converter.modelgraph.grid.VoxelGrid;
import com.ikalagaming.converter.modelgraph.grid.Voxels;
import com.ikalagaming.converter.modelgraph.mesh.BuiltMesh;
import com.ikalagaming.converter.modelgraph.mesh.ModelMesher;
import com.ikalagaming.converter.modelgraph.recipe.ModelEvaluator;
import com.ikalagaming.converter.modelgraph.recipe.ModelLibrary;
import com.ikalagaming.converter.modelgraph.recipe.RecipeCompiler;
import com.ikalagaming.graphics.bake.CubeRotations;
import com.ikalagaming.graphics.graph.MeshData;

import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Tests the recipe shapes and part options that {@link ShapeRecipeTest} and {@link RecipeTest}
 * don't reach: frames, panels, steps, union and intersect, axis-aligned planes, voxel boxes, turns,
 * face slots, hiding, part UVs and array copy names. Every recipe is inline text.
 */
class ShapeNodesTest {
    /** The start of every recipe. */
    private static final String HEAD = "block model: 1\n";

    /** The file name recipes compile under. */
    private static final String FILE_NAME = "test.model.yml";

    /** Floats in a vertex. */
    private static final int STRIDE = MeshData.VERTEX_SIZE_IN_FLOATS;

    /** Where a vertex's normal starts. */
    private static final int NORMAL = 3;

    /** Where a vertex's texture coordinates start: after position, normal, tangent, bitangent. */
    private static final int UV = 12;

    /** Positions are on a 1/64 m grid, so this scale makes them whole numbers. */
    private static final float POSITION_SCALE = 1024;

    /** Allowed error in areas, in square meters. */
    private static final double AREA_ERROR = 1e-6;

    /** The name of combined parts. */
    private static final String BOTH = "both";

    /** A frame's part name. */
    private static final String FRAME = "frame";

    /** A box part's name. */
    private static final String BLOCK = "block";

    /** The node types. */
    private final ModelLibrary library = new ModelLibrary();

    /**
     * Compile and evaluate a recipe with one model, with no included files.
     *
     * @param text Its text.
     * @return The model.
     */
    private ModelEvaluator.Model model(String text) {
        final RecipeCompiler.Compiled compiled = RecipeCompiler.compile(library, text, FILE_NAME);
        final List<ModelEvaluator.Model> models =
                new ModelEvaluator(library).evaluate(compiled.graph(), compiled.defaultName());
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
     * A part's shape.
     *
     * @param model The model.
     * @param name The part.
     * @return Its shape.
     */
    private static Object shape(ModelEvaluator.Model model, String name) {
        final Part part = model.parts().get(name);
        assertNotNull(part, name);
        return part.shape();
    }

    /**
     * A part's voxels.
     *
     * @param model The model.
     * @param name The part.
     * @return Its voxel grid.
     */
    private static VoxelGrid voxels(ModelEvaluator.Model model, String name) {
        final Object shape = shape(model, name);
        return assertInstanceOf(VoxelGrid.class, shape, "not voxels: " + shape);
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
            final Vector3f normal =
                    new Vector3f(v[a + NORMAL], v[a + NORMAL + 1], v[a + NORMAL + 2]);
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

    /**
     * Each triangle's normal, from its first vertex, as a key like {@code 0 1 0}.
     *
     * @param mesh The mesh.
     * @return The normals, one per triangle.
     */
    private static List<String> triangleNormals(MeshData mesh) {
        final float[] v = mesh.getVertexData();
        final int[] indices = mesh.getIndices();
        final List<String> normals = new ArrayList<>();
        for (int t = 0; t < indices.length; t += 3) {
            final int a = indices[t] * STRIDE + NORMAL;
            normals.add(Math.round(v[a]) + " " + Math.round(v[a + 1]) + " " + Math.round(v[a + 2]));
        }
        return normals;
    }

    /**
     * Every vertex's normal and texture coordinates, sorted, so meshes made in another order
     * compare equal.
     *
     * @param mesh The mesh.
     * @return One key per vertex.
     */
    private static List<String> sortedUvs(MeshData mesh) {
        final float[] v = mesh.getVertexData();
        final List<String> uvs = new ArrayList<>();
        for (int at = 0; at < v.length; at += STRIDE) {
            uvs.add(
                    Math.round(v[at + NORMAL])
                            + " "
                            + Math.round(v[at + NORMAL + 1])
                            + " "
                            + Math.round(v[at + NORMAL + 2])
                            + " : "
                            + Math.round(v[at + UV] * POSITION_SCALE)
                            + " "
                            + Math.round(v[at + UV + 1] * POSITION_SCALE));
        }
        uvs.sort(null);
        return uvs;
    }

    /**
     * Whether a point, in units, is inside any of a model's box parts.
     *
     * @param model The model.
     * @param point The point.
     * @return True if a box holds it.
     */
    private static boolean inAnyBox(ModelEvaluator.Model model, Vec point) {
        for (Part part : model.parts().parts()) {
            if (part.shape() instanceof Box box) {
                boolean inside = true;
                for (int axis = 0; axis < 3; ++axis) {
                    inside &=
                            point.get(axis) > box.from().get(axis)
                                    && point.get(axis) < box.to().get(axis);
                }
                if (inside) {
                    return true;
                }
            }
        }
        return false;
    }

    /** A frame is four named bars around an empty hole, closed, with or without its axis set. */
    @Test
    void testFrame() {
        final String recipe =
                HEAD
                        +
                        """
                        parts:
                          - name: frame
                            frame: {from: [0, 0, 7], to: [16, 16, 9], width: 2%s}
                        """;
        final ModelEvaluator.Model frame = model(recipe.formatted(", axis: z"));
        assertEquals(List.of(FRAME + ".1", FRAME + ".2", FRAME + ".3", FRAME + ".4"), names(frame));
        assertEquals(Box.steps(0, 0, 7, 16, 2, 9), shape(frame, FRAME + ".1"));
        assertEquals(Box.steps(0, 14, 7, 16, 16, 9), shape(frame, FRAME + ".2"));
        assertEquals(Box.steps(0, 2, 7, 2, 14, 9), shape(frame, FRAME + ".3"));
        assertEquals(Box.steps(14, 2, 7, 16, 14, 9), shape(frame, FRAME + ".4"));
        // The middle of the hole, in units (4 per step)
        assertFalse(inAnyBox(frame, new Vec(32, 32, 32)), "the frame's hole is filled");
        assertTrue(inAnyBox(frame, new Vec(4, 4, 32)), "the frame's bar is missing");
        final BuiltMesh mesh = mesh(frame);
        assertWatertight(mesh.mesh());
        // Front and back rings, the outside and the inside of the ring
        final double ring = 1 - 0.75 * 0.75;
        assertEquals(2 * ring + 4 * 0.125 + 4 * 0.75 * 0.125, area(mesh.mesh()), AREA_ERROR);
        // Without an axis the hole goes through the thinnest side, z here
        final ModelEvaluator.Model thinnest = model(recipe.formatted(""));
        assertEquals(frame.parts().parts(), thinnest.parts().parts());
    }

    /** A panel sits flush on the face it names, standing out by its depth. */
    @Test
    void testPanel() {
        final ModelEvaluator.Model panels =
                model(
                        HEAD
                                +
                                """
                                parts:
                                  - name: east
                                    panel: {face: +x, from: [2, 3], to: [10, 12]}
                                  - name: floor
                                    panel: {face: -y, from: [1, 2], to: [5, 6], depth: 3}
                                  - name: north
                                    panel: {face: -z, from: [4, 0], to: [12, 8], depth: 2}
                                """);
        // The face's own axis is left out of from and to; the others stay in x, y, z order
        assertEquals(Box.steps(15, 2, 3, 16, 10, 12), shape(panels, "east"));
        assertEquals(Box.steps(1, 0, 2, 5, 3, 6), shape(panels, "floor"));
        assertEquals(Box.steps(4, 0, 0, 12, 8, 2), shape(panels, "north"));
    }

    /** Steps climb toward their side, each a step shorter than the one below, and are closed. */
    @Test
    void testSteps() {
        final ModelEvaluator.Model stairs =
                model(
                        HEAD
                                +
                                """
parts:
  - name: step
    steps: {from: [0, 0, 0], to: [16, 16, 16], count: 4, toward: +z}
""");
        assertEquals(List.of("step.1", "step.2", "step.3", "step.4"), names(stairs));
        assertEquals(Box.steps(0, 0, 0, 16, 4, 16), shape(stairs, "step.1"));
        assertEquals(Box.steps(0, 4, 4, 16, 8, 16), shape(stairs, "step.2"));
        assertEquals(Box.steps(0, 8, 8, 16, 12, 16), shape(stairs, "step.3"));
        assertEquals(Box.steps(0, 12, 12, 16, 16, 16), shape(stairs, "step.4"));
        final BuiltMesh mesh = mesh(stairs);
        assertWatertight(mesh.mesh());
        // Two staircase sides of 10 quarter-by-quarter squares each, then bottom, back, treads
        // and risers of a square meter each
        assertEquals(2 * 10 / 16.0 + 4, area(mesh.mesh()), AREA_ERROR);
        // Down and toward -x: the top layer reaches all the way, the bottom one half way
        final ModelEvaluator.Model hanging =
                model(
                        HEAD
                                +
                                """
                                parts:
                                  - name: step
                                    steps:
                                      from: [0, 0, 0]
                                      to: [16, 8, 16]
                                      count: 2
                                      toward: -x
                                      up: -y
                                """);
        assertEquals(Box.steps(0, 4, 0, 16, 8, 16), shape(hanging, "step.1"));
        assertEquals(Box.steps(0, 0, 0, 8, 4, 16), shape(hanging, "step.2"));
        assertWatertight(mesh(hanging).mesh());
    }

    /**
     * Two overlapping cubes.
     *
     * @param operation The combining key.
     * @return The recipe.
     */
    private static String overlapping(String operation) {
        return HEAD
                +
                        """
                        parts:
                          - name: both
                            %s:
                              - box: {from: [0, 0, 0], to: [8, 8, 8]}
                              - box: {from: [4, 4, 4], to: [12, 12, 12]}
                        """
                        .formatted(operation);
    }

    /** A union of overlapping boxes is one closed piece with no faces inside. */
    @Test
    void testUnion() {
        final ModelEvaluator.Model union = model(overlapping("union"));
        assertEquals(List.of(BOTH), names(union));
        // Two half-meter cubes of 512 voxels share 64
        assertEquals(512 + 512 - 64, voxels(union, BOTH).filledCount());
        final BuiltMesh mesh = mesh(union);
        assertWatertight(mesh.mesh());
        // Each cube's 1.5 m^2 less the three quarter-meter squares inside the other
        assertEquals(2 * (1.5 - 3 / 16.0), area(mesh.mesh()), AREA_ERROR);
    }

    /** An intersection keeps only the overlap. */
    @Test
    void testIntersect() {
        final ModelEvaluator.Model overlap = model(overlapping("intersect"));
        assertEquals(List.of(BOTH), names(overlap));
        // The grid covers the first part; only the overlap is filled
        assertEquals(
                Voxels.of(Box.steps(4, 4, 4, 8, 8, 8), 1, Box.steps(0, 0, 0, 8, 8, 8), 1),
                voxels(overlap, BOTH));
        final BuiltMesh mesh = mesh(overlap);
        assertWatertight(mesh.mesh());
        assertEquals(6 / 16.0, area(mesh.mesh()), AREA_ERROR);
    }

    /**
     * A plane facing up at a quarter meter.
     *
     * @param facing The facing setting.
     * @return Its mesh.
     */
    private BuiltMesh plane(String facing) {
        return mesh(
                model(
                        HEAD
                                +
                                        """
parts:
  - name: plane
    plane: {axis: y, at: 4, from: [2, 2], to: [14, 14], facing: %s}
"""
                                        .formatted(facing)));
    }

    /** An axis-aligned plane draws its front, its back, or both. */
    @Test
    void testPlaneFacing() {
        final String up = "0 1 0";
        final String down = "0 -1 0";
        final double side = 0.75 * 0.75;
        final BuiltMesh front = plane("\"+\"");
        assertEquals(List.of(up, up), triangleNormals(front.mesh()));
        assertEquals(side, area(front.mesh()), AREA_ERROR);
        assertWinding(front.mesh());
        final BuiltMesh back = plane("\"-\"");
        assertEquals(List.of(down, down), triangleNormals(back.mesh()));
        assertWinding(back.mesh());
        final BuiltMesh both = plane("both");
        final List<String> normals = new ArrayList<>(triangleNormals(both.mesh()));
        normals.sort(null);
        assertEquals(List.of(up, up, down, down).stream().sorted().toList(), normals);
        assertEquals(2 * side, area(both.mesh()), AREA_ERROR);
        // Two-sided is a closed sheet
        assertWatertight(both.mesh());
    }

    /** A voxels part fills each of its boxes into one grid over their bounds. */
    @Test
    void testVoxelBoxes() {
        final ModelEvaluator.Model post =
                model(
                        HEAD
                                +
                                """
                                parts:
                                  - name: post
                                    voxels:
                                      boxes:
                                        - {from: [0, 0, 0], to: [16, 2, 16]}
                                        - {from: [6, 2, 6], to: [10, 10, 10]}
                                """);
        final VoxelGrid grid = voxels(post, "post");
        assertEquals(16 * 2 * 16 + 4 * 8 * 4, grid.filledCount());
        assertEquals(16, grid.count(0));
        assertEquals(10, grid.count(1));
        assertEquals(16, grid.count(2));
        // A corner above the base is empty, the post's middle is filled
        assertEquals(0, grid.get(0, 5, 0));
        assertEquals(1, grid.get(7, 5, 7));
        final BuiltMesh mesh = mesh(post);
        assertWatertight(mesh.mesh());
        // The base's 2 + 4 * 0.125, plus the post's four sides
        assertEquals(2 + 4 * 0.125 + 4 * 0.25 * 0.5, area(mesh.mesh()), AREA_ERROR);
    }

    /** Finer voxels get a texel per voxel, unless their texture is asked to keep to meters. */
    @Test
    void testVoxelUvMeters() {
        final String text =
                HEAD
                        +
                        """
                        parts:
                          - name: post
                            voxels:
                              resolution: 2
                              boxes:
                                - {from: [0, 0, 0], to: [4.5, 4, 4]}
                        """;
        assertEquals(2, model(text).parts().get("post").uvScale());
        final Part meters = model(text + "    uv: part, meters\n").parts().get("post");
        assertEquals(1, meters.uvScale());
        assertTrue(meters.uvFromPart());
    }

    /**
     * The {@code CubeRotations} index that turns +x to +z and keeps +y.
     *
     * @return The index.
     */
    private static int quarterTurn() {
        for (int r = 0; r < CubeRotations.COUNT; ++r) {
            final float[] x = new float[3];
            final float[] y = new float[3];
            CubeRotations.apply(r, new float[] {1, 0, 0}, x);
            CubeRotations.apply(r, new float[] {0, 1, 0}, y);
            if (x[2] == 1 && y[1] == 1) {
                return r;
            }
        }
        throw new AssertionError("no rotation turns +x to +z");
    }

    /** A turned part turns about the cell's middle and still winds counter-clockwise. */
    @Test
    void testTurn() {
        final ModelEvaluator.Model turned =
                model(
                        HEAD
                                +
                                        """
                                        parts:
                                          - name: block
                                            box: {from: [0, 0, 0], to: [4, 2, 2]}
                                            turn: %d
                                        """
                                        .formatted(quarterTurn()));
        assertEquals(List.of(BLOCK), names(turned));
        // x runs to z and z to -x about the middle at 8
        assertEquals(Box.steps(14, 0, 0, 16, 2, 4), shape(turned, BLOCK));
        assertWatertight(mesh(turned).mesh());
    }

    /** Face slots give a box's top its own slot; there is no key for leaving faces out. */
    @Test
    void testFaceSlots() {
        final BuiltMesh mesh =
                mesh(
                        model(
                                HEAD
                                        +
                                        """
                                        slots: [side, top]
                                        parts:
                                          - name: block
                                            box: {from: [0, 0, 0], to: [16, 16, 16]}
                                            slot: side
                                            slots: {+y: top}
                                        """));
        assertEquals("top", mesh.slots().get(1).name());
        assertEquals(2, mesh.slots().get(1).triangleCount());
        assertEquals(10, mesh.slots().get(0).triangleCount());
        final List<String> normals = triangleNormals(mesh.mesh());
        final int first = mesh.slots().get(1).firstTriangle();
        assertEquals(List.of("0 1 0", "0 1 0"), normals.subList(first, first + 2));
        assertWatertight(mesh.mesh());
        // The user doc says faces can leave a box face out, but a part has no faces key
        final RuntimeException error =
                assertThrows(
                        RuntimeException.class,
                        () ->
                                model(
                                        HEAD
                                                +
                                                """
                                                parts:
                                                  - name: block
                                                    box: {from: [0, 0, 0], to: [16, 16, 16]}
                                                    faces: [-y]
                                                """));
        assertTrue(error.getMessage().contains("can't have faces"), error.getMessage());
    }

    /**
     * Two half-height boxes side by side.
     *
     * @param hides The second one's hides setting, or empty.
     * @return Their mesh.
     */
    private BuiltMesh sideBySide(String hides) {
        return mesh(
                model(
                        HEAD
                                +
                                        """
                                        parts:
                                          - name: west
                                            box: {from: [0, 0, 0], to: [8, 8, 16]}
                                          - name: east
                                            box: {from: [8, 0, 0], to: [16, 8, 16]}
                                        %s"""
                                        .formatted(hides)));
    }

    /** A part with hides false leaves the faces it touches. */
    @Test
    void testHidesFalse() {
        final BuiltMesh hidden = sideBySide("");
        assertWatertight(hidden.mesh());
        // A 1 by 0.5 by 1 slab
        assertEquals(4, area(hidden.mesh()), AREA_ERROR);
        // The west box's +x face stays; the east box's -x face is still hidden by the west one
        final BuiltMesh kept = sideBySide("    hides: false\n");
        assertEquals(4 + 0.5, area(kept.mesh()), AREA_ERROR);
        assertWinding(kept.mesh());
    }

    /**
     * A box with a texture setting.
     *
     * @param from Its low corner, in steps.
     * @param to Its high corner.
     * @param uv The uv setting, or empty.
     * @return Its mesh.
     */
    private BuiltMesh texturedBox(String from, String to, String uv) {
        return mesh(
                model(
                        HEAD
                                +
                                        """
                                        parts:
                                          - name: block
                                            box: {from: %s, to: %s}
                                        %s"""
                                        .formatted(from, to, uv)));
    }

    /** A texture from the part's corner matches the same box at the origin. */
    @Test
    void testUvPart() {
        final String low = "[4, 4, 4]";
        final String high = "[8, 8, 8]";
        final List<String> atOrigin = sortedUvs(texturedBox("[0, 0, 0]", low, "").mesh());
        final List<String> fromPart = sortedUvs(texturedBox(low, high, "    uv: part\n").mesh());
        final List<String> fromModel = sortedUvs(texturedBox(low, high, "").mesh());
        assertEquals(atOrigin, fromPart);
        assertNotEquals(atOrigin, fromModel);
        assertEquals(fromModel, sortedUvs(texturedBox(low, high, "    uv: model\n").mesh()));
    }

    /** Array copies are named by their place along each axis with more than one. */
    @Test
    void testArrayNames() {
        final ModelEvaluator.Model posts =
                model(
                        HEAD
                                +
                                """
                                parts:
                                  - name: post
                                    box: {from: [2, 0, 2], to: [3, 4, 3]}
                                    array: {count: [3, 1, 2], step: [5, 0, 8]}
                                """);
        assertEquals(
                List.of("post", "post.1.0", "post.2.0", "post.0.1", "post.1.1", "post.2.1"),
                names(posts));
        assertEquals(Box.steps(12, 0, 10, 13, 4, 11), shape(posts, "post.2.1"));
        final ModelEvaluator.Model cube =
                model(
                        HEAD
                                +
                                """
                                parts:
                                  - name: post
                                    box: {from: [0, 0, 0], to: [2, 2, 2]}
                                    array: {count: [2, 2, 2], step: [4, 4, 4]}
                                """);
        assertEquals(8, names(cube).size());
        assertEquals(Box.steps(4, 4, 4, 6, 6, 6), shape(cube, "post.1.1.1"));
        assertTrue(names(cube).contains("post.0.1.0"), names(cube).toString());
    }
}
