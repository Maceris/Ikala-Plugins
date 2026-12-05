package com.ikalagaming.characters;

import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.definition.BodyPlan;
import com.ikalagaming.characters.definition.Rig;
import com.ikalagaming.characters.definition.RigMap;
import com.ikalagaming.characters.gltf.GlbBuilder;
import com.ikalagaming.characters.gltf.GltfImporter;
import com.ikalagaming.characters.pose.Skeleton;
import com.ikalagaming.characters.registry.CharacterRegistry;
import com.ikalagaming.characters.view.CharacterFiles;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;

/**
 * Writes the test art: small skinned glTF files made in code, so the plugin's tests read no
 * exported art. Each is a handful of boxes on the built-in biped rig's rest skeleton, or on a
 * skeleton of its own, with the meshes, materials, images and clips the definitions in {@code
 * src/test/resources/fixtures/characters} name.
 *
 * <ul>
 *   <li>{@value #MALE} and {@value #FEMALE}: a mannequin with a box for each of the plan's slots,
 *       named {@value #MESH_PREFIX} then the slot, and a cap for each of its seams; the head has a
 *       second primitive for the eyes, with their own material. Clips {@value #IDLE} and {@value
 *       #WALK}, which walks the root {@value #WALK_SPEED} m along z in {@value #WALK_DURATION} s.
 *   <li>{@value #SHIRT}: a closed shirt over the torso and arms, with a form target per slot, and
 *       an unused mesh with its own material and image.
 *   <li>{@value #GOLEM_ARM}: a bulky left arm.
 *   <li>{@value #GAUNTLET}: a left hand with a closed cuff over the forearm's far end.
 *   <li>{@value #EXTENSIONS}: wings, a cape, and a tail made on a chain {@value #TAIL_CHAIN} times
 *       the rig's.
 *   <li>{@value #HAT}: a hat on the head with a base color image, and a tint mask for it.
 *   <li>{@value #WEAPONS}: held items on a one bone skeleton.
 *   <li>{@value #CLIPS}: only a skeleton and clips, on the bones the built-in rig map moves onto
 *       the biped.
 * </ul>
 *
 * @author Ches Burks
 */
public final class ArtFixtures {
    /** The male mannequin's file, in the content folder. */
    public static final String MALE = "mannequin/male.glb";

    /** The female mannequin's file. */
    public static final String FEMALE = "mannequin/female.glb";

    /** The shirt's file. */
    public static final String SHIRT = "layer/shirt.glb";

    /** The golem arm's file. */
    public static final String GOLEM_ARM = "body/golem_arm_l.glb";

    /** The gauntlet's file. */
    public static final String GAUNTLET = "armor/gauntlet_l.glb";

    /** The extension parts' file. */
    public static final String EXTENSIONS = "extensions/extensions_male.glb";

    /** The held items' file. */
    public static final String WEAPONS = "weapons/weapons.glb";

    /** The hat's file, whose base color image has a tint mask beside it. */
    public static final String HAT = "accessory/hat.glb";

    /** The hat's mesh, material and image. */
    public static final String HAT_NAME = "hat";

    /** The file of clips on another skeleton. */
    public static final String CLIPS = "animations/rpg_clips.glb";

    /** What the mannequin's meshes' names start with, before the slot. */
    public static final String MESH_PREFIX = "mannequin_";

    /** The mannequin's skin material. */
    public static final String SKIN_MATERIAL = "mannequin";

    /** The mannequin's eye material. */
    public static final String EYE_MATERIAL = "mannequin_eyes";

    /** The tail's mesh in the extensions' file. */
    public static final String TAIL = "test_tail";

    /** The mannequins' idle clip. */
    public static final String IDLE = "idle";

    /** The mannequins' walk clip. */
    public static final String WALK = "walk";

    /** The other skeleton's run clip. */
    public static final String RUN = "run";

    /** The other skeleton's death clip. */
    public static final String DEATH = "death";

    /** The clips on the other skeleton. */
    public static final List<String> CLIP_NAMES = List.of(IDLE, RUN, DEATH);

    /** The male mannequin's height, in meters: the top of its head. */
    public static final float HEIGHT = 2;

    /** How much smaller the female mannequin is. */
    public static final float FEMALE_SCALE = 0.923f;

    /** How fast the walk moves the root, in meters per second. */
    public static final float WALK_SPEED = 1.4f;

    /** How long the walk is, in seconds. */
    public static final float WALK_DURATION = 1;

    /** How much longer the chain the tail was made on is than the rig's. */
    public static final float TAIL_CHAIN = 1.3f;

    /** The held items' meshes. */
    public static final List<String> WEAPON_MESHES = List.of("sword", "two_handed_sword", "shield");

    /** The shirt's base color image. */
    public static final String SHIRT_IMAGE = "shirt";

    /** How far the shirt stands off the body, in meters. */
    public static final float SHIRT_GAP = 0.03f;

    /** How far the shirt's form targets push it out, in meters. */
    public static final float SHIRT_PUSH = 0.05f;

    /** Boxes are split this many times along their length, so regions can split them. */
    private static final int SEGMENTS = 4;

    /** The built-in biped rig. */
    private static final Id BIPED_RIG = Id.parse("ikala:rig/biped");

    /** The built-in biped plan. */
    private static final Id BIPED = Id.parse("ikala:biped");

    /** The built-in rig map the other skeleton's bones are named for. */
    private static final Id RPG_MAP = Id.parse("ikala:rig_map/modular_rpg_human");

    /** Static methods only. */
    private ArtFixtures() {}

    /**
     * Write every file into a content folder.
     *
     * @param folder The folder.
     * @param builtIn The built-in definitions, which give the rig, plan and rig map.
     * @throws IOException If a file can't be written.
     */
    public static void writeAll(Path folder, CharacterRegistry builtIn) throws IOException {
        Rig rig = builtIn.get(Rig.class, BIPED_RIG);
        BodyPlan plan = builtIn.get(BodyPlan.class, BIPED);
        mannequin(rig, plan, 1).write(folder.resolve(MALE));
        mannequin(rig, plan, FEMALE_SCALE).write(folder.resolve(FEMALE));
        shirt(rig, plan).write(folder.resolve(SHIRT));
        golemArm(rig, plan).write(folder.resolve(GOLEM_ARM));
        gauntlet(rig, plan).write(folder.resolve(GAUNTLET));
        extensions(rig).write(folder.resolve(EXTENSIONS));
        weapons().write(folder.resolve(WEAPONS));
        hat(rig).write(folder.resolve(HAT));
        tintMask(folder.resolve(HAT), HAT_NAME);
        clips(builtIn.get(RigMap.class, RPG_MAP)).write(folder.resolve(CLIPS));
    }

    /**
     * A skeleton with meshes, materials, images and clips, written as one file.
     *
     * <p>Bones are the file's first nodes, in order, so a bone's index is its node's and its skin
     * joint's. Vertices are given in model space at rest, and each joint's inverse bind matrix is
     * its rest's inverse, so the importer leaves them where they are.
     */
    public static final class Model {
        /** The bones' names. */
        final List<String> names = new ArrayList<>();

        /** Each bone's parent, or -1. */
        final List<Integer> parents = new ArrayList<>();

        /** Each bone's rest relative to its parent. */
        final List<Skeleton.Rest> rests = new ArrayList<>();

        /** Each bone's rest in model space. */
        final List<Matrix4f> models = new ArrayList<>();

        /** The meshes' primitives, by mesh name. */
        final Map<String, List<Primitive>> meshes = new LinkedHashMap<>();

        /** The materials. */
        final JsonArray materials = new JsonArray();

        /** The images' names and PNG bytes. */
        final Map<String, byte[]> images = new LinkedHashMap<>();

        /** The clips' tracks, by name. */
        final Map<String, List<Track>> clips = new LinkedHashMap<>();

        /**
         * Add a bone, after its parent.
         *
         * @param name Its name.
         * @param parent Its parent's name, or null for the root.
         * @param rest Its rest relative to its parent.
         * @return Its index.
         */
        public int bone(String name, String parent, Skeleton.Rest rest) {
            int parentIndex = parent == null ? -1 : names.indexOf(parent);
            if (parent != null && parentIndex < 0) {
                throw new IllegalArgumentException(name + "'s parent " + parent + " comes later");
            }
            Matrix4f local =
                    new Matrix4f()
                            .translationRotate(
                                    new Vector3f(rest.translation()),
                                    new Quaternionf(rest.rotation()));
            names.add(name);
            parents.add(parentIndex);
            rests.add(rest);
            models.add(parentIndex < 0 ? local : new Matrix4f(models.get(parentIndex)).mul(local));
            return names.size() - 1;
        }

        /**
         * A bone's index.
         *
         * @param name Its name.
         * @return The index.
         * @throws IllegalArgumentException If there is no such bone.
         */
        public int index(String name) {
            int index = names.indexOf(name);
            if (index < 0) {
                throw new IllegalArgumentException("No bone " + name);
            }
            return index;
        }

        /**
         * Where a bone is at rest, in model space.
         *
         * @param name The bone.
         * @return Its position.
         */
        public Vector3f position(String name) {
            return models.get(index(name)).getTranslation(new Vector3f());
        }

        /**
         * Add a material.
         *
         * @param name Its name.
         * @param image Its base color image's name, or null for none.
         * @return Its index.
         */
        public int material(String name, String image) {
            JsonObject material = new JsonObject();
            material.addProperty("name", name);
            JsonObject pbr = new JsonObject();
            JsonArray color = new JsonArray();
            for (float c : new float[] {0.8f, 0.8f, 0.8f, 1}) {
                color.add(c);
            }
            pbr.add("baseColorFactor", color);
            pbr.addProperty("metallicFactor", 0);
            pbr.addProperty("roughnessFactor", 0.5f);
            if (image != null) {
                if (!images.containsKey(image)) {
                    images.put(image, png(images.size()));
                }
                JsonObject texture = new JsonObject();
                texture.addProperty("index", new ArrayList<>(images.keySet()).indexOf(image));
                pbr.add("baseColorTexture", texture);
            }
            material.add("pbrMetallicRoughness", pbr);
            materials.add(material);
            return materials.size() - 1;
        }

        /**
         * Start a mesh's next primitive.
         *
         * @param mesh The mesh's name.
         * @param material Its material's index.
         * @return The primitive, to add shapes to.
         */
        public Primitive primitive(String mesh, int material) {
            Primitive primitive = new Primitive(material);
            meshes.computeIfAbsent(mesh, m -> new ArrayList<>()).add(primitive);
            return primitive;
        }

        /**
         * Add a clip.
         *
         * @param name Its name.
         * @param tracks Its tracks.
         */
        public void clip(String name, List<Track> tracks) {
            clips.put(name, tracks);
        }

        /**
         * Write the file.
         *
         * @param path Where.
         * @throws IOException If it can't be written.
         */
        public void write(Path path) throws IOException {
            GlbBuilder glb = new GlbBuilder();
            List<List<Integer>> children = new ArrayList<>();
            names.forEach(n -> children.add(new ArrayList<>()));
            for (int b = 0; b < names.size(); ++b) {
                if (parents.get(b) >= 0) {
                    children.get(parents.get(b)).add(b);
                }
            }
            for (int b = 0; b < names.size(); ++b) {
                JsonObject node = new JsonObject();
                node.addProperty("name", names.get(b));
                Skeleton.Rest rest = rests.get(b);
                node.add(
                        "translation",
                        numbers(
                                rest.translation().x(),
                                rest.translation().y(),
                                rest.translation().z()));
                node.add(
                        "rotation",
                        numbers(
                                rest.rotation().x(),
                                rest.rotation().y(),
                                rest.rotation().z(),
                                rest.rotation().w()));
                if (!children.get(b).isEmpty()) {
                    JsonArray list = new JsonArray();
                    children.get(b).forEach(list::add);
                    node.add("children", list);
                }
                glb.add(GlbBuilder.NODES, node);
            }

            float[] inverseBinds = new float[names.size() * 16];
            JsonArray joints = new JsonArray();
            for (int b = 0; b < names.size(); ++b) {
                new Matrix4f(models.get(b)).invert().get(inverseBinds, b * 16);
                joints.add(b);
            }
            JsonObject skin = new JsonObject();
            skin.add("joints", joints);
            skin.addProperty("inverseBindMatrices", glb.floats("MAT4", inverseBinds));
            glb.add(GlbBuilder.SKINS, skin);

            JsonArray sceneNodes = new JsonArray();
            sceneNodes.add(0);
            for (Map.Entry<String, List<Primitive>> mesh : meshes.entrySet()) {
                JsonObject json = new JsonObject();
                json.addProperty("name", mesh.getKey());
                JsonArray primitives = new JsonArray();
                List<String> targetNames = new ArrayList<>();
                mesh.getValue().forEach(p -> p.targetNames(targetNames));
                for (Primitive primitive : mesh.getValue()) {
                    primitives.add(primitive.write(glb, targetNames));
                }
                json.add("primitives", primitives);
                if (!targetNames.isEmpty()) {
                    JsonObject extras = new JsonObject();
                    JsonArray list = new JsonArray();
                    targetNames.forEach(list::add);
                    extras.add(GltfImporter.TARGET_NAMES, list);
                    json.add(GltfImporter.EXTRAS, extras);
                }
                int meshIndex = glb.add(GlbBuilder.MESHES, json);
                JsonObject node = new JsonObject();
                node.addProperty("name", mesh.getKey());
                node.addProperty("mesh", meshIndex);
                node.addProperty("skin", 0);
                sceneNodes.add(glb.add(GlbBuilder.NODES, node));
            }
            if (materials.size() > 0) {
                glb.json.add("materials", materials);
            }
            int image = 0;
            for (Map.Entry<String, byte[]> entry : images.entrySet()) {
                JsonObject json = new JsonObject();
                json.addProperty("name", entry.getKey());
                json.addProperty("mimeType", "image/png");
                json.addProperty("bufferView", glb.view(entry.getValue()));
                glb.add("images", json);
                JsonObject texture = new JsonObject();
                texture.addProperty("source", image++);
                glb.add("textures", texture);
            }
            for (Map.Entry<String, List<Track>> clip : clips.entrySet()) {
                glb.add(GlbBuilder.ANIMATIONS, animation(glb, clip.getKey(), clip.getValue()));
            }
            JsonObject scene = new JsonObject();
            scene.add("nodes", sceneNodes);
            glb.add("scenes", scene);
            glb.json.addProperty("scene", 0);
            glb.write(path);
        }

        /**
         * A clip's JSON.
         *
         * @param glb The file, which takes its keys.
         * @param name The clip's name.
         * @param tracks Its tracks.
         * @return The animation.
         */
        private JsonObject animation(GlbBuilder glb, String name, List<Track> tracks) {
            JsonObject animation = new JsonObject();
            animation.addProperty("name", name);
            JsonArray samplers = new JsonArray();
            JsonArray channels = new JsonArray();
            for (Track track : tracks) {
                boolean rotation = track.values().length == track.times().length * 4;
                JsonObject sampler = new JsonObject();
                sampler.addProperty("input", glb.floats("SCALAR", track.times()));
                sampler.addProperty(
                        "output", glb.floats(rotation ? "VEC4" : "VEC3", track.values()));
                samplers.add(sampler);
                JsonObject channel = new JsonObject();
                channel.addProperty("sampler", samplers.size() - 1);
                JsonObject target = new JsonObject();
                target.addProperty("node", index(track.bone()));
                target.addProperty("path", rotation ? "rotation" : "translation");
                channel.add("target", target);
                channels.add(channel);
            }
            animation.add("samplers", samplers);
            animation.add("channels", channels);
            return animation;
        }

        /**
         * A rotation track that turns a bone from its rest about an axis, back and forth: by 0,
         * then the angle, then 0 again, over the times.
         *
         * @param bone The bone.
         * @param duration How long it takes.
         * @param axis The axis, in the bone's parent's space.
         * @param angle The most it turns, in radians.
         * @return The track.
         */
        public Track swing(String bone, float duration, Vector3f axis, float angle) {
            Quaternionf rest = new Quaternionf(rests.get(index(bone)).rotation());
            float[] times = {0, duration / 4, duration / 2, duration * 3 / 4, duration};
            float[] turns = {0, angle, 0, -angle, 0};
            float[] values = new float[times.length * 4];
            for (int k = 0; k < times.length; ++k) {
                Quaternionf turned =
                        new Quaternionf().rotationAxis(turns[k], axis).mul(rest).normalize();
                values[k * 4] = turned.x;
                values[k * 4 + 1] = turned.y;
                values[k * 4 + 2] = turned.z;
                values[k * 4 + 3] = turned.w;
            }
            return new Track(bone, times, values);
        }

        /**
         * A translation track that moves a bone from its rest at a steady speed.
         *
         * @param bone The bone.
         * @param duration How long it takes.
         * @param move How far it goes in that time.
         * @return The track.
         */
        public Track glide(String bone, float duration, Vector3f move) {
            Vector3f rest = new Vector3f(rests.get(index(bone)).translation());
            Vector3f end = new Vector3f(rest).add(move);
            return new Track(
                    bone,
                    new float[] {0, duration},
                    new float[] {rest.x, rest.y, rest.z, end.x, end.y, end.z});
        }
    }

    /**
     * One bone's keys in a clip: translations, three floats a key, or rotations, four.
     *
     * @param bone The bone.
     * @param times The keys' times.
     * @param values The keys' values.
     */
    public record Track(String bone, float[] times, float[] values) {}

    /** One primitive's triangles, all on one material, each vertex on one bone. */
    public static final class Primitive {
        /** Floats per vertex: position, normal and texture coordinates. */
        private static final int FLOATS = 8;

        /** The material's index. */
        private final int material;

        /** The vertices. */
        private final List<float[]> vertices = new ArrayList<>();

        /** Each vertex's bone. */
        private final List<Integer> bones = new ArrayList<>();

        /** Each vertex's form target's name, or null. */
        private final List<String> targets = new ArrayList<>();

        /** Each vertex's move in its form target. */
        private final List<Vector3f> moves = new ArrayList<>();

        /** The triangles. */
        private final List<Integer> indices = new ArrayList<>();

        /**
         * A primitive.
         *
         * @param material Its material's index.
         */
        Primitive(int material) {
            this.material = material;
        }

        /**
         * Add a vertex.
         *
         * @param position Where.
         * @param normal Its normal.
         * @param u Its first texture coordinate.
         * @param v Its second.
         * @param bone Its bone.
         * @param target Its form target, or null.
         * @param move Its move in that target.
         * @return Its index.
         */
        private int vertex(
                Vector3f position,
                Vector3f normal,
                float u,
                float v,
                int bone,
                String target,
                Vector3f move) {
            vertices.add(
                    new float[] {
                        position.x, position.y, position.z, normal.x, normal.y, normal.z, u, v
                    });
            bones.add(bone);
            targets.add(target);
            moves.add(new Vector3f(move));
            return vertices.size() - 1;
        }

        /**
         * Add a closed box along a line, split along its length.
         *
         * @param from One end of its middle line.
         * @param to The other end.
         * @param half Half its width.
         * @param bone The bone its vertices follow.
         * @return This.
         */
        public Primitive box(Vector3f from, Vector3f to, float half, int bone) {
            return box(from, to, half, bone, null, 0);
        }

        /**
         * Add a closed box along a line, split along its length, with a form target that pushes
         * every vertex out from the line.
         *
         * @param from One end of its middle line.
         * @param to The other end.
         * @param half Half its width.
         * @param bone The bone its vertices follow.
         * @param target The form target's name, or null for none.
         * @param push How far the target moves each vertex out.
         * @return This.
         */
        public Primitive box(
                Vector3f from, Vector3f to, float half, int bone, String target, float push) {
            Vector3f along = new Vector3f(to).sub(from);
            float length = along.length();
            along.normalize();
            Vector3f across =
                    Math.abs(along.z) > 0.9f ? new Vector3f(1, 0, 0) : new Vector3f(0, 0, 1);
            Vector3f u = new Vector3f(along).cross(across).normalize();
            Vector3f v = new Vector3f(along).cross(u).normalize();
            Vector3f[] sides = {u, v, new Vector3f(u).negate(), new Vector3f(v).negate()};
            for (int s = 0; s < sides.length; ++s) {
                Vector3f normal = sides[s];
                // Across the side, so that along x across is the normal and triangles face out
                Vector3f side = new Vector3f(normal).cross(along);
                Vector3f move = new Vector3f(normal).mul(push);
                int[][] ring = new int[SEGMENTS + 1][2];
                for (int k = 0; k <= SEGMENTS; ++k) {
                    for (int e = 0; e < 2; ++e) {
                        Vector3f p =
                                new Vector3f(from)
                                        .fma(length * k / SEGMENTS, along)
                                        .fma(half, normal)
                                        .fma(e == 0 ? -half : half, side);
                        ring[k][e] =
                                vertex(
                                        p,
                                        normal,
                                        (s + e) / 4f,
                                        (float) k / SEGMENTS,
                                        bone,
                                        target,
                                        move);
                    }
                }
                for (int k = 0; k < SEGMENTS; ++k) {
                    triangle(ring[k][0], ring[k + 1][0], ring[k + 1][1]);
                    triangle(ring[k][0], ring[k + 1][1], ring[k][1]);
                }
            }
            square(from, new Vector3f(along).negate(), u, half, bone, target, push);
            square(to, along, u, half, bone, target, push);
            return this;
        }

        /**
         * Add a square facing a way, pushed out from its middle in its form target.
         *
         * @param middle Its middle.
         * @param normal Which way it faces.
         * @param edge A direction along it.
         * @param half Half its width.
         * @param bone The bone its vertices follow.
         * @param target The form target's name, or null for none.
         * @param push How far the target moves each corner out.
         * @return This.
         */
        public Primitive square(
                Vector3f middle,
                Vector3f normal,
                Vector3f edge,
                float half,
                int bone,
                String target,
                float push) {
            Vector3f e1 = new Vector3f(edge).normalize();
            Vector3f e2 = new Vector3f(normal).cross(e1).normalize();
            int[] corners = new int[4];
            float[][] signs = {{-1, -1}, {1, -1}, {1, 1}, {-1, 1}};
            for (int c = 0; c < 4; ++c) {
                Vector3f offset =
                        new Vector3f(e1).mul(signs[c][0] * half).fma(signs[c][1] * half, e2);
                Vector3f move = new Vector3f(offset).normalize().mul(push);
                corners[c] =
                        vertex(
                                new Vector3f(middle).add(offset),
                                normal,
                                (signs[c][0] + 1) / 2,
                                (signs[c][1] + 1) / 2,
                                bone,
                                target,
                                move);
            }
            triangle(corners[0], corners[1], corners[2]);
            triangle(corners[0], corners[2], corners[3]);
            return this;
        }

        /**
         * Add a triangle.
         *
         * @param a Its first vertex.
         * @param b Its second.
         * @param c Its third.
         */
        private void triangle(int a, int b, int c) {
            indices.add(a);
            indices.add(b);
            indices.add(c);
        }

        /**
         * Add this primitive's form targets' names to a mesh's, in order.
         *
         * @param names The mesh's names so far.
         */
        void targetNames(List<String> names) {
            for (String target : targets) {
                if (target != null && !names.contains(target)) {
                    names.add(target);
                }
            }
        }

        /**
         * Write the primitive's data.
         *
         * @param glb The file.
         * @param targetNames The mesh's form targets, which every primitive gives.
         * @return The primitive's JSON.
         */
        JsonObject write(GlbBuilder glb, List<String> targetNames) {
            int count = vertices.size();
            float[] positions = new float[count * 3];
            float[] normals = new float[count * 3];
            float[] uvs = new float[count * 2];
            int[] joints = new int[count * 4];
            float[] weights = new float[count * 4];
            for (int i = 0; i < count; ++i) {
                float[] vertex = vertices.get(i);
                System.arraycopy(vertex, 0, positions, i * 3, 3);
                System.arraycopy(vertex, 3, normals, i * 3, 3);
                System.arraycopy(vertex, 6, uvs, i * 2, 2);
                joints[i * 4] = bones.get(i);
                weights[i * 4] = 1;
            }
            int[] triangles = indices.stream().mapToInt(Integer::intValue).toArray();
            JsonObject attributes = new JsonObject();
            attributes.addProperty("POSITION", glb.floats("VEC3", positions));
            attributes.addProperty("NORMAL", glb.floats("VEC3", normals));
            attributes.addProperty("TEXCOORD_0", glb.floats("VEC2", uvs));
            attributes.addProperty("JOINTS_0", glb.shorts("VEC4", joints));
            attributes.addProperty("WEIGHTS_0", glb.floats("VEC4", weights));
            JsonObject primitive = new JsonObject();
            primitive.add("attributes", attributes);
            primitive.addProperty("indices", glb.shorts("SCALAR", triangles));
            primitive.addProperty("material", material);
            if (!targetNames.isEmpty()) {
                JsonArray list = new JsonArray();
                for (String name : targetNames) {
                    float[] deltas = new float[count * 3];
                    for (int i = 0; i < count; ++i) {
                        if (name.equals(targets.get(i))) {
                            Vector3f move = moves.get(i);
                            deltas[i * 3] = move.x;
                            deltas[i * 3 + 1] = move.y;
                            deltas[i * 3 + 2] = move.z;
                        }
                    }
                    JsonObject target = new JsonObject();
                    target.addProperty("POSITION", glb.floats("VEC3", deltas));
                    list.add(target);
                }
                primitive.add("targets", list);
            }
            return primitive;
        }
    }

    /**
     * A list of numbers as JSON.
     *
     * @param values The numbers.
     * @return The array.
     */
    private static JsonArray numbers(float... values) {
        JsonArray array = new JsonArray();
        for (float value : values) {
            array.add(value);
        }
        return array;
    }

    /**
     * A tiny PNG, a different color for each number.
     *
     * @param seed Which one.
     * @return Its bytes.
     */
    public static byte[] png(int seed) {
        BufferedImage image = new BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 4; ++y) {
            for (int x = 0; x < 4; ++x) {
                image.setRGB(x, y, 0xFF000000 | (seed * 0x3F2A17 + x * 0x40 + y * 0x4000));
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "png", out);
        } catch (IOException e) {
            throw new IllegalStateException("Couldn't write a PNG in memory", e);
        }
        return out.toByteArray();
    }

    /**
     * A skeleton on a rig's rest, with its translations scaled.
     *
     * @param rig The rig.
     * @param scale How much to scale every bone's offset.
     * @param chain Per bone, how much more to scale its offset; bones left out take 1.
     * @return The model, with no meshes yet.
     */
    public static Model onRig(Rig rig, float scale, Map<String, Float> chain) {
        Model model = new Model();
        Map<String, Skeleton.Rest> rest = rig.rest();
        for (Rig.Bone bone : rig.bones()) {
            Skeleton.Rest own = rest.get(bone.name());
            float times = scale * chain.getOrDefault(bone.name(), 1f);
            model.bone(
                    bone.name(),
                    bone.parent(),
                    new Skeleton.Rest(
                            new Vector3f(own.translation()).mul(times),
                            new Quaternionf(own.rotation())));
        }
        return model;
    }

    /**
     * The ends of the box on a slot of the biped, and its first bone.
     *
     * @param model The skeleton.
     * @param slot The slot.
     * @param scale How big the body is.
     * @return From, to, as positions.
     */
    static Vector3f[] segment(Model model, BodyPlan.Slot slot, float scale) {
        String id = slot.id();
        String side = id.endsWith(".L") ? ".L" : id.endsWith(".R") ? ".R" : "";
        String bone = slot.bones().get(0);
        Vector3f from = model.position(bone);
        Vector3f to;
        if ("head".equals(id)) {
            to = new Vector3f(from.x, HEIGHT * scale, from.z);
        } else if ("torso".equals(id)) {
            to = model.position("neck");
        } else if ("pelvis".equals(id)) {
            from = new Vector3f(from).sub(0, 0.1f * scale, 0);
            to = model.position("spine");
        } else if (id.startsWith("upperArm")) {
            to = model.position("forearm" + side);
        } else if (id.startsWith("lowerArm")) {
            to = model.position("hand" + side);
        } else if (id.startsWith("hand")) {
            Vector3f tip = model.position("fingers.02" + side);
            to = tip.add(new Vector3f(tip).sub(model.position("fingers.01" + side)));
        } else if (id.startsWith("upperLeg")) {
            to = model.position("shin" + side);
        } else if (id.startsWith("lowerLeg")) {
            to = model.position("foot" + side);
        } else if (id.startsWith("foot")) {
            Vector3f toe = model.position("toe" + side);
            to = toe.fma(0.5f, new Vector3f(toe).sub(from));
        } else {
            throw new IllegalArgumentException("No box for the slot " + id);
        }
        return new Vector3f[] {from, to};
    }

    /**
     * The mannequin: a box per slot, caps for each slot's seams, eyes, an idle and a walk.
     *
     * @param rig The biped rig.
     * @param plan The biped plan.
     * @param scale How big it is: 1 for the male.
     * @return The model.
     */
    public static Model mannequin(Rig rig, BodyPlan plan, float scale) {
        Model model = onRig(rig, scale, Map.of());
        int skin = model.material(SKIN_MATERIAL, null);
        int eyes = model.material(EYE_MATERIAL, null);
        for (BodyPlan.Slot slot : plan.slots()) {
            Vector3f[] ends = segment(model, slot, scale);
            float half = slot.radius() * scale;
            int bone = model.index(slot.bones().get(0));
            String mesh = MESH_PREFIX + slot.id();
            model.primitive(mesh, skin).box(ends[0], ends[1], half, bone);
            if ("head".equals(slot.id())) {
                Primitive eye = model.primitive(mesh, eyes);
                for (String name : List.of("eye.L", "eye.R")) {
                    Vector3f at = model.position(name);
                    eye.box(
                            at,
                            new Vector3f(at).add(0, 0, 0.01f * scale),
                            0.012f * scale,
                            model.index(name));
                }
            }
            Vector3f along = new Vector3f(ends[1]).sub(ends[0]).normalize();
            Vector3f edge =
                    Math.abs(along.z) > 0.9f
                            ? new Vector3f(along).cross(1, 0, 0)
                            : new Vector3f(along).cross(0, 0, 1);
            for (int s = 0; s < slot.seams().size(); ++s) {
                // The first seam's cap closes the slot's near end, the others its far end
                boolean near = s == 0;
                model.primitive(mesh + "_cap_" + slot.seams().get(s), skin)
                        .square(
                                near ? ends[0] : ends[1],
                                near ? new Vector3f(along).negate() : along,
                                edge,
                                half * 0.8f,
                                bone,
                                null,
                                0);
            }
        }
        model.clip(IDLE, List.of(model.swing("chest", 2, new Vector3f(1, 0, 0), 0.05f)));
        model.clip(
                WALK,
                List.of(
                        model.glide("root", WALK_DURATION, new Vector3f(0, 0, WALK_SPEED)),
                        model.swing("thigh.L", WALK_DURATION, new Vector3f(1, 0, 0), 0.4f),
                        model.swing("thigh.R", WALK_DURATION, new Vector3f(1, 0, 0), -0.4f)));
        return model;
    }

    /**
     * Boxes over some of the mannequin's slots, a gap out from its own.
     *
     * @param model Where they go.
     * @param primitive What they are added to.
     * @param plan The biped plan.
     * @param slots The slots.
     * @param gap How far out from the mannequin's boxes, in meters.
     * @param push How far their form targets push them out, or 0 for no targets.
     */
    private static void over(
            Model model,
            Primitive primitive,
            BodyPlan plan,
            List<String> slots,
            float gap,
            float push) {
        for (String id : slots) {
            BodyPlan.Slot slot = plan.slot(id);
            Vector3f[] ends = segment(model, slot, 1);
            Vector3f along = new Vector3f(ends[1]).sub(ends[0]).normalize();
            primitive.box(
                    new Vector3f(ends[0]).fma(-gap, along),
                    new Vector3f(ends[1]).fma(gap, along),
                    slot.radius() + gap,
                    model.index(slot.bones().get(0)),
                    push > 0 ? GltfImporter.FORM_TARGET_PREFIX + id : null,
                    push);
        }
    }

    /**
     * A closed shirt over the torso and arms, with a form target for each slot it covers, and a
     * label mesh with its own material and image, which nothing uses.
     *
     * @param rig The biped rig.
     * @param plan The biped plan.
     * @return The model.
     */
    public static Model shirt(Rig rig, BodyPlan plan) {
        Model model = onRig(rig, 1, Map.of());
        int cloth = model.material("shirt", SHIRT_IMAGE);
        over(
                model,
                model.primitive("shirt", cloth),
                plan,
                List.of("torso", "upperArm.L", "upperArm.R", "lowerArm.L", "lowerArm.R"),
                SHIRT_GAP,
                SHIRT_PUSH);
        int label = model.material("shirt_label", "shirt_label");
        Vector3f chest = model.position("chest");
        model.primitive("shirt_label", label)
                .box(chest, new Vector3f(chest).add(0, 0.05f, 0), 0.02f, model.index("chest"));
        return model;
    }

    /**
     * A bulky left arm, well out from the mannequin's.
     *
     * @param rig The biped rig.
     * @param plan The biped plan.
     * @return The model.
     */
    public static Model golemArm(Rig rig, BodyPlan plan) {
        Model model = onRig(rig, 1, Map.of());
        over(
                model,
                model.primitive("golem_arm_l", model.material("golem_arm", null)),
                plan,
                List.of("upperArm.L", "lowerArm.L", "hand.L"),
                0.04f,
                0);
        return model;
    }

    /**
     * A left gauntlet: the hand, starting a little past the wrist so it covers none of the forearm,
     * and a closed cuff over the far 70% of the forearm.
     *
     * @param rig The biped rig.
     * @param plan The biped plan.
     * @return The model.
     */
    public static Model gauntlet(Rig rig, BodyPlan plan) {
        Model model = onRig(rig, 1, Map.of());
        Primitive steel = model.primitive("gauntlet_l", model.material("gauntlet_l", null));
        Vector3f elbow = model.position("forearm.L");
        Vector3f wrist = model.position("hand.L");
        Vector3f[] hand = segment(model, plan.slot("hand.L"), 1);
        Vector3f along = new Vector3f(hand[1]).sub(hand[0]).normalize();
        float gap = 0.02f;
        steel.box(
                new Vector3f(hand[0]).fma(3 * gap, along),
                hand[1],
                plan.slot("hand.L").radius() + gap,
                model.index("hand.L"));
        steel.box(
                new Vector3f(elbow).lerp(wrist, 0.3f),
                new Vector3f(wrist).fma(gap, new Vector3f(wrist).sub(elbow).normalize()),
                plan.slot("lowerArm.L").radius() + gap,
                model.index("forearm.L"));
        return model;
    }

    /**
     * Boxes along a chain of bones, each on its bone, from each bone to the next and past the last
     * by its own length.
     *
     * @param model The skeleton the boxes' positions come from.
     * @param primitive What they are added to.
     * @param bones The chain's bones, root first.
     * @param half Half the boxes' width.
     * @param on The skeleton the vertices follow, with the same bones.
     */
    private static void chain(
            Model model, Primitive primitive, List<String> bones, float half, Model on) {
        for (int i = 0; i < bones.size(); ++i) {
            Vector3f from = model.position(bones.get(i));
            Vector3f to;
            if (i + 1 < bones.size()) {
                to = model.position(bones.get(i + 1));
            } else {
                // Past the last bone by its own length, along it
                float length = from.distance(model.position(bones.get(i - 1)));
                to =
                        model.models
                                .get(model.index(bones.get(i)))
                                .transformPosition(new Vector3f(0, length, 0));
            }
            primitive.box(from, to, half, on.index(bones.get(i)));
        }
    }

    /**
     * Wings and a cape on the rig's chains, and a tail made on a chain {@value #TAIL_CHAIN} times
     * the rig's, on the rig's rest skeleton.
     *
     * @param rig The biped rig.
     * @return The model.
     */
    public static Model extensions(Rig rig) {
        Model model = onRig(rig, 1, Map.of());
        List<String> tail =
                List.of("tail.01", "tail.02", "tail.03", "tail.04", "tail.05", "tail.06");
        Map<String, Float> longer = new HashMap<>();
        tail.subList(1, tail.size()).forEach(bone -> longer.put(bone, TAIL_CHAIN));
        Model made = onRig(rig, 1, longer);
        chain(
                made,
                model.primitive(TAIL, model.material("test_tail_material", null)),
                tail,
                0.03f,
                model);
        for (String side : List.of("L", "R")) {
            List<String> wing = new ArrayList<>();
            for (int i = 1; i <= 4; ++i) {
                wing.add("wing.0" + i + "." + side);
            }
            String name = "test_wing_" + side.toLowerCase(java.util.Locale.ROOT);
            chain(
                    model,
                    model.primitive(name, model.material(name + "_material", null)),
                    wing,
                    0.02f,
                    model);
        }
        chain(
                model,
                model.primitive("test_cape", model.material("test_cape_material", null)),
                List.of("cape.01", "cape.02", "cape.03", "cape.04"),
                0.05f,
                model);
        return model;
    }

    /**
     * A hat on the head, with a base color image.
     *
     * @param rig The biped rig.
     * @return The model.
     */
    public static Model hat(Rig rig) {
        Model model = onRig(rig, 1, Map.of());
        Vector3f top = model.position("socket.head_top");
        model.primitive(HAT_NAME, model.material(HAT_NAME, HAT_NAME))
                .box(top, new Vector3f(top).add(0, 0.12f, 0), 0.08f, model.index("head"));
        return model;
    }

    /**
     * Held items on a skeleton of one bone.
     *
     * @return The model.
     */
    public static Model weapons() {
        Model model = new Model();
        int handle =
                model.bone("handle", null, new Skeleton.Rest(new Vector3f(), new Quaternionf()));
        int metal = model.material("weapons", null);
        float length = 0.8f;
        for (String name : WEAPON_MESHES) {
            model.primitive(name, metal)
                    .box(new Vector3f(), new Vector3f(0, length, 0), 0.03f, handle);
            length += 0.4f;
        }
        return model;
    }

    /**
     * Clips on a skeleton of the rig map's source bones, about 2 m tall, whose bones all point
     * along their parents with no turn: unlike the biped's, which point along each limb.
     *
     * @param map The rig map whose source bones it has.
     * @return The model, with no meshes.
     */
    public static Model clips(RigMap map) {
        Model model = new Model();
        bone(model, "pelvis", null, 0, 1.0f, 0);
        bone(model, "torso", "pelvis", 0, 0.45f, 0);
        bone(model, "head", "torso", 0, 0.4f, 0.03f);
        bone(model, "leg_upper_L", "pelvis", 0.1f, -0.05f, 0);
        bone(model, "leg_upper_R", "pelvis", -0.1f, -0.05f, 0);
        for (String side : List.of("L", "R")) {
            float x = "L".equals(side) ? 1 : -1;
            bone(model, "shoulder_" + side, "torso", x * 0.05f, 0.35f, 0);
            bone(model, "arm_upper_" + side, "shoulder_" + side, x * 0.15f, 0, 0);
            bone(model, "arm_lower_" + side, "arm_upper_" + side, x * 0.3f, 0, 0);
            bone(model, "palm_" + side, "arm_lower_" + side, x * 0.27f, 0, 0);
            bone(model, "wep_pos_" + side, "palm_" + side, x * 0.06f, -0.03f, 0.02f);
            bone(model, "thumb_upper_" + side, "palm_" + side, x * 0.03f, 0, 0.04f);
            bone(model, "thumb_lower_" + side, "thumb_upper_" + side, x * 0.03f, 0, 0.01f);
            String[] fingers = {"index", "middle", "ring", "pinky"};
            for (int f = 0; f < fingers.length; ++f) {
                String upper = fingers[f] + "_upper_" + side;
                bone(model, upper, "palm_" + side, x * 0.09f, 0, 0.03f - f * 0.02f);
                bone(model, fingers[f] + "_lower_" + side, upper, x * 0.04f, 0, 0);
            }
            bone(model, "leg_lower_" + side, "leg_upper_" + side, 0, -0.45f, 0);
            bone(model, "foot_" + side, "leg_lower_" + side, 0, -0.45f, 0);
            bone(model, "heel_" + side, "foot_" + side, 0, -0.03f, -0.05f);
            bone(model, "toes_" + side, "foot_" + side, 0, -0.04f, 0.15f);
        }
        if (!new java.util.HashSet<>(model.names).equals(map.bones().keySet())) {
            throw new IllegalStateException(
                    "The clips' skeleton doesn't have the bones of " + map.id());
        }
        Vector3f across = new Vector3f(1, 0, 0);
        model.clip(
                IDLE,
                List.of(
                        model.swing("torso", 2, across, 0.08f),
                        model.swing("head", 2, new Vector3f(0, 1, 0), 0.2f)));
        float stride = 0.8f;
        model.clip(
                RUN,
                List.of(
                        model.glide("pelvis", stride, new Vector3f(0, 0, 4.5f * stride)),
                        model.swing("leg_upper_L", stride, across, 0.7f),
                        model.swing("leg_upper_R", stride, across, -0.7f),
                        model.swing("leg_lower_L", stride, across, 0.5f),
                        model.swing("arm_upper_L", stride, new Vector3f(0, 1, 0), 0.6f),
                        model.swing("arm_lower_R", stride, new Vector3f(0, 0, 1), 0.5f),
                        model.swing("palm_R", stride, across, 0.3f),
                        model.swing("torso", stride, new Vector3f(0, 1, 0), 0.15f)));
        model.clip(
                DEATH,
                List.of(
                        model.glide("pelvis", 1.5f, new Vector3f(0, -0.7f, -0.3f)),
                        model.swing("pelvis", 1.5f, across, -0.9f),
                        model.swing("shoulder_L", 1.5f, new Vector3f(0, 0, 1), 0.4f),
                        model.swing("foot_L", 1.5f, across, 0.3f),
                        model.swing("toes_R", 1.5f, across, 0.5f)));
        return model;
    }

    /**
     * Add a bone with no turn.
     *
     * @param model The skeleton.
     * @param name Its name.
     * @param parent Its parent's name, or null.
     * @param x Its offset from its parent, x.
     * @param y y.
     * @param z z.
     */
    private static void bone(Model model, String name, String parent, float x, float y, float z) {
        model.bone(name, parent, new Skeleton.Rest(new Vector3f(x, y, z), new Quaternionf()));
    }

    /**
     * Write a file's tint mask, a PNG in the mask folder beside it named for the image it tints.
     *
     * @param file The glTF file.
     * @param image The image's name.
     * @throws IOException If it can't be written.
     */
    public static void tintMask(Path file, String image) throws IOException {
        Path folder = CharacterFiles.maskFolder(file);
        Files.createDirectories(folder);
        Files.write(folder.resolve(image + ".png"), png(99));
    }
}
