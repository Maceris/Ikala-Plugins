package com.ikalagaming.characters.gltf;

import com.ikalagaming.characters.definition.Rig;
import com.ikalagaming.characters.pose.Clip;
import com.ikalagaming.characters.pose.Skeleton;

import lombok.NonNull;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.IntUnaryOperator;

/**
 * A character read from a glTF file: its skeleton, its skinned meshes as parts, its clips, and the
 * materials and images the parts use. Vertices are in the skeleton's model space at rest, so a part
 * needs no transform of its own, and bone indices follow the rig's order.
 *
 * @param name What the character is called, from the file name.
 * @param rig The skeleton's bones, parents first.
 * @param rest Each bone's rest transform, by name.
 * @param parts The skinned meshes.
 * @param clips The animations.
 * @param materials The materials parts refer to by index.
 * @param images The images materials refer to by index.
 * @author Ches Burks
 */
public record ImportedCharacter(
        @NonNull String name,
        @NonNull Rig rig,
        @NonNull Map<String, Skeleton.Rest> rest,
        @NonNull List<Part> parts,
        @NonNull List<ClipData> clips,
        @NonNull List<MaterialData> materials,
        @NonNull List<ImageData> images) {

    /**
     * One skinned mesh.
     *
     * @param name The mesh's name in the file.
     * @param vertices Scene vertices at rest, 14 floats each: position, normal, tangent, bitangent,
     *     texture coordinates.
     * @param joints Four bone indices per vertex, in the rig's order.
     * @param weights Four weights per vertex.
     * @param indices Triangle indices.
     * @param material The index of its material, or -1 for none.
     * @param min The minimum corner of its rest bounds.
     * @param max The maximum corner of its rest bounds.
     * @param formTargets For a layer, how far each vertex moves to clear the bulkiest clothing form
     *     over each body slot, by slot, 3 floats per vertex; empty for none. See {@link
     *     com.ikalagaming.characters.view.PartForms}.
     */
    public record Part(
            @NonNull String name,
            float @NonNull [] vertices,
            int @NonNull [] joints,
            float @NonNull [] weights,
            int @NonNull [] indices,
            int material,
            @NonNull Vector3f min,
            @NonNull Vector3f max,
            @NonNull Map<String, float[]> formTargets) {
        /**
         * A mesh without form targets.
         *
         * @param name The mesh's name in the file.
         * @param vertices Scene vertices at rest, 14 floats each.
         * @param joints Four bone indices per vertex.
         * @param weights Four weights per vertex.
         * @param indices Triangle indices.
         * @param material The index of its material, or -1 for none.
         * @param min The minimum corner of its rest bounds.
         * @param max The maximum corner of its rest bounds.
         */
        public Part(
                @NonNull String name,
                float @NonNull [] vertices,
                int @NonNull [] joints,
                float @NonNull [] weights,
                int @NonNull [] indices,
                int material,
                @NonNull Vector3f min,
                @NonNull Vector3f max) {
            this(name, vertices, joints, weights, indices, material, min, max, Map.of());
        }

        /**
         * This mesh with other vertices and bounds, its form targets kept.
         *
         * @param newVertices The vertices, as many as before.
         * @param newMin The minimum corner of its rest bounds.
         * @param newMax The maximum corner of its rest bounds.
         * @return The mesh.
         */
        public Part withVertices(
                float @NonNull [] newVertices, @NonNull Vector3f newMin, @NonNull Vector3f newMax) {
            return new Part(
                    name,
                    newVertices,
                    joints,
                    weights,
                    indices,
                    material,
                    newMin,
                    newMax,
                    formTargets);
        }
    }

    /**
     * One animation, not yet bound to a skeleton.
     *
     * @param name The animation's name.
     * @param duration How long it lasts, in seconds.
     * @param looping Whether it repeats.
     * @param rotations Rotation tracks.
     * @param translations Translation tracks, only for bones that move.
     */
    public record ClipData(
            @NonNull String name,
            float duration,
            boolean looping,
            @NonNull List<Clip.RotationTrack> rotations,
            @NonNull List<Clip.TranslationTrack> translations) {
        /**
         * Bind the clip to a skeleton of its rig.
         *
         * @param skeleton The skeleton.
         * @return The clip.
         */
        public Clip bind(@NonNull Skeleton skeleton) {
            return new Clip(skeleton, name, duration, looping, rotations, translations);
        }
    }

    /**
     * A material, as glTF's metallic-roughness model describes it.
     *
     * @param name The material's name.
     * @param baseColor The base color factor, linear RGBA.
     * @param image The index of its base color image, or -1 for none.
     * @param metallic The metallic factor.
     * @param roughness The roughness factor.
     * @param tintMask The index of its tint mask image, or -1 for none. glTF has no tint masks, so
     *     they are found beside the file; see {@link #withTintMasks}.
     * @param normalImage The index of its tangent space normal map, or -1 for none.
     * @param ormImage The index of its packed occlusion (red), roughness (green) and metalness
     *     (blue) image, or -1 for none. Where set, its roughness and metalness stand in for the
     *     factors.
     * @param packedOcclusion Whether the ORM image's red channel is occlusion, as it is when the
     *     file points its occlusion texture at the same image.
     * @param emissiveImage The index of its emissive color image, or -1 for none.
     * @param emissive The emissive factor, linear RGB, times any emissive strength.
     * @param shading How the surface scatters light beyond its textures, which comes from the
     *     part's material template rather than the file; see {@link #withShading}.
     */
    public record MaterialData(
            @NonNull String name,
            float @NonNull [] baseColor,
            int image,
            float metallic,
            float roughness,
            int tintMask,
            int normalImage,
            int ormImage,
            boolean packedOcclusion,
            int emissiveImage,
            float @NonNull [] emissive,
            @NonNull Shading shading) {
        /**
         * A material with no shading beyond its textures, as a file holds it.
         *
         * @param name The material's name.
         * @param baseColor The base color factor, linear RGBA.
         * @param image The index of its base color image, or -1 for none.
         * @param metallic The metallic factor.
         * @param roughness The roughness factor.
         * @param tintMask The index of its tint mask image, or -1 for none.
         * @param normalImage The index of its tangent space normal map, or -1 for none.
         * @param ormImage The index of its packed occlusion, roughness and metalness image, or -1.
         * @param packedOcclusion Whether the ORM image's red channel is occlusion.
         * @param emissiveImage The index of its emissive color image, or -1 for none.
         * @param emissive The emissive factor, linear RGB, times any emissive strength.
         */
        public MaterialData(
                @NonNull String name,
                float @NonNull [] baseColor,
                int image,
                float metallic,
                float roughness,
                int tintMask,
                int normalImage,
                int ormImage,
                boolean packedOcclusion,
                int emissiveImage,
                float @NonNull [] emissive) {
            this(
                    name,
                    baseColor,
                    image,
                    metallic,
                    roughness,
                    tintMask,
                    normalImage,
                    ormImage,
                    packedOcclusion,
                    emissiveImage,
                    emissive,
                    Shading.NONE);
        }

        /**
         * A plain material with only a base color image and factors.
         *
         * @param name The material's name.
         * @param baseColor The base color factor, linear RGBA.
         * @param image The index of its base color image, or -1 for none.
         * @param metallic The metallic factor.
         * @param roughness The roughness factor.
         */
        public MaterialData(
                @NonNull String name,
                float @NonNull [] baseColor,
                int image,
                float metallic,
                float roughness) {
            this(name, baseColor, image, metallic, roughness, -1, -1, -1, false, -1, new float[3]);
        }

        /**
         * The same material with its images renumbered, as when only the images it uses are copied
         * into another list.
         *
         * @param images The new index of each image index set; unset ones (-1) stay unset.
         * @return The renumbered material.
         */
        public MaterialData remapped(@NonNull IntUnaryOperator images) {
            return new MaterialData(
                    name,
                    baseColor,
                    remap(image, images),
                    metallic,
                    roughness,
                    remap(tintMask, images),
                    remap(normalImage, images),
                    remap(ormImage, images),
                    packedOcclusion,
                    remap(emissiveImage, images),
                    emissive,
                    shading);
        }

        /**
         * The same material with another tint mask.
         *
         * @param mask The index of the mask image.
         * @return The masked material.
         */
        public MaterialData withTintMask(int mask) {
            return new MaterialData(
                    name,
                    baseColor,
                    image,
                    metallic,
                    roughness,
                    mask,
                    normalImage,
                    ormImage,
                    packedOcclusion,
                    emissiveImage,
                    emissive,
                    shading);
        }

        /**
         * The same material with other shading.
         *
         * @param other The shading.
         * @return The shaded material.
         */
        public MaterialData withShading(@NonNull Shading other) {
            return new MaterialData(
                    name,
                    baseColor,
                    image,
                    metallic,
                    roughness,
                    tintMask,
                    normalImage,
                    ormImage,
                    packedOcclusion,
                    emissiveImage,
                    emissive,
                    other);
        }

        /**
         * The images that hold data rather than colors, so they load linear: the tint mask, normal
         * map and ORM image.
         *
         * @return Their indices, those set.
         */
        public List<Integer> linearImages() {
            List<Integer> linear = new ArrayList<>();
            for (int index : new int[] {tintMask, normalImage, ormImage}) {
                if (index >= 0) {
                    linear.add(index);
                }
            }
            return linear;
        }

        private static int remap(int index, IntUnaryOperator images) {
            return index < 0 ? -1 : images.applyAsInt(index);
        }
    }

    /**
     * The same character with tint masks for some of its base color images.
     *
     * @param masks Mask images, by the index of the base color image each goes with.
     * @return The character, its materials pointing at the masks, which are added to its images.
     */
    public ImportedCharacter withTintMasks(@NonNull Map<Integer, ImageData> masks) {
        if (masks.isEmpty()) {
            return this;
        }
        List<ImageData> allImages = new ArrayList<>(images);
        Map<Integer, Integer> added = new HashMap<>();
        for (Map.Entry<Integer, ImageData> mask : masks.entrySet()) {
            added.put(mask.getKey(), allImages.size());
            allImages.add(mask.getValue());
        }
        List<MaterialData> masked = new ArrayList<>();
        for (MaterialData material : materials) {
            Integer mask = added.get(material.image());
            masked.add(mask == null ? material : material.withTintMask(mask));
        }
        return new ImportedCharacter(name, rig, rest, parts, clips, masked, allImages);
    }

    /**
     * An encoded image, like a PNG.
     *
     * @param name The image's name.
     * @param mimeType Its type, like "image/png".
     * @param bytes The encoded bytes.
     */
    public record ImageData(@NonNull String name, String mimeType, byte @NonNull [] bytes) {}

    /**
     * How a surface scatters light beyond what its textures say, as the renderer's material has it.
     *
     * @param subsurface How much light scatters under the surface, 0 to 1.
     * @param sheen How much light it catches at grazing angles, 0 to 1.
     * @param sheenTint How far the sheen is tinted toward the base color, 0 to 1.
     */
    public record Shading(float subsurface, float sheen, float sheenTint) {
        /** No shading beyond the textures. */
        public static final Shading NONE = new Shading(0, 0, 0);
    }

    /**
     * Find a clip.
     *
     * @param clipName The clip's name.
     * @return The clip, or null if there is none by that name.
     */
    public ClipData clip(@NonNull String clipName) {
        return clips.stream().filter(c -> c.name().equals(clipName)).findFirst().orElse(null);
    }

    /**
     * A skeleton for this character's rig at its rest pose.
     *
     * @return The skeleton.
     */
    public Skeleton skeleton() {
        return new Skeleton(rig, rest);
    }

    /**
     * How many bones a rig has that a file's skeleton lacks, if the file's skeleton fits on it:
     * every bone of the file's is one of the rig's, under the same parent, and the rig gives a rest
     * for each bone the file lacks. A file made before a rig gained bones, like a new socket, still
     * fits; its parts aren't weighted to them, and they stand at the rig's rest.
     *
     * @param file The file's skeleton.
     * @param on The rig.
     * @return How many of the rig's bones the file lacks, 0 if it has them all, or -1 if it doesn't
     *     fit on the rig.
     */
    public static int missingBones(@NonNull Rig file, @NonNull Rig on) {
        Map<String, Rig.Bone> rigBones = new HashMap<>();
        for (Rig.Bone bone : on.bones()) {
            rigBones.put(bone.name(), bone);
        }
        Set<String> fileBones = new HashSet<>();
        for (Rig.Bone bone : file.bones()) {
            Rig.Bone match = rigBones.get(bone.name());
            if (match == null || !Objects.equals(match.parent(), bone.parent())) {
                return -1;
            }
            fileBones.add(bone.name());
        }
        int missing = 0;
        for (Rig.Bone bone : on.bones()) {
            if (!fileBones.contains(bone.name())) {
                if (!bone.hasRest()) {
                    return -1;
                }
                ++missing;
            }
        }
        return missing;
    }

    /**
     * The same character on another rig with its bones and parents, like a rig definition whose
     * bones have kinds and an ID. Bone indices are renumbered to that rig's order. The rig may have
     * bones the character lacks (see {@link #missingBones}); they take the rig's rest.
     *
     * @param other The rig.
     * @return The character on that rig.
     * @throws IllegalArgumentException If the character has a bone the rig doesn't, under the same
     *     parent, or the rig gives no rest for a bone the character lacks.
     */
    public ImportedCharacter onRig(@NonNull Rig other) {
        if (missingBones(rig, other) < 0) {
            throw new IllegalArgumentException(
                    "The rig "
                            + other.id()
                            + " doesn't have every bone of "
                            + rig.id()
                            + " under the same parent, or gives no rest for those it adds");
        }
        Map<String, Integer> order = new HashMap<>();
        for (int i = 0; i < other.bones().size(); ++i) {
            order.put(other.bones().get(i).name(), i);
        }
        int[] remap = new int[rig.bones().size()];
        for (int i = 0; i < rig.bones().size(); ++i) {
            remap[i] = order.get(rig.bones().get(i).name());
        }
        Map<String, Skeleton.Rest> fullRest = new LinkedHashMap<>(rest);
        for (Rig.Bone bone : other.bones()) {
            if (!fullRest.containsKey(bone.name())) {
                fullRest.put(bone.name(), bone.restTransform());
            }
        }
        List<Part> moved = new ArrayList<>();
        for (Part part : parts) {
            int[] joints = part.joints().clone();
            for (int j = 0; j < joints.length; ++j) {
                joints[j] = remap[joints[j]];
            }
            moved.add(
                    new Part(
                            part.name(),
                            part.vertices(),
                            joints,
                            part.weights(),
                            part.indices(),
                            part.material(),
                            part.min(),
                            part.max(),
                            part.formTargets()));
        }
        return new ImportedCharacter(name, other, fullRest, moved, clips, materials, images);
    }
}
