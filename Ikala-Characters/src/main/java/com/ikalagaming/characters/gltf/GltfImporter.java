package com.ikalagaming.characters.gltf;

import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.definition.Rig;
import com.ikalagaming.characters.pose.Clip;
import com.ikalagaming.characters.pose.Skeleton;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reads a skinned character from glTF: the first skin's joints become the rig, every mesh skinned
 * to it becomes a part, and every animation of its joints becomes a clip.
 *
 * <ul>
 *   <li>Model space is the file's scene space: Y up, in meters. The root bone's rest is its
 *       transform in the scene, so whatever is above it, like an armature node, is folded in.
 *   <li>Vertices are moved into model space at rest through the skin's inverse bind matrices, so
 *       the file's bind pose needn't match the bones' rest pose.
 *   <li>Bones mustn't be scaled; apply scales before exporting.
 *   <li>Clips keep every rotation track, and translation tracks only for bones that move, like the
 *       root. Scale tracks are ignored.
 *   <li>Materials keep their base color, normal, metal-roughness and emissive textures. Occlusion
 *       is kept only packed into the metal-roughness image's red channel. Normal maps need the
 *       file's tangents; without them, tangents point any way across the normal.
 * </ul>
 *
 * @author Ches Burks
 */
@Slf4j
public final class GltfImporter {
    /** How far a bone's scale may be from 1. */
    private static final float SCALE_TOLERANCE = 1e-3f;

    /** How far a translation key may be from the rest translation and still count as still. */
    private static final float STILL_TOLERANCE = 1e-4f;

    /** The shortest a clip can be, for single-key poses. */
    private static final float MIN_DURATION = 1e-3f;

    /** The namespace of rigs made from imported files. */
    public static final String RIG_NAMESPACE = "imported";

    /** What the names of a layer's morph targets for clothing forms start with, then a slot. */
    public static final String FORM_TARGET_PREFIX = "form:";

    /** The field for a glTF object's extra data. */
    public static final String EXTRAS = "extras";

    /** The field in a mesh's extras naming its morph targets. */
    public static final String TARGET_NAMES = "targetNames";

    /** The extension that scales a material's emissive factor past 1. */
    public static final String EMISSIVE_STRENGTH = "KHR_materials_emissive_strength";

    /** The field listing a node's children. */
    private static final String CHILDREN = "children";

    /** The text that starts errors about a node, before its index. */
    private static final String THE_NODE = "The node ";

    /** The text that starts errors about a mesh, before its name. */
    private static final String THE_MESH = "The mesh ";

    /** The field and animation channel path for a node's translation. */
    public static final String TRANSLATION = "translation";

    /** The field and animation channel path for a node's rotation. */
    public static final String ROTATION = "rotation";

    /** The vertex attribute for positions. */
    public static final String POSITION = "POSITION";

    /** The glTF primitive mode for triangle lists. */
    private static final int TRIANGLES = 4;

    /** The file being read. */
    private final GltfFile file;

    /** Each node's parent, or -1. */
    private final int[] parents;

    /** Each node's transform relative to its parent. */
    private final Matrix4f[] locals;

    /** Each node's transform in the scene. */
    private final Matrix4f[] worlds;

    /**
     * Set up to read a file.
     *
     * @param file The file.
     */
    private GltfImporter(GltfFile file) {
        this.file = file;
        final int nodes = file.count(GltfFile.NODES);
        parents = new int[nodes];
        Arrays.fill(parents, -1);
        locals = new Matrix4f[nodes];
        worlds = new Matrix4f[nodes];
        for (int n = 0; n < nodes; ++n) {
            JsonObject node = file.get(GltfFile.NODES, n);
            locals[n] = localMatrix(node);
            for (JsonElement element : GltfFile.array(node, CHILDREN)) {
                int child = GltfJson.integer(element, CHILDREN);
                if (child < 0 || child >= nodes) {
                    throw new IllegalArgumentException(
                            THE_NODE + n + " names the missing child " + child);
                }
                if (child == n || parents[child] >= 0) {
                    // glTF nodes form trees: each node has at most one parent, never itself
                    throw new IllegalArgumentException(
                            THE_NODE + child + " has more than one parent or is its own child");
                }
                parents[child] = n;
            }
        }
        for (int n = 0; n < nodes; ++n) {
            world(n);
        }
    }

    /**
     * Read a character from a file.
     *
     * @param path The {@code .glb} or {@code .gltf} file.
     * @return The character.
     * @throws IOException If the file can't be read.
     * @throws IllegalArgumentException If it holds no usable skinned character or clips.
     */
    public static ImportedCharacter read(@NonNull Path path) throws IOException {
        String fileName = path.getFileName().toString();
        int dot = fileName.lastIndexOf('.');
        return read(GltfFile.read(path), dot > 0 ? fileName.substring(0, dot) : fileName);
    }

    /**
     * Read a character from an already parsed file.
     *
     * @param file The file.
     * @param name What to call the character.
     * @return The character.
     * @throws IllegalArgumentException If it holds no usable skinned character or clips.
     */
    public static ImportedCharacter read(@NonNull GltfFile file, @NonNull String name) {
        if (file.count("skins") == 0) {
            throw new IllegalArgumentException("The file has no skin to make a skeleton from");
        }
        return new GltfImporter(file).character(name);
    }

    /**
     * Work out a node's scene transform, and its parents' on the way. Walks up without recursion,
     * so a deep hierarchy can't overflow the stack.
     *
     * @param node The node.
     * @return The transform.
     * @throws IllegalArgumentException If the node's parents loop back around.
     */
    private Matrix4f world(int node) {
        if (worlds[node] != null) {
            return worlds[node];
        }
        // The node and the parents above it with no transform yet, nearest first
        Deque<Integer> chain = new ArrayDeque<>();
        int at = node;
        while (at >= 0 && worlds[at] == null) {
            chain.push(at);
            if (chain.size() > parents.length) {
                throw new IllegalArgumentException(THE_NODE + node + " is in a loop of parents");
            }
            at = parents[at];
        }
        while (!chain.isEmpty()) {
            int next = chain.pop();
            worlds[next] =
                    parents[next] < 0
                            ? new Matrix4f(locals[next])
                            : new Matrix4f(worlds[parents[next]]).mul(locals[next]);
        }
        return worlds[node];
    }

    /**
     * A node's transform relative to its parent.
     *
     * @param node The node's JSON.
     * @return The transform.
     */
    private static Matrix4f localMatrix(JsonObject node) {
        if (node.has("matrix")) {
            return new Matrix4f().set(transform(node, "matrix", new float[16]));
        }
        float[] t = transform(node, TRANSLATION, 0, 0, 0);
        float[] r = transform(node, ROTATION, 0, 0, 0, 1);
        float[] s = transform(node, "scale", 1, 1, 1);
        return new Matrix4f()
                .translationRotateScale(t[0], t[1], t[2], r[0], r[1], r[2], r[3], s[0], s[1], s[2]);
    }

    /**
     * Read one of a node's transforms, which hold a set count of numbers.
     *
     * @param node The node's JSON.
     * @param name The field.
     * @param missing What it is if the node leaves it out.
     * @return The numbers, as many as are given for a missing one.
     * @throws IllegalArgumentException If it holds another count.
     */
    private static float[] transform(JsonObject node, String name, float... missing) {
        if (!node.has(name)) {
            return missing;
        }
        float[] values = floats(GltfJson.array(node, name));
        if (values.length != missing.length) {
            throw new IllegalArgumentException(
                    "A node's "
                            + name
                            + " has "
                            + values.length
                            + " numbers, not "
                            + missing.length);
        }
        return values;
    }

    /**
     * Read a JSON array of numbers.
     *
     * @param array The array.
     * @return The numbers.
     */
    private static float[] floats(JsonArray array) {
        float[] values = new float[array.size()];
        for (int i = 0; i < values.length; ++i) {
            values[i] = GltfJson.number(array.get(i), "numbers");
        }
        return values;
    }

    /**
     * Read everything.
     *
     * @param name What to call the character.
     * @return The character.
     */
    private ImportedCharacter character(String name) {
        JsonObject skin = file.get("skins", 0);
        int[] joints = intArray(GltfJson.array(skin, "joints"));
        Map<Integer, Integer> skinIndexOfNode = new HashMap<>();
        for (int i = 0; i < joints.length; ++i) {
            if (joints[i] < 0 || joints[i] >= parents.length) {
                throw new IllegalArgumentException(
                        "The skin names the missing node " + joints[i] + " as a joint");
            }
            if (skinIndexOfNode.put(joints[i], i) != null) {
                throw new IllegalArgumentException(
                        "The skin names the node " + joints[i] + " as a joint twice");
            }
        }

        // Bones in parents-first order, from the one root
        List<Integer> roots = new ArrayList<>();
        for (int joint : joints) {
            if (parents[joint] < 0 || !skinIndexOfNode.containsKey(parents[joint])) {
                roots.add(joint);
            }
        }
        if (roots.size() != 1) {
            throw new IllegalArgumentException(
                    "The skeleton needs exactly one root bone, not " + roots.size());
        }
        List<Integer> order = new ArrayList<>();
        Deque<Integer> pending = new ArrayDeque<>(roots);
        while (!pending.isEmpty()) {
            int node = pending.removeFirst();
            order.add(node);
            for (JsonElement child : GltfFile.array(file.get(GltfFile.NODES, node), CHILDREN)) {
                if (skinIndexOfNode.containsKey(GltfJson.integer(child, CHILDREN))) {
                    pending.addLast(GltfJson.integer(child, CHILDREN));
                }
            }
        }
        if (order.size() != joints.length) {
            throw new IllegalArgumentException("Some of the skin's joints aren't under its root");
        }
        Map<Integer, Integer> rigIndexOfNode = new HashMap<>();
        for (int i = 0; i < order.size(); ++i) {
            rigIndexOfNode.put(order.get(i), i);
        }
        int[] skinToRig = new int[joints.length];
        for (int i = 0; i < joints.length; ++i) {
            skinToRig[i] = rigIndexOfNode.get(joints[i]);
        }

        // Rest transforms, and model space rest matrices for baking vertices
        List<Rig.Bone> bones = new ArrayList<>();
        Map<String, Skeleton.Rest> rest = new LinkedHashMap<>();
        Matrix4f[] restModel = new Matrix4f[order.size()];
        for (int i = 0; i < order.size(); ++i) {
            int node = order.get(i);
            String boneName = nodeName(node, "bone");
            String parentName = i == 0 ? null : nodeName(parents[node], "bone");
            Matrix4f transform = i == 0 ? worlds[node] : locals[node];
            Vector3f scale = transform.getScale(new Vector3f());
            if (Math.abs(scale.x - 1) > SCALE_TOLERANCE
                    || Math.abs(scale.y - 1) > SCALE_TOLERANCE
                    || Math.abs(scale.z - 1) > SCALE_TOLERANCE) {
                throw new IllegalArgumentException(
                        "The bone "
                                + boneName
                                + " is scaled by "
                                + scale
                                + "; apply scales before exporting");
            }
            Vector3f translation = transform.getTranslation(new Vector3f());
            Quaternionf rotation = transform.getNormalizedRotation(new Quaternionf());
            rest.put(boneName, new Skeleton.Rest(translation, rotation));
            bones.add(new Rig.Bone(boneName, parentName, Rig.BoneKind.DEFORM));
            Matrix4f local = new Matrix4f().translationRotate(translation, rotation);
            restModel[i] =
                    i == 0
                            ? local
                            : new Matrix4f(restModel[rigIndexOfNode.get(parents[node])]).mul(local);
        }
        Rig rig = new Rig(new Id(RIG_NAMESPACE, "rig/" + sanitize(name)), List.copyOf(bones));

        // Each joint's matrix from the file's bind pose to model space at rest
        Matrix4f[] bindToRest = new Matrix4f[joints.length];
        float[] inverseBinds =
                skin.has("inverseBindMatrices")
                        ? file.floats(GltfJson.integer(skin, "inverseBindMatrices"))
                        : null;
        if (inverseBinds != null && inverseBinds.length < joints.length * 16) {
            throw new IllegalArgumentException(
                    "The skin has fewer inverse bind matrices than joints");
        }
        for (int i = 0; i < joints.length; ++i) {
            Matrix4f inverseBind =
                    inverseBinds == null
                            ? new Matrix4f()
                            : new Matrix4f().set(inverseBinds, i * 16);
            bindToRest[i] = new Matrix4f(restModel[skinToRig[i]]).mul(inverseBind);
        }

        List<ImportedCharacter.Part> parts = new ArrayList<>();
        for (int n = 0; n < file.count(GltfFile.NODES); ++n) {
            JsonObject node = file.get(GltfFile.NODES, n);
            if (!node.has("mesh") || !node.has("skin") || GltfJson.integer(node, "skin") != 0) {
                if (node.has("mesh")) {
                    log.warn(
                            "Skipping the mesh on {}, which isn't skinned to the skeleton",
                            nodeName(n, "node"));
                }
                continue;
            }
            JsonObject mesh = file.get("meshes", GltfJson.integer(node, "mesh"));
            JsonArray primitives = GltfJson.array(mesh, "primitives");
            String meshName =
                    mesh.has("name") ? GltfJson.string(mesh, "name") : nodeName(n, "mesh");
            List<String> targetNames = targetNames(mesh);
            for (int p = 0; p < primitives.size(); ++p) {
                String partName = primitives.size() == 1 ? meshName : meshName + "." + p;
                parts.add(
                        part(
                                partName,
                                GltfJson.object(primitives.get(p), "primitives"),
                                targetNames,
                                skinToRig,
                                bindToRest));
            }
        }
        List<ImportedCharacter.ClipData> clips = new ArrayList<>();
        for (int a = 0; a < file.count("animations"); ++a) {
            ImportedCharacter.ClipData clip = clip(a, order, rigIndexOfNode, rest);
            if (clip != null) {
                clips.add(clip);
            }
        }
        // A file of only a skeleton and clips is a set of animations, with nothing to draw
        if (parts.isEmpty() && clips.isEmpty()) {
            throw new IllegalArgumentException(
                    "No mesh is skinned to the skeleton, and it has no clips");
        }
        return new ImportedCharacter(
                name, rig, rest, List.copyOf(parts), List.copyOf(clips), materials(), images());
    }

    /**
     * Read one skinned triangle list as a part, moved into model space at rest.
     *
     * @param name The part's name.
     * @param primitive The primitive's JSON.
     * @param targetNames The mesh's morph targets' names, in order; empty if they have none.
     * @param skinToRig Rig bone index by skin joint index.
     * @param bindToRest Each skin joint's matrix from bind pose to model space at rest.
     * @return The part.
     */
    private ImportedCharacter.Part part(
            String name,
            JsonObject primitive,
            List<String> targetNames,
            int[] skinToRig,
            Matrix4f[] bindToRest) {
        if (primitive.has("mode") && GltfJson.integer(primitive, "mode") != TRIANGLES) {
            throw new IllegalArgumentException(THE_MESH + name + " isn't made of triangles");
        }
        JsonObject attributes = GltfJson.object(primitive, "attributes");
        for (String needed : new String[] {POSITION, "NORMAL", "JOINTS_0", "WEIGHTS_0"}) {
            if (!attributes.has(needed)) {
                throw new IllegalArgumentException(THE_MESH + name + " has no " + needed);
            }
        }
        float[] positions = file.floats(GltfJson.integer(attributes, POSITION));
        float[] normals = file.floats(GltfJson.integer(attributes, "NORMAL"));
        float[] tangents =
                attributes.has("TANGENT")
                        ? file.floats(GltfJson.integer(attributes, "TANGENT"))
                        : null;
        float[] uvs =
                attributes.has("TEXCOORD_0")
                        ? file.floats(GltfJson.integer(attributes, "TEXCOORD_0"))
                        : null;
        int[] skinJoints = file.ints(GltfJson.integer(attributes, "JOINTS_0"));
        float[] weights = file.floats(GltfJson.integer(attributes, "WEIGHTS_0"));
        // Characters are drawn with four influences a vertex; further sets are dropped, and the
        // four kept are normalized below, which changes how those vertices bend
        if (attributes.has("JOINTS_1") || attributes.has("WEIGHTS_1")) {
            log.warn(
                    "The mesh {} has more than four bone influences a vertex; only the first four"
                            + " are kept",
                    name);
        }
        for (float weight : weights) {
            if (weight < 0 || Float.isNaN(weight) || Float.isInfinite(weight)) {
                throw new IllegalArgumentException(
                        THE_MESH
                                + name
                                + " has the weight "
                                + weight
                                + ", negative or not a number");
            }
        }
        final int count = positions.length / 3;
        if (positions.length != count * 3
                || normals.length != count * 3
                || skinJoints.length != count * 4
                || weights.length != count * 4
                || tangents != null && tangents.length != count * 4
                || uvs != null && uvs.length != count * 2) {
            throw new IllegalArgumentException(THE_MESH + name + " has mismatched attributes");
        }

        // Form targets, by slot or slot and side: moves in the file's bind space, turned as
        // normals are below
        Map<String, float[]> formDeltas = new LinkedHashMap<>();
        Map<String, float[]> formTargets = new LinkedHashMap<>();
        // Morph targets are optional: none reads as an empty list
        JsonArray targets = GltfFile.array(primitive, "targets");
        for (int t = 0; t < targets.size() && t < targetNames.size(); ++t) {
            String targetName = targetNames.get(t);
            JsonObject target = GltfJson.object(targets.get(t), "targets");
            if (targetName.startsWith(FORM_TARGET_PREFIX) && target.has(POSITION)) {
                float[] deltas = file.floats(GltfJson.integer(target, POSITION));
                if (deltas.length == count * 3) {
                    String slot = targetName.substring(FORM_TARGET_PREFIX.length());
                    formDeltas.put(slot, deltas);
                    formTargets.put(slot, new float[count * 3]);
                }
            }
        }

        float[] vertices = new float[count * 14];
        int[] joints = new int[count * 4];
        Matrix4f blend = new Matrix4f();
        Vector3f position = new Vector3f();
        Vector3f normal = new Vector3f();
        Vector3f tangent = new Vector3f();
        Vector3f bitangent = new Vector3f();
        Vector3f min = new Vector3f(Float.POSITIVE_INFINITY);
        Vector3f max = new Vector3f(Float.NEGATIVE_INFINITY);
        for (int v = 0; v < count; ++v) {
            float total = 0;
            for (int b = 0; b < 4; ++b) {
                int skinJoint = skinJoints[v * 4 + b];
                if (skinJoint < 0 || skinJoint >= skinToRig.length) {
                    throw new IllegalArgumentException(
                            THE_MESH
                                    + name
                                    + " names the joint "
                                    + skinJoint
                                    + ", past the skin's");
                }
                joints[v * 4 + b] = skinToRig[skinJoint];
                total += Math.max(0, weights[v * 4 + b]);
            }
            if (total > 0) {
                // The weighted sum of the joints' affine matrices, with the weights scaled to 1
                blend.zero();
                for (int b = 0; b < 4; ++b) {
                    float weight = weights[v * 4 + b];
                    if (weight > 0) {
                        blend.fma4x3(bindToRest[skinJoints[v * 4 + b]], weight / total);
                    }
                }
                blend.m33(1);
            } else {
                blend.set(bindToRest[skinJoints[v * 4]]);
            }
            blend.transformPosition(
                    positions[v * 3], positions[v * 3 + 1], positions[v * 3 + 2], position);
            blend.transformDirection(normals[v * 3], normals[v * 3 + 1], normals[v * 3 + 2], normal)
                    .normalize();
            for (Map.Entry<String, float[]> entry : formDeltas.entrySet()) {
                float[] delta = entry.getValue();
                blend.transformDirection(delta[v * 3], delta[v * 3 + 1], delta[v * 3 + 2], tangent);
                float[] out = formTargets.get(entry.getKey());
                out[v * 3] = tangent.x;
                out[v * 3 + 1] = tangent.y;
                out[v * 3 + 2] = tangent.z;
            }
            float handedness = 1;
            if (tangents != null) {
                blend.transformDirection(
                                tangents[v * 4], tangents[v * 4 + 1], tangents[v * 4 + 2], tangent)
                        .normalize();
                handedness = tangents[v * 4 + 3] < 0 ? -1 : 1;
            } else {
                // Any direction across the normal, since there is no normal map to follow
                Vector3f across =
                        Math.abs(normal.y) < 0.99f ? new Vector3f(0, 1, 0) : new Vector3f(1, 0, 0);
                normal.cross(across, tangent).normalize();
            }
            normal.cross(tangent, bitangent).mul(handedness);
            int base = v * 14;
            vertices[base] = position.x;
            vertices[base + 1] = position.y;
            vertices[base + 2] = position.z;
            vertices[base + 3] = normal.x;
            vertices[base + 4] = normal.y;
            vertices[base + 5] = normal.z;
            vertices[base + 6] = tangent.x;
            vertices[base + 7] = tangent.y;
            vertices[base + 8] = tangent.z;
            vertices[base + 9] = bitangent.x;
            vertices[base + 10] = bitangent.y;
            vertices[base + 11] = bitangent.z;
            vertices[base + 12] = uvs == null ? 0 : uvs[v * 2];
            vertices[base + 13] = uvs == null ? 0 : uvs[v * 2 + 1];
            min.min(position);
            max.max(position);
        }

        int[] indices;
        if (primitive.has("indices")) {
            indices = file.ints(GltfJson.integer(primitive, "indices"));
        } else {
            indices = new int[count];
            for (int i = 0; i < count; ++i) {
                indices[i] = i;
            }
        }
        if (indices.length % 3 != 0) {
            throw new IllegalArgumentException(
                    THE_MESH + name + " has " + indices.length + " indices, not whole triangles");
        }
        for (int index : indices) {
            // Unsigned 32 bit indices past 2^31 read as negative
            if (index < 0 || index >= count) {
                throw new IllegalArgumentException(
                        THE_MESH
                                + name
                                + " names the vertex "
                                + Integer.toUnsignedString(index)
                                + " of "
                                + count);
            }
        }
        int material = primitive.has("material") ? GltfJson.integer(primitive, "material") : -1;
        if (material < -1 || material >= file.count(GltfFile.MATERIALS)) {
            throw new IllegalArgumentException(
                    THE_MESH + name + " names the missing material " + material);
        }
        return new ImportedCharacter.Part(
                name, vertices, joints, weights, indices, material, min, max, formTargets);
    }

    /**
     * A mesh's morph targets' names, which Blender and most exporters put in its extras.
     *
     * @param mesh The mesh's JSON.
     * @return The names, in order; empty if there are none.
     */
    private static List<String> targetNames(JsonObject mesh) {
        List<String> names = new ArrayList<>();
        if (mesh.has(EXTRAS) && GltfJson.object(mesh, EXTRAS).has(TARGET_NAMES)) {
            GltfJson.array(GltfJson.object(mesh, EXTRAS), TARGET_NAMES)
                    .forEach(name -> names.add(GltfJson.string(name, TARGET_NAMES)));
        }
        return names;
    }

    /**
     * Read one animation's tracks for the skeleton's bones.
     *
     * @param animation The animation's index.
     * @param order The bones' nodes, in rig order.
     * @param rigIndexOfNode Rig bone index by node.
     * @param rest Each bone's rest transform.
     * @return The clip, or null if it moves none of the skeleton's bones.
     */
    private ImportedCharacter.ClipData clip(
            int animation,
            List<Integer> order,
            Map<Integer, Integer> rigIndexOfNode,
            Map<String, Skeleton.Rest> rest) {
        JsonObject json = file.get("animations", animation);
        String clipName = json.has("name") ? GltfJson.string(json, "name") : "clip " + animation;
        JsonArray samplers = GltfJson.array(json, "samplers");
        List<Clip.RotationTrack> rotations = new ArrayList<>();
        List<Clip.TranslationTrack> translations = new ArrayList<>();
        float start = Float.POSITIVE_INFINITY;
        float end = Float.NEGATIVE_INFINITY;
        int rootNode = order.getFirst();
        // The root's keys are relative to whatever is above it, which its rest folds in
        Matrix4f above = parents[rootNode] < 0 ? new Matrix4f() : worlds[parents[rootNode]];
        Quaternionf aboveRotation = above.getNormalizedRotation(new Quaternionf());

        List<Object[]> raw = new ArrayList<>();
        for (JsonElement element : GltfJson.array(json, "channels")) {
            JsonObject channel = GltfJson.object(element, "channels");
            JsonObject target = GltfJson.object(channel, "target");
            if (!target.has("node")
                    || !rigIndexOfNode.containsKey(GltfJson.integer(target, "node"))) {
                continue;
            }
            String path = GltfJson.string(target, "path");
            if (!ROTATION.equals(path) && !TRANSLATION.equals(path)) {
                continue;
            }
            int samplerIndex = GltfJson.integer(channel, "sampler");
            if (samplerIndex < 0 || samplerIndex >= samplers.size()) {
                throw new IllegalArgumentException(
                        "The clip " + clipName + " names the missing sampler " + samplerIndex);
            }
            JsonObject sampler = GltfJson.object(samplers.get(samplerIndex), "samplers");
            float[] times = file.floats(GltfJson.integer(sampler, "input"));
            float[] values = file.floats(GltfJson.integer(sampler, "output"));
            int size = ROTATION.equals(path) ? 4 : 3;
            if (sampler.has("interpolation")
                    && "CUBICSPLINE".equals(GltfJson.string(sampler, "interpolation"))) {
                if (values.length != times.length * 3 * size) {
                    // Too few for tangent, value, tangent per key; skipped like other misfits
                    continue;
                }
                // Tangent, value, tangent per key; keep the values
                float[] kept = new float[times.length * size];
                for (int k = 0; k < times.length; ++k) {
                    System.arraycopy(values, (k * 3 + 1) * size, kept, k * size, size);
                }
                values = kept;
            }
            if (times.length == 0 || values.length != times.length * size) {
                continue;
            }
            start = Math.min(start, times[0]);
            end = Math.max(end, times[times.length - 1]);
            raw.add(new Object[] {GltfJson.integer(target, "node"), path, times, values});
        }
        if (raw.isEmpty()) {
            return null;
        }

        Vector3f scratch = new Vector3f();
        Quaternionf rotation = new Quaternionf();
        for (Object[] track : raw) {
            int node = (Integer) track[0];
            String path = (String) track[1];
            float[] times = ((float[]) track[2]).clone();
            float[] values = ((float[]) track[3]).clone();
            for (int k = 0; k < times.length; ++k) {
                times[k] -= start;
            }
            int kept = keepIncreasing(times, values, values.length / times.length);
            times = Arrays.copyOf(times, kept);
            String bone = nodeName(node, "bone");
            boolean root = node == rootNode;
            if (ROTATION.equals(path)) {
                if (root) {
                    for (int k = 0; k < times.length; ++k) {
                        rotation.set(
                                values[k * 4],
                                values[k * 4 + 1],
                                values[k * 4 + 2],
                                values[k * 4 + 3]);
                        aboveRotation.mul(rotation, rotation).normalize();
                        values[k * 4] = rotation.x;
                        values[k * 4 + 1] = rotation.y;
                        values[k * 4 + 2] = rotation.z;
                        values[k * 4 + 3] = rotation.w;
                    }
                }
                rotations.add(
                        new Clip.RotationTrack(
                                bone, times, Arrays.copyOf(values, times.length * 4)));
            } else {
                if (root) {
                    for (int k = 0; k < times.length; ++k) {
                        above.transformPosition(
                                values[k * 3], values[k * 3 + 1], values[k * 3 + 2], scratch);
                        values[k * 3] = scratch.x;
                        values[k * 3 + 1] = scratch.y;
                        values[k * 3 + 2] = scratch.z;
                    }
                }
                if (moves(values, times.length, rest.get(bone).translation())) {
                    translations.add(
                            new Clip.TranslationTrack(
                                    bone, times, Arrays.copyOf(values, times.length * 3)));
                }
            }
        }
        String lower = clipName.toLowerCase(Locale.ROOT);
        boolean looping = !lower.contains("death") && !lower.contains("die");
        return new ImportedCharacter.ClipData(
                clipName, Math.max(end - start, MIN_DURATION), looping, rotations, translations);
    }

    /**
     * Drop keys whose time isn't after the last one kept, which some exporters repeat, moving the
     * times and values of the keys after them down together.
     *
     * @param times The times, changed: the ones kept come first and strictly increase.
     * @param values The values of every key, changed to match the times.
     * @param size How many values a key has.
     * @return How many keys were kept.
     */
    private static int keepIncreasing(float[] times, float[] values, int size) {
        /*
         * The first key at a time is kept: it is where the motion before was authored to arrive, so
         * only the jump to the later one is lost, and a stray repeat at the end doesn't replace the
         * last pose. Going by the last key kept, not the one before, also drops keys that go back
         * in time until the track passes where it had got to.
         */
        int count = 1;
        for (int k = 1; k < times.length; ++k) {
            if (times[k] > times[count - 1]) {
                times[count] = times[k];
                System.arraycopy(values, k * size, values, count * size, size);
                ++count;
            }
        }
        return count;
    }

    /**
     * Whether a translation track ever leaves the rest translation.
     *
     * @param values The keys.
     * @param keys How many keys.
     * @param restTranslation The rest translation.
     * @return True if it moves.
     */
    private static boolean moves(float[] values, int keys, org.joml.Vector3fc restTranslation) {
        for (int k = 0; k < keys; ++k) {
            if (Math.abs(values[k * 3] - restTranslation.x()) > STILL_TOLERANCE
                    || Math.abs(values[k * 3 + 1] - restTranslation.y()) > STILL_TOLERANCE
                    || Math.abs(values[k * 3 + 2] - restTranslation.z()) > STILL_TOLERANCE) {
                return true;
            }
        }
        return false;
    }

    /**
     * Read the materials.
     *
     * @return The materials, in file order.
     */
    private List<ImportedCharacter.MaterialData> materials() {
        List<ImportedCharacter.MaterialData> materials = new ArrayList<>();
        for (int m = 0; m < file.count(GltfFile.MATERIALS); ++m) {
            JsonObject material = file.get(GltfFile.MATERIALS, m);
            JsonObject pbr =
                    material.has("pbrMetallicRoughness")
                            ? GltfJson.object(material, "pbrMetallicRoughness")
                            : new JsonObject();
            float[] color =
                    pbr.has("baseColorFactor")
                            ? floats(GltfJson.array(pbr, "baseColorFactor"))
                            : new float[] {1, 1, 1, 1};
            int orm = textureImage(pbr, "metallicRoughnessTexture");
            int occlusion = textureImage(material, "occlusionTexture");
            if (occlusion >= 0 && occlusion != orm) {
                // The renderer takes occlusion only packed with roughness and metalness
                log.debug("Material {} has its occlusion in a separate image, left out", m);
            }
            float[] emissive =
                    material.has("emissiveFactor")
                            ? floats(GltfJson.array(material, "emissiveFactor"))
                            : new float[3];
            JsonObject extensions =
                    material.has("extensions")
                            ? GltfJson.object(material, "extensions")
                            : new JsonObject();
            if (extensions.has(EMISSIVE_STRENGTH)) {
                JsonObject strength = GltfJson.object(extensions, EMISSIVE_STRENGTH);
                float scale =
                        strength.has("emissiveStrength")
                                ? GltfJson.number(strength, "emissiveStrength")
                                : 1;
                for (int c = 0; c < emissive.length; ++c) {
                    emissive[c] *= scale;
                }
            }
            materials.add(
                    new ImportedCharacter.MaterialData(
                            material.has("name")
                                    ? GltfJson.string(material, "name")
                                    : "material " + m,
                            color,
                            textureImage(pbr, "baseColorTexture"),
                            pbr.has("metallicFactor") ? GltfJson.number(pbr, "metallicFactor") : 1,
                            pbr.has("roughnessFactor")
                                    ? GltfJson.number(pbr, "roughnessFactor")
                                    : 1,
                            -1,
                            textureImage(material, "normalTexture"),
                            orm,
                            orm >= 0 && occlusion == orm,
                            textureImage(material, "emissiveTexture"),
                            emissive));
        }
        return materials;
    }

    /**
     * The image a material's texture reference uses.
     *
     * @param owner The object holding the reference, like the material or its pbrMetallicRoughness.
     * @param field The reference's field, like "normalTexture".
     * @return The image's index, or -1 if there is no such texture or it has no image.
     */
    private int textureImage(JsonObject owner, String field) {
        if (!owner.has(field)) {
            return -1;
        }
        JsonObject texture =
                file.get("textures", GltfJson.integer(GltfJson.object(owner, field), "index"));
        if (!texture.has("source")) {
            return -1;
        }
        int source = GltfJson.integer(texture, "source");
        if (source < 0 || source >= file.count(GltfFile.IMAGES)) {
            throw new IllegalArgumentException("A texture names the missing image " + source);
        }
        return source;
    }

    /**
     * Read the images, embedded or beside the file.
     *
     * @return The images, in file order.
     */
    private List<ImportedCharacter.ImageData> images() {
        List<ImportedCharacter.ImageData> images = new ArrayList<>();
        for (int i = 0; i < file.count(GltfFile.IMAGES); ++i) {
            JsonObject image = file.get(GltfFile.IMAGES, i);
            String name = image.has("name") ? GltfJson.string(image, "name") : "image " + i;
            String mime = image.has("mimeType") ? GltfJson.string(image, "mimeType") : null;
            byte[] bytes;
            try {
                bytes =
                        image.has("bufferView")
                                ? file.bufferViewBytes(GltfJson.integer(image, "bufferView"))
                                : file.uriBytes(GltfJson.string(image, "uri"));
            } catch (IOException e) {
                log.warn("Couldn't read the image {}: {}", name, e.getMessage());
                bytes = new byte[0];
            }
            images.add(new ImportedCharacter.ImageData(name, mime, bytes));
        }
        return images;
    }

    /**
     * A node's name.
     *
     * @param node The node.
     * @param what What it is, for a made-up name.
     * @return Its name, or one made from its index.
     */
    private String nodeName(int node, String what) {
        JsonObject json = file.get(GltfFile.NODES, node);
        return json.has("name") ? GltfJson.string(json, "name") : what + "_" + node;
    }

    /**
     * Read a JSON array of integers.
     *
     * @param array The array.
     * @return The integers.
     */
    private static int[] intArray(JsonArray array) {
        int[] values = new int[array.size()];
        for (int i = 0; i < values.length; ++i) {
            values[i] = GltfJson.integer(array.get(i), "numbers");
        }
        return values;
    }

    /**
     * Turn a name into an ID path segment.
     *
     * @param name The name.
     * @return Lowercase letters, digits, _ and -.
     */
    static String sanitize(String name) {
        String cleaned = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "_");
        return cleaned.isEmpty() ? "unnamed" : cleaned;
    }
}
