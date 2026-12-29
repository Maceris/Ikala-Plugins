package com.ikalagaming.characters.gltf;

import com.ikalagaming.characters.ArtFixtures;
import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.definition.BodyPlan;
import com.ikalagaming.characters.definition.Rig;
import com.ikalagaming.characters.definition.RigMap;
import com.ikalagaming.characters.pose.Clip;
import com.ikalagaming.characters.pose.Pose;
import com.ikalagaming.characters.pose.PoseSolver;
import com.ikalagaming.characters.pose.Proportions;
import com.ikalagaming.characters.pose.Skeleton;
import com.ikalagaming.characters.registry.BuiltInContent;
import com.ikalagaming.characters.registry.CharacterRegistry;
import com.ikalagaming.characters.view.PartAssembler;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;

/**
 * Tests for reading characters from glTF, from small files built here.
 *
 * @author Ches Burks
 */
class TestGltfImporter {
    /** How close floats must be. */
    private static final float EPSILON = 1e-4f;

    /** Where the small file is written. */
    @TempDir Path temp;

    /**
     * Read JSON.
     *
     * @param text The JSON.
     * @return The object.
     */
    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    /**
     * Write a small character: an armature node 5 m along z holding a root bone and a child bone 1
     * m above it, a triangle weighted to the child, and a clip that moves and turns the root.
     *
     * @param boneScale The child bone's scale.
     * @return The file.
     * @throws IOException If it can't be written.
     */
    private Path smallCharacter(float boneScale) throws IOException {
        return smallCharacterBuilt(boneScale, glb -> {});
    }

    /**
     * Write a small character, with more added to its file, see {@link #smallCharacter(float)}.
     *
     * @param boneScale The child bone's scale.
     * @param extra Adds to the file before it is written: its JSON and binary data.
     * @return The file.
     * @throws IOException If it can't be written.
     */
    private Path smallCharacterBuilt(float boneScale, Consumer<GlbBuilder> extra)
            throws IOException {
        GlbBuilder glb = new GlbBuilder();
        JsonObject content =
                json(
                                """
{ "nodes": [
    { "name": "armature", "translation": [0, 0, 5], "children": [1, 3] },
    { "name": "root", "children": [2] },
    { "name": "child", "translation": [0, 1, 0],
      "scale": [SCALE, SCALE, SCALE] },
    { "name": "body", "mesh": 0, "skin": 0 } ] }
"""
                                .replace("SCALE", Float.toString(boneScale)));
        glb.json.add(GlbBuilder.NODES, content.get(GlbBuilder.NODES));

        // The triangle in bind space, one unit up from the child, which sits at (0, 1, 5)
        int positions = glb.floats("VEC3", 0, 1, 0, 1, 1, 0, 0, 1, 1);
        int normals = glb.floats("VEC3", 0, 1, 0, 0, 1, 0, 0, 1, 0);
        // The first two vertices follow skin joint 0, the child; the last has no weights
        int joints = glb.shorts("VEC4", 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0);
        int weights = glb.floats("VEC4", 1, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0);
        int indices = glb.shorts("SCALAR", 0, 1, 2);
        glb.array(GlbBuilder.MESHES)
                .add(
                        json(
                                        """
{ "name": "body", "primitives": [ { "indices": %d, "attributes": {
    "POSITION": %d, "NORMAL": %d, "JOINTS_0": %d, "WEIGHTS_0": %d
} } ] }
"""
                                        .formatted(indices, positions, normals, joints, weights)));

        // Bind pose: the child at (0, 2, 5), a meter higher than its rest, so baking must move
        // the triangle down a meter
        float[] inverseBinds = new float[32];
        // In the skin's joint order: the child, then the root
        new Matrix4f().translation(0, -2, -5).get(inverseBinds, 0);
        new Matrix4f().translation(0, 0, -5).get(inverseBinds, 16);
        int bindMatrices = glb.floats("MAT4", inverseBinds);
        glb.array(GlbBuilder.SKINS)
                .add(
                        json(
                                "{ \"joints\": [2, 1], \"inverseBindMatrices\": %d }"
                                        .formatted(bindMatrices)));

        Quaternionf turn = new Quaternionf().rotateY((float) Math.PI / 2);
        int times = glb.floats("SCALAR", 1, 2);
        int moves = glb.floats("VEC3", 0, 0, 0, 0, 0, 3);
        int turns = glb.floats("VEC4", 0, 0, 0, 1, turn.x, turn.y, turn.z, turn.w);
        glb.array(GlbBuilder.ANIMATIONS)
                .add(
                        json(
                                        """
{ "name": "walk",
  "samplers": [
    { "input": %1$d, "output": %2$d },
    { "input": %1$d, "output": %3$d } ],
  "channels": [
    { "sampler": 0, "target": { "node": 1, "path": "translation" } },
    { "sampler": 1, "target": { "node": 1, "path": "rotation" } }
  ] }
"""
                                        .formatted(times, moves, turns)));
        extra.accept(glb);

        Path path = temp.resolve("small.glb");
        glb.write(path);
        return path;
    }

    /** The skeleton, mesh and clip come out in model space, parents first. */
    @Test
    void testSmallCharacter() throws IOException {
        ImportedCharacter character = GltfImporter.read(smallCharacter(1));
        Assertions.assertEquals("small", character.name());
        // Parents first, though the skin lists the child first
        Assertions.assertEquals(
                List.of("root", "child"),
                character.rig().bones().stream().map(Rig.Bone::name).toList());
        Assertions.assertEquals(new Vector3f(0, 0, 5), character.rest().get("root").translation());

        ImportedCharacter.Part part = character.parts().getFirst();
        // Skin joint 0 is the child, bone 1 in the rig; skin joint 1 is the root, bone 0
        Assertions.assertEquals(1, part.joints()[0]);
        Assertions.assertEquals(0, part.joints()[8]);
        // The child's bind was a meter above its rest and 5 m back along z, so its vertex
        // comes down a meter and stays at z 0
        Assertions.assertEquals(0, part.vertices()[1], EPSILON);
        Assertions.assertEquals(0, part.vertices()[2], EPSILON);
        // The third vertex, with no weights, follows its first joint, the root, whose bind and
        // rest agree, so it stays where it was
        Assertions.assertEquals(1, part.vertices()[28 + 1], EPSILON);
        Assertions.assertEquals(1, part.vertices()[28 + 2], EPSILON);

        ImportedCharacter.ClipData clip = character.clip("walk");
        Assertions.assertEquals(1, clip.duration(), EPSILON);
        Assertions.assertTrue(clip.looping());
        // The root's keys are moved by the armature above it
        Clip.TranslationTrack walk = clip.translations().getFirst();
        Assertions.assertEquals(0, walk.times()[0], EPSILON);
        Assertions.assertEquals(5, walk.translations()[2], EPSILON);
        Assertions.assertEquals(8, walk.translations()[5], EPSILON);
    }

    /**
     * Morph targets named for clothing forms come in as the part's form targets, by slot, moved
     * into model space as normals are; other targets are left out.
     *
     * @throws IOException If the file can't be written or read.
     */
    @Test
    void testFormTargets() throws IOException {
        Path file =
                smallCharacterBuilt(
                        1,
                        glb -> {
                            int form = glb.floats("VEC3", 0, 0, 1, 0, 0, 1, 0, 0, 0);
                            int smile = glb.floats("VEC3", 0, 0, 2, 0, 0, 2, 0, 0, 0);
                            JsonObject mesh = element(glb, GlbBuilder.MESHES, 0);
                            primitiveOf(glb)
                                    .add(
                                            "targets",
                                            JsonParser.parseString(
                                                    "[{ \"POSITION\": %d }, { \"POSITION\": %d }]"
                                                            .formatted(form, smile)));
                            JsonArray names = new JsonArray();
                            names.add("form:upperLeg.L");
                            names.add("smile");
                            JsonObject extras = new JsonObject();
                            extras.add(GltfImporter.TARGET_NAMES, names);
                            mesh.add(GltfImporter.EXTRAS, extras);
                        });
        ImportedCharacter.Part part = GltfImporter.read(file).parts().getFirst();
        Assertions.assertEquals(Set.of("upperLeg.L"), part.formTargets().keySet());
        float[] deltas = part.formTargets().get("upperLeg.L");
        Assertions.assertArrayEquals(new float[] {0, 0, 1, 0, 0, 1, 0, 0, 0}, deltas, EPSILON);
        // Without targets, none
        Assertions.assertTrue(
                GltfImporter.read(smallCharacter(1)).parts().getFirst().formTargets().isEmpty());
    }

    /**
     * Materials keep their normal, metal-roughness and emissive images, occlusion counts as packed
     * only when it shares the metal-roughness image, and emissive strength scales the factor.
     */
    @Test
    void testMaterialMaps() throws IOException {
        JsonObject added =
                json(
                                """
{ "images": [ { "uri": "missing_0.png" }, { "uri": "missing_1.png" },
              { "uri": "missing_2.png" }, { "uri": "missing_3.png" } ],
  "textures": [ { "source": 0 }, { "source": 1 },
                { "source": 2 }, { "source": 3 } ],
  "materials": [
    { "pbrMetallicRoughness": {
        "baseColorTexture": { "index": 0 },
        "metallicRoughnessTexture": { "index": 2 } },
      "normalTexture": { "index": 1 },
      "occlusionTexture": { "index": 2 },
      "emissiveTexture": { "index": 3 },
      "emissiveFactor": [1, 0.5, 0],
      "extensions": { "%s": { "emissiveStrength": 4 } } },
    { "pbrMetallicRoughness": {
        "metallicRoughnessTexture": { "index": 2 } },
      "occlusionTexture": { "index": 3 } } ] }
"""
                                .formatted(GltfImporter.EMISSIVE_STRENGTH));
        Path file = smallCharacterBuilt(1, glb -> added.asMap().forEach(glb.json::add));
        List<ImportedCharacter.MaterialData> materials = GltfImporter.read(file).materials();

        ImportedCharacter.MaterialData packed = materials.getFirst();
        Assertions.assertEquals(0, packed.image());
        Assertions.assertEquals(1, packed.normalImage());
        Assertions.assertEquals(2, packed.ormImage());
        Assertions.assertTrue(packed.packedOcclusion());
        Assertions.assertEquals(3, packed.emissiveImage());
        Assertions.assertArrayEquals(new float[] {4, 2, 0}, packed.emissive(), EPSILON);
        Assertions.assertEquals(List.of(1, 2), packed.linearImages());

        ImportedCharacter.MaterialData separate = materials.get(1);
        Assertions.assertEquals(-1, separate.image());
        Assertions.assertEquals(2, separate.ormImage());
        Assertions.assertFalse(separate.packedOcclusion());
        Assertions.assertArrayEquals(new float[3], separate.emissive(), EPSILON);

        // Renumbering images moves every index, and leaves missing ones missing
        ImportedCharacter.MaterialData moved = packed.withTintMask(4).remapped(i -> i + 10);
        Assertions.assertEquals(10, moved.image());
        Assertions.assertEquals(14, moved.tintMask());
        Assertions.assertEquals(11, moved.normalImage());
        Assertions.assertEquals(12, moved.ormImage());
        Assertions.assertEquals(13, moved.emissiveImage());
        Assertions.assertEquals(-1, separate.remapped(i -> i + 10).normalImage());
    }

    /** At rest the palette is identity, so baked vertices draw where they were exported. */
    @Test
    void testRestPaletteMatchesBake() throws IOException {
        ImportedCharacter character = GltfImporter.read(smallCharacter(1));
        Skeleton skeleton = character.skeleton();
        PoseSolver solver = new PoseSolver(skeleton);
        Proportions neutral = Proportions.neutral(skeleton);
        solver.solve(new Pose(skeleton), neutral);
        float[] palette = new float[skeleton.size() * Skeleton.MATRIX_FLOATS];
        solver.writePalette(neutral, palette, 0);
        for (int bone = 0; bone < skeleton.size(); ++bone) {
            Assertions.assertTrue(
                    new Matrix4f().set(palette, bone * 16).equals(new Matrix4f(), EPSILON));
        }
    }

    /** Scaled bones are refused, with the bone named. */
    @Test
    void testScaledBone() throws IOException {
        Path path = smallCharacter(2);
        IllegalArgumentException thrown =
                Assertions.assertThrows(
                        IllegalArgumentException.class, () -> GltfImporter.read(path));
        Assertions.assertTrue(
                thrown.getMessage().contains("The bone child is scaled by"), thrown.getMessage());
    }

    /**
     * Read a small character changed by a test, expecting it to be refused cleanly: with an
     * exception, never a stack overflow, out of memory or index error.
     *
     * @param reason Part of why it is refused.
     * @param change Changes the file before it is written.
     * @throws IOException If the file can't be written.
     */
    private void refused(String reason, Consumer<GlbBuilder> change) throws IOException {
        Path path = smallCharacterBuilt(1, change);
        String message =
                Assertions.assertThrows(
                                IllegalArgumentException.class, () -> GltfImporter.read(path))
                        .getMessage();
        Assertions.assertTrue(message.contains(reason), message);
    }

    /**
     * One of the file's nodes.
     *
     * @param glb The file.
     * @param index The node's index.
     * @return The node's JSON.
     */
    private static JsonObject nodeOf(GlbBuilder glb, int index) {
        return element(glb, GlbBuilder.NODES, index);
    }

    /**
     * One of the objects in the file's arrays.
     *
     * @param glb The file.
     * @param array The array, like {@link GlbBuilder#ACCESSORS}.
     * @param index The element's index.
     * @return The element's JSON.
     */
    private static JsonObject element(GlbBuilder glb, String array, int index) {
        return glb.array(array).get(index).getAsJsonObject();
    }

    /**
     * The file's one mesh's primitive.
     *
     * @param glb The file.
     * @return The primitive's JSON.
     */
    private static JsonObject primitiveOf(GlbBuilder glb) {
        return element(glb, GlbBuilder.MESHES, 0)
                .getAsJsonArray("primitives")
                .get(0)
                .getAsJsonObject();
    }

    /**
     * A list of child indices.
     *
     * @param children The children.
     * @return The JSON array.
     */
    private static JsonArray childList(int... children) {
        JsonArray list = new JsonArray();
        for (int child : children) {
            list.add(child);
        }
        return list;
    }

    /**
     * Nodes that are their own child, have two parents, or loop round are refused.
     *
     * @throws IOException If a file can't be written.
     */
    @Test
    void testNodeLoops() throws IOException {
        refused(
                "has more than one parent or is its own child",
                glb -> nodeOf(glb, 2).add("children", childList(2)));
        // The root's parent is the armature already
        refused(
                "has more than one parent or is its own child",
                glb -> nodeOf(glb, 2).add("children", childList(1)));
        refused(
                "is in a loop of parents",
                glb -> {
                    for (int child : new int[] {5, 6, 4}) {
                        glb.array(GlbBuilder.NODES)
                                .add(json("{ \"children\": [%d] }".formatted(child)));
                    }
                });
    }

    /**
     * Children past the node list are refused.
     *
     * @throws IOException If a file can't be written.
     */
    @Test
    void testChildOutOfRange() throws IOException {
        refused("names the missing child", glb -> nodeOf(glb, 2).add("children", childList(99)));
        refused("names the missing child", glb -> nodeOf(glb, 2).add("children", childList(-1)));
    }

    /**
     * Node transforms without as many numbers as they need are refused.
     *
     * @throws IOException If a file can't be written.
     */
    @Test
    void testTransformLengths() throws IOException {
        for (String field : new String[] {"translation", "rotation", "scale", "matrix"}) {
            refused(
                    "A node's " + field + " has",
                    glb -> nodeOf(glb, 2).add(field, childList(1, 1)));
        }
    }

    /**
     * A hierarchy far deeper than the stack could recurse through still reads.
     *
     * @throws IOException If the file can't be written or read.
     */
    @Test
    void testDeepHierarchy() throws IOException {
        final int depth = 50_000;
        Path path =
                smallCharacterBuilt(
                        1,
                        glb -> {
                            JsonArray nodes = glb.array(GlbBuilder.NODES);
                            int first = nodes.size();
                            // Each parent after its child, so the first link is the deepest
                            for (int i = 0; i < depth; ++i) {
                                JsonObject link = new JsonObject();
                                if (i > 0) {
                                    link.add("children", childList(first + i - 1));
                                }
                                nodes.add(link);
                            }
                        });
        Assertions.assertEquals(2, GltfImporter.read(path).rig().bones().size());
    }

    /**
     * Point the small character's clip at other keys, a rotation and a translation track with the
     * same times, stored plainly or as a cubic spline.
     *
     * @param glb The file.
     * @param cubic Whether to store tangents around each value.
     * @param times The key times.
     */
    private static void setKeys(GlbBuilder glb, boolean cubic, float... times) {
        int perKey = cubic ? 3 : 1;
        float[] moves = new float[times.length * perKey * 3];
        float[] turns = new float[times.length * perKey * 4];
        // Tangents nothing should read
        Arrays.fill(moves, 99);
        Arrays.fill(turns, 99);
        for (int k = 0; k < times.length; ++k) {
            int value = cubic ? k * 3 + 1 : k;
            // Each key moves and turns by its number, so a value kept with another key's time shows
            moves[value * 3] = k;
            moves[value * 3 + 1] = 0;
            moves[value * 3 + 2] = 0;
            Quaternionf turn = new Quaternionf().rotateY(k * 0.1f);
            turns[value * 4] = turn.x;
            turns[value * 4 + 1] = turn.y;
            turns[value * 4 + 2] = turn.z;
            turns[value * 4 + 3] = turn.w;
        }
        int input = glb.floats("SCALAR", times);
        int[] outputs = {glb.floats("VEC3", moves), glb.floats("VEC4", turns)};
        JsonArray samplers = element(glb, GlbBuilder.ANIMATIONS, 0).getAsJsonArray("samplers");
        for (int i = 0; i < outputs.length; ++i) {
            JsonObject sampler = samplers.get(i).getAsJsonObject();
            sampler.addProperty("input", input);
            sampler.addProperty("output", outputs[i]);
            if (cubic) {
                sampler.addProperty("interpolation", "CUBICSPLINE");
            }
        }
    }

    /**
     * Read a clip with some key times, and check which keys its tracks keep.
     *
     * @param cubic Whether the file stores tangents around each value.
     * @param times The key times in the file.
     * @param kept The keys expected, by their place in the file.
     * @throws IOException If the file can't be written.
     */
    private void checkKeys(boolean cubic, float[] times, int... kept) throws IOException {
        ImportedCharacter.ClipData clip =
                GltfImporter.read(smallCharacterBuilt(1, glb -> setKeys(glb, cubic, times)))
                        .clip("walk");
        String keys = Arrays.toString(times) + (cubic ? " cubic" : "");
        Clip.TranslationTrack moves = clip.translations().getFirst();
        Clip.RotationTrack turns = clip.rotations().getFirst();
        Assertions.assertEquals(kept.length, moves.times().length, keys);
        Assertions.assertEquals(kept.length, turns.times().length, keys);
        Assertions.assertEquals(kept.length * 3, moves.translations().length, keys);
        Assertions.assertEquals(kept.length * 4, turns.rotations().length, keys);
        for (int i = 0; i < kept.length; ++i) {
            float time = times[kept[i]] - times[0];
            Assertions.assertEquals(time, moves.times()[i], EPSILON, keys);
            Assertions.assertEquals(time, turns.times()[i], EPSILON, keys);
            Assertions.assertEquals(kept[i], moves.translations()[i * 3], EPSILON, keys);
            Assertions.assertEquals(
                    Math.sin(kept[i] * 0.05), turns.rotations()[i * 4 + 1], EPSILON, keys);
        }
    }

    /**
     * A key time repeated anywhere in a track drops only the repeat, keeping the first key at that
     * time and every later key with its own values; tracks without repeats keep every key.
     *
     * @throws IOException If a file can't be written.
     */
    @Test
    void testRepeatedKeyTimes() throws IOException {
        for (boolean cubic : new boolean[] {false, true}) {
            checkKeys(cubic, new float[] {1, 2, 3, 4}, 0, 1, 2, 3);
            checkKeys(cubic, new float[] {1, 2, 2, 3, 4}, 0, 1, 3, 4);
            checkKeys(cubic, new float[] {1, 1, 2, 2, 2, 3}, 0, 2, 5);
            checkKeys(cubic, new float[] {1, 2, 3, 3}, 0, 1, 2);
            // Back in time, up to where the track had got to
            checkKeys(cubic, new float[] {1, 3, 2, 2.5f, 4}, 0, 1, 4);
        }
    }

    /**
     * Accessor counts that are negative, or would overflow or allocate without bound, are refused.
     *
     * @throws IOException If a file can't be written.
     */
    @Test
    void testAccessorCounts() throws IOException {
        refused(
                "has a bad element count",
                glb ->
                        element(glb, GlbBuilder.ACCESSORS, 0)
                                .addProperty("count", Integer.MAX_VALUE));
        refused(
                "has a bad element count",
                glb -> element(glb, GlbBuilder.ACCESSORS, 0).addProperty("count", Long.MAX_VALUE));
        refused(
                "has a bad element count",
                glb -> element(glb, GlbBuilder.ACCESSORS, 0).addProperty("count", -3));
        // With no data behind it, it would be all zeroes, but still too many to allocate
        refused(
                "has a bad element count",
                glb -> {
                    JsonObject accessor = element(glb, GlbBuilder.ACCESSORS, 0);
                    accessor.remove("bufferView");
                    accessor.addProperty("count", Integer.MAX_VALUE);
                });
    }

    /**
     * Buffer views past their buffer, and accessors past their view, are refused.
     *
     * @throws IOException If a file can't be written.
     */
    @Test
    void testViewsAndOffsets() throws IOException {
        refused(
                "runs past its buffer",
                glb -> element(glb, GlbBuilder.BUFFER_VIEWS, 0).addProperty("byteLength", 1 << 30));
        refused(
                "runs past its buffer",
                glb -> element(glb, GlbBuilder.BUFFER_VIEWS, 0).addProperty("byteOffset", -4));
        refused(
                "runs past its buffer",
                glb ->
                        element(glb, GlbBuilder.BUFFER_VIEWS, 0)
                                .addProperty("byteOffset", Long.MAX_VALUE));
        refused(
                "names the missing buffer",
                glb -> element(glb, GlbBuilder.BUFFER_VIEWS, 0).addProperty("buffer", 5));
        // Still inside the buffer, which holds more after the first view, but past the view
        refused(
                "runs past its view",
                glb -> element(glb, GlbBuilder.ACCESSORS, 0).addProperty("byteOffset", 12));
        refused(
                "has a bad offset",
                glb -> element(glb, GlbBuilder.ACCESSORS, 0).addProperty("byteOffset", -12));
        // A stride shorter than an element
        refused(
                "a stride under its elements",
                glb -> element(glb, GlbBuilder.BUFFER_VIEWS, 0).addProperty("byteStride", 4));
    }

    /**
     * Triangles naming vertices the mesh doesn't have, or a broken triangle, are refused.
     *
     * @throws IOException If a file can't be written.
     */
    @Test
    void testTriangleIndices() throws IOException {
        String past = "The mesh body names the vertex";
        refused(past, glb -> setIndices(glb, 0, 1, 7));
        refused(past, glb -> setIndices(glb, 0, 1, 0xFFFF));
        refused("body has 2 indices, not whole triangles", glb -> setIndices(glb, 0, 1));
    }

    /**
     * Give the file's one mesh other triangles.
     *
     * @param glb The file.
     * @param indices The triangles' indices.
     */
    private static void setIndices(GlbBuilder glb, int... indices) {
        primitiveOf(glb).addProperty("indices", glb.shorts("SCALAR", indices));
    }

    /**
     * Binary containers with chunks of negative length, or past the end, or JSON that isn't, are
     * refused with an IO exception.
     *
     * @throws IOException If a file can't be written.
     */
    @Test
    void testBrokenChunks() throws IOException {
        String negative = "A chunk has a negative length";
        String past = "A chunk runs past the end of the file";
        assertBroken(-1, "{}", negative);
        assertBroken(Integer.MIN_VALUE, "{}", negative);
        assertBroken(1000, "{}", past);
        assertBroken(Integer.MAX_VALUE, "{}", past);
        // A JSON chunk holding an array instead of an object, or not JSON at all
        assertBroken(4, "[1]", "The glTF JSON isn't an object");
        assertBroken(4, "{{", "can't be parsed");
    }

    /**
     * Check that a file of one JSON chunk is refused with an IO exception.
     *
     * @param length The length the chunk says it has.
     * @param text What it holds, padded with spaces to 4 bytes.
     * @param reason Part of why it is refused.
     * @throws IOException If the file can't be written.
     */
    private void assertBroken(int length, String text, String reason) throws IOException {
        ByteBuffer out = ByteBuffer.allocate(12 + 8 + 4).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(GlbBuilder.MAGIC).putInt(2).putInt(out.capacity());
        out.putInt(length).putInt(GlbBuilder.JSON_CHUNK);
        out.put(text.getBytes(StandardCharsets.UTF_8));
        while (out.hasRemaining()) {
            out.put((byte) ' ');
        }
        Path path = temp.resolve("chunk.glb");
        Files.write(path, out.array());
        String message =
                Assertions.assertThrows(IOException.class, () -> GltfFile.read(path)).getMessage();
        Assertions.assertTrue(message.contains(reason), message);
    }

    /**
     * Mannequins written on the built-in biped rig's rest, at two sizes, fit the rig: a part for
     * every slot, a pair of caps for every seam, one from each slot that shares it, their heights
     * kept, and a walk that moves the root.
     *
     * @throws Exception If something can't be written or read.
     */
    @Test
    void testMannequins() throws Exception {
        CharacterRegistry registry = BuiltInContent.loadWith(List.of()).registry();
        Rig biped = registry.get(Rig.class, Id.parse("ikala:rig/biped"));
        BodyPlan plan = registry.get(BodyPlan.class, Id.parse("ikala:biped"));
        for (float scale : new float[] {1, ArtFixtures.FEMALE_SCALE}) {
            String body = "mannequin at " + scale;
            Path file = temp.resolve("mannequin_" + scale + ".glb");
            ArtFixtures.mannequin(biped, plan, scale).write(file);
            ImportedCharacter character = GltfImporter.read(file).onRig(biped);

            List<String> names =
                    character.parts().stream().map(ImportedCharacter.Part::name).toList();
            Map<String, Set<String>> capsBySeam = new HashMap<>();
            Map<String, Set<String>> slotsBySeam = new HashMap<>();
            for (BodyPlan.Slot slot : plan.slots()) {
                String mesh = ArtFixtures.MESH_PREFIX + slot.id();
                Assertions.assertTrue(
                        names.stream().anyMatch(n -> n.equals(mesh) || n.startsWith(mesh + ".")),
                        body + " has no part for " + slot.id());
                for (String seam : slot.seams()) {
                    slotsBySeam.computeIfAbsent(seam, s -> new TreeSet<>()).add(slot.id());
                    if (names.contains(PartAssembler.capMesh(mesh, seam))) {
                        capsBySeam.computeIfAbsent(seam, s -> new TreeSet<>()).add(slot.id());
                    }
                }
            }
            Assertions.assertEquals(slotsBySeam, capsBySeam, body);
            slotsBySeam.forEach(
                    (seam, slots) -> Assertions.assertEquals(2, slots.size(), seam + " " + slots));
            // Every cap is one of those
            long caps = names.stream().filter(n -> n.contains(PartAssembler.CAP_INFIX)).count();
            Assertions.assertEquals(
                    capsBySeam.values().stream().mapToInt(Set::size).sum(), caps, body);

            Assertions.assertNotNull(character.clip(ArtFixtures.IDLE));
            ImportedCharacter.ClipData walk = character.clip(ArtFixtures.WALK);
            Assertions.assertEquals(ArtFixtures.WALK_DURATION, walk.duration(), 0.05);
            Assertions.assertEquals("root", walk.translations().getFirst().bone());

            float top = Float.NEGATIVE_INFINITY;
            for (ImportedCharacter.Part part : character.parts()) {
                top = Math.max(top, part.max().y);
            }
            Assertions.assertEquals(ArtFixtures.HEIGHT * scale, top, 0.01, body);
            Skeleton skeleton = character.skeleton();
            Pose pose = new Pose(skeleton);
            walk.bind(skeleton).sample(ArtFixtures.WALK_DURATION / 4, pose);
            PoseSolver solver = new PoseSolver(skeleton);
            solver.solve(pose, Proportions.neutral(skeleton));
            // A quarter of the way through the cycle, the root has walked a quarter of the way
            Vector3f root = solver.model(0).getTranslation(new Vector3f());
            Assertions.assertEquals(
                    ArtFixtures.WALK_SPEED * ArtFixtures.WALK_DURATION / 4,
                    root.length(),
                    0.01,
                    body);
        }
    }

    /**
     * A file of only a skeleton and clips, like the RPG kit's clips kept without its characters,
     * reads with its own skeleton, root first, and every clip, each on the skeleton's bones, and no
     * meshes or images. The run moves its root.
     *
     * @throws Exception If something can't be written or read.
     */
    @Test
    void testClipsOnly() throws Exception {
        CharacterRegistry registry = BuiltInContent.loadWith(List.of()).registry();
        RigMap map = registry.get(RigMap.class, Id.parse("ikala:rig_map/modular_rpg_human"));
        Path file = temp.resolve("clips.glb");
        ArtFixtures.clips(map).write(file);
        ImportedCharacter character = GltfImporter.read(file);
        Assertions.assertEquals(map.bones().size(), character.rig().bones().size());
        Assertions.assertEquals("pelvis", character.rig().bones().getFirst().name());
        Assertions.assertEquals(0, character.parts().size());
        Assertions.assertTrue(character.images().isEmpty());
        Assertions.assertEquals(
                ArtFixtures.CLIP_NAMES,
                character.clips().stream().map(ImportedCharacter.ClipData::name).toList());
        Skeleton skeleton = character.skeleton();
        for (ImportedCharacter.ClipData clip : character.clips()) {
            clip.bind(skeleton);
            Assertions.assertFalse(clip.rotations().isEmpty(), clip.name());
            clip.rotations()
                    .forEach(
                            track ->
                                    Assertions.assertTrue(
                                            skeleton.index(track.bone()) >= 0, track.bone()));
            clip.translations()
                    .forEach(
                            track ->
                                    Assertions.assertTrue(
                                            skeleton.index(track.bone()) >= 0, track.bone()));
        }
        ImportedCharacter.ClipData run = character.clip(ArtFixtures.RUN);
        Assertions.assertEquals("pelvis", run.translations().getFirst().bone());
    }
}
