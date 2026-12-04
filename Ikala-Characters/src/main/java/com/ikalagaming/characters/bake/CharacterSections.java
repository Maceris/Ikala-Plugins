package com.ikalagaming.characters.bake;

import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.definition.Rig;
import com.ikalagaming.characters.gltf.ImportedCharacter;
import com.ikalagaming.characters.pose.Clip;
import com.ikalagaming.characters.pose.Skeleton;
import com.ikalagaming.graphics.asset.AssetFile;
import com.ikalagaming.graphics.asset.AssetMetadata;
import com.ikalagaming.graphics.asset.AssetWriter;
import com.ikalagaming.graphics.asset.KnownSections;
import com.ikalagaming.graphics.asset.Section;
import com.ikalagaming.graphics.asset.SectionTag;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The sections a baked character file holds: everything a build reads from a glTF file, already on
 * the rig it is used on. One file holds one character, as its source glTF file does.
 *
 * <ul>
 *   <li>{@code CHAR}: the character's name, then its rig (ID, then each bone's name, parent and
 *       kind, parents first) and each bone's rest (7 floats, a translation then a rotation).
 *   <li>{@code CMSH}: the skinned meshes. Each is its name, vertices (14 floats each), joints and
 *       weights (4 a vertex), triangle indices, material index, rest bounds, and form targets by
 *       slot.
 *   <li>{@code CMTL}: the materials, each a record starting with its own size, so later versions
 *       can add fields at its end.
 *   <li>{@code CIMG}: the images, each its name, MIME type and encoded bytes as the glTF file had
 *       them (PNG or JPEG), so files stay the size of their sources.
 *   <li>{@code CCLP}: the clips, each its name, length, whether it loops, and its rotation and
 *       translation tracks. A clip set from a file with no meshes holds only these.
 * </ul>
 *
 * <p>Counts and arrays are an int count then the values; strings are a UTF-8 byte count then the
 * bytes, -1 for none. Every section is version 1 and required, since a build can't use the file
 * without what it holds.
 *
 * @author Ches Burks
 */
@Slf4j
public final class CharacterSections {
    /** The character and its rig. */
    public static final int CHAR = SectionTag.of("CHAR");

    /** The skinned meshes. */
    public static final int CMSH = SectionTag.of("CMSH");

    /** The materials. */
    public static final int CMTL = SectionTag.of("CMTL");

    /** The images. */
    public static final int CIMG = SectionTag.of("CIMG");

    /** The clips. */
    public static final int CCLP = SectionTag.of("CCLP");

    /** The version of each section this code writes and reads. */
    public static final int VERSION = 1;

    /** The fewest bytes a string takes: its count. */
    private static final int STRING_BYTES = Integer.BYTES;

    /** Floats in a vertex. */
    private static final int VERTEX_FLOATS = 14;

    /** Bone influences per vertex. */
    private static final int INFLUENCES = 4;

    /** The private constructor so this utility class isn't instantiated. */
    private CharacterSections() {}

    /**
     * The sections a reader of baked character files knows.
     *
     * @return The known sections.
     */
    public static KnownSections known() {
        return KnownSections.graphics()
                .with(CHAR, VERSION)
                .with(CMSH, VERSION)
                .with(CMTL, VERSION)
                .with(CIMG, VERSION)
                .with(CCLP, VERSION);
    }

    /**
     * Encode a character as a file.
     *
     * @param character The character.
     * @param metadata The file's metadata.
     * @return The writer, ready to write.
     */
    public static AssetWriter encode(
            @NonNull ImportedCharacter character, @NonNull AssetMetadata metadata) {
        return new AssetWriter()
                .metadata(metadata)
                .section(CHAR, VERSION, true, encodeCharacter(character))
                .section(CMSH, VERSION, true, encodeParts(character.parts()))
                .section(CMTL, VERSION, true, encodeMaterials(character.materials()))
                .section(CIMG, VERSION, true, encodeImages(character.images()))
                .section(CCLP, VERSION, true, encodeClips(character.clips()));
    }

    /**
     * Decode a character from a file.
     *
     * @param file The file.
     * @return The character.
     * @throws IllegalArgumentException If a section is missing or damaged.
     */
    public static ImportedCharacter decode(@NonNull AssetFile file) {
        BinaryIn header = new BinaryIn(data(file, CHAR, "character"), "character");
        String name = header.getString();
        Rig rig = decodeRig(header);
        Map<String, Skeleton.Rest> rest = decodeRest(header, rig);
        return new ImportedCharacter(
                name,
                rig,
                rest,
                decodeParts(data(file, CMSH, "meshes"), rig.bones().size()),
                decodeClips(data(file, CCLP, "clips")),
                decodeMaterials(data(file, CMTL, "materials")),
                decodeImages(data(file, CIMG, "images")));
    }

    /**
     * A section's payload.
     *
     * @param file The file.
     * @param tag The section's tag.
     * @param what What it holds, for messages.
     * @return Its payload.
     */
    private static ByteBuffer data(AssetFile file, int tag, String what) {
        return file.section(tag)
                .map(Section::data)
                .orElseThrow(
                        () -> new IllegalArgumentException("The file has no " + what + " section"));
    }

    /**
     * Encode the character's name, rig and rest.
     *
     * @param character The character.
     * @return The payload.
     */
    private static ByteBuffer encodeCharacter(ImportedCharacter character) {
        BinaryOut out = new BinaryOut();
        out.putString(character.name());
        Rig rig = character.rig();
        out.putString(rig.id().toString());
        out.putInt(rig.bones().size());
        for (Rig.Bone bone : rig.bones()) {
            out.putString(bone.name());
            out.putString(bone.parent());
            out.putString(bone.kind().name().toLowerCase(Locale.ROOT));
        }
        for (Rig.Bone bone : rig.bones()) {
            Skeleton.Rest rest = character.rest().get(bone.name());
            if (rest == null) {
                throw new IllegalArgumentException("No rest for the bone " + bone.name());
            }
            out.putFloat(rest.translation().x());
            out.putFloat(rest.translation().y());
            out.putFloat(rest.translation().z());
            out.putFloat(rest.rotation().x());
            out.putFloat(rest.rotation().y());
            out.putFloat(rest.rotation().z());
            out.putFloat(rest.rotation().w());
        }
        return out.toBuffer();
    }

    /**
     * Decode a rig.
     *
     * @param in The character section, at the rig.
     * @return The rig, its bones without rests.
     */
    private static Rig decodeRig(BinaryIn in) {
        Id id = Id.parse(in.getString());
        int count = in.getCount(STRING_BYTES * 3);
        List<Rig.Bone> bones = new ArrayList<>(count);
        for (int i = 0; i < count; ++i) {
            String name = in.getString();
            String parent = in.getString();
            String kind = in.getString();
            bones.add(
                    new Rig.Bone(
                            name,
                            parent,
                            Rig.BoneKind.valueOf(String.valueOf(kind).toUpperCase(Locale.ROOT))));
        }
        return new Rig(id, List.copyOf(bones));
    }

    /**
     * Decode the bones' rests.
     *
     * @param in The character section, at the rests.
     * @param rig The rig.
     * @return Rests by bone name.
     */
    private static Map<String, Skeleton.Rest> decodeRest(BinaryIn in, Rig rig) {
        Map<String, Skeleton.Rest> rest = new LinkedHashMap<>();
        for (Rig.Bone bone : rig.bones()) {
            Vector3f translation = new Vector3f(in.getFloat(), in.getFloat(), in.getFloat());
            Quaternionf rotation =
                    new Quaternionf(in.getFloat(), in.getFloat(), in.getFloat(), in.getFloat());
            rest.put(bone.name(), new Skeleton.Rest(translation, rotation));
        }
        return rest;
    }

    /**
     * Encode the meshes.
     *
     * @param parts The meshes.
     * @return The payload.
     */
    private static ByteBuffer encodeParts(List<ImportedCharacter.Part> parts) {
        BinaryOut out = new BinaryOut();
        out.putInt(parts.size());
        for (ImportedCharacter.Part part : parts) {
            out.putString(part.name());
            out.putFloats(part.vertices());
            out.putInts(part.joints());
            out.putFloats(part.weights());
            out.putInts(part.indices());
            out.putInt(part.material());
            putVector(out, part.min());
            putVector(out, part.max());
            out.putInt(part.formTargets().size());
            for (Map.Entry<String, float[]> target : part.formTargets().entrySet()) {
                out.putString(target.getKey());
                out.putFloats(target.getValue());
            }
        }
        return out.toBuffer();
    }

    /**
     * Decode the meshes. One that is damaged inside, an index past its vertices or a joint past the
     * rig's bones, is left out with a warning (see {@link #damage}), so the parts using the file's
     * other meshes still load; one whose counts don't match fails the file, as nothing after it can
     * be read.
     *
     * @param data The payload.
     * @param bones How many bones the rig has.
     * @return The meshes.
     */
    private static List<ImportedCharacter.Part> decodeParts(ByteBuffer data, int bones) {
        BinaryIn in = new BinaryIn(data, "meshes");
        // Each is at least its name, five counts, a material, two corners and a target count
        int count = in.getCount(STRING_BYTES + Integer.BYTES * 7 + Float.BYTES * 6);
        List<ImportedCharacter.Part> parts = new ArrayList<>(count);
        for (int i = 0; i < count; ++i) {
            String name = in.getString();
            float[] vertices = in.getFloats();
            int[] joints = in.getInts();
            float[] weights = in.getFloats();
            int[] indices = in.getInts();
            int material = in.getInt();
            Vector3f min = getVector(in);
            Vector3f max = getVector(in);
            int vertexCount = vertices.length / VERTEX_FLOATS;
            if (vertices.length % VERTEX_FLOATS != 0
                    || joints.length != vertexCount * INFLUENCES
                    || weights.length != vertexCount * INFLUENCES) {
                throw new IllegalArgumentException(
                        "The mesh " + name + " has mismatched vertex, joint and weight counts");
            }
            int targets = in.getCount(STRING_BYTES + Integer.BYTES);
            Map<String, float[]> formTargets = new LinkedHashMap<>();
            for (int t = 0; t < targets; ++t) {
                formTargets.put(in.getString(), in.getFloats());
            }
            String damage = damage(vertexCount, joints, weights, indices, formTargets, bones);
            if (damage != null) {
                log.warn("Leaving out the mesh {}: {}", name, damage);
                continue;
            }
            parts.add(
                    new ImportedCharacter.Part(
                            name,
                            vertices,
                            joints,
                            weights,
                            indices,
                            material,
                            min,
                            max,
                            formTargets.isEmpty() ? Map.of() : formTargets));
        }
        return parts;
    }

    /**
     * What is wrong inside a decoded mesh, if anything: a triangle index past its vertices, a joint
     * past the rig's bones, a weight negative or not a number, or a form target of the wrong
     * length.
     *
     * @param vertexCount How many vertices it has.
     * @param joints Its joints, four per vertex.
     * @param weights Its weights, four per vertex.
     * @param indices Its triangle indices.
     * @param formTargets Its form targets, three floats per vertex each.
     * @param bones How many bones the rig has.
     * @return What is wrong, or null for nothing.
     */
    static String damage(
            int vertexCount,
            int[] joints,
            float[] weights,
            int[] indices,
            Map<String, float[]> formTargets,
            int bones) {
        if (indices.length % 3 != 0) {
            return indices.length + " triangle indices, not a multiple of 3";
        }
        for (int index : indices) {
            if (index < 0 || index >= vertexCount) {
                return "the triangle index " + index + " is past its " + vertexCount + " vertices";
            }
        }
        for (int joint : joints) {
            if (joint < 0 || joint >= bones) {
                return "the joint " + joint + " is past the rig's " + bones + " bones";
            }
        }
        for (float weight : weights) {
            if (weight < 0 || Float.isNaN(weight) || Float.isInfinite(weight)) {
                return "the weight " + weight + " is negative or not a number";
            }
        }
        for (Map.Entry<String, float[]> target : formTargets.entrySet()) {
            if (target.getValue().length != vertexCount * 3) {
                return "the form target "
                        + target.getKey()
                        + " has "
                        + target.getValue().length
                        + " floats for "
                        + vertexCount
                        + " vertices";
            }
        }
        return null;
    }

    /**
     * Encode the materials, each a record starting with its size.
     *
     * @param materials The materials.
     * @return The payload.
     */
    private static ByteBuffer encodeMaterials(List<ImportedCharacter.MaterialData> materials) {
        BinaryOut out = new BinaryOut();
        out.putInt(materials.size());
        for (ImportedCharacter.MaterialData material : materials) {
            int start = out.position();
            out.putInt(0);
            out.putString(material.name());
            out.putFloats(material.baseColor());
            out.putInt(material.image());
            out.putFloat(material.metallic());
            out.putFloat(material.roughness());
            out.putInt(material.tintMask());
            out.putInt(material.normalImage());
            out.putInt(material.ormImage());
            out.putInt(material.packedOcclusion() ? 1 : 0);
            out.putInt(material.emissiveImage());
            out.putFloats(material.emissive());
            out.putIntAt(start, out.position() - start);
        }
        return out.toBuffer();
    }

    /**
     * Decode the materials, skipping fields past the ones this version knows.
     *
     * @param data The payload.
     * @return The materials.
     */
    private static List<ImportedCharacter.MaterialData> decodeMaterials(ByteBuffer data) {
        BinaryIn in = new BinaryIn(data, "materials");
        int count = in.getCount(Integer.BYTES);
        List<ImportedCharacter.MaterialData> materials = new ArrayList<>(count);
        for (int i = 0; i < count; ++i) {
            int start = in.position();
            int size = in.getInt();
            materials.add(
                    new ImportedCharacter.MaterialData(
                            in.getString(),
                            in.getFloats(),
                            in.getInt(),
                            in.getFloat(),
                            in.getFloat(),
                            in.getInt(),
                            in.getInt(),
                            in.getInt(),
                            in.getInt() != 0,
                            in.getInt(),
                            in.getFloats()));
            in.seek(start + size);
        }
        return materials;
    }

    /**
     * Encode the images.
     *
     * @param images The images.
     * @return The payload.
     */
    private static ByteBuffer encodeImages(List<ImportedCharacter.ImageData> images) {
        BinaryOut out = new BinaryOut();
        out.putInt(images.size());
        for (ImportedCharacter.ImageData image : images) {
            out.putString(image.name());
            out.putString(image.mimeType());
            out.putBytes(image.bytes());
        }
        return out.toBuffer();
    }

    /**
     * Decode the images.
     *
     * @param data The payload.
     * @return The images.
     */
    private static List<ImportedCharacter.ImageData> decodeImages(ByteBuffer data) {
        BinaryIn in = new BinaryIn(data, "images");
        int count = in.getCount(STRING_BYTES * 2 + Integer.BYTES);
        List<ImportedCharacter.ImageData> images = new ArrayList<>(count);
        for (int i = 0; i < count; ++i) {
            images.add(
                    new ImportedCharacter.ImageData(in.getString(), in.getString(), in.getBytes()));
        }
        return images;
    }

    /**
     * Encode the clips.
     *
     * @param clips The clips.
     * @return The payload.
     */
    private static ByteBuffer encodeClips(List<ImportedCharacter.ClipData> clips) {
        BinaryOut out = new BinaryOut();
        out.putInt(clips.size());
        for (ImportedCharacter.ClipData clip : clips) {
            out.putString(clip.name());
            out.putFloat(clip.duration());
            out.putInt(clip.looping() ? 1 : 0);
            out.putInt(clip.rotations().size());
            for (Clip.RotationTrack track : clip.rotations()) {
                out.putString(track.bone());
                out.putFloats(track.times());
                out.putFloats(track.rotations());
            }
            out.putInt(clip.translations().size());
            for (Clip.TranslationTrack track : clip.translations()) {
                out.putString(track.bone());
                out.putFloats(track.times());
                out.putFloats(track.translations());
            }
        }
        return out.toBuffer();
    }

    /**
     * Decode the clips.
     *
     * @param data The payload.
     * @return The clips.
     */
    private static List<ImportedCharacter.ClipData> decodeClips(ByteBuffer data) {
        BinaryIn in = new BinaryIn(data, "clips");
        // Each is at least its name, length, looping flag and two track counts
        int count = in.getCount(STRING_BYTES + Float.BYTES + Integer.BYTES * 3);
        List<ImportedCharacter.ClipData> clips = new ArrayList<>(count);
        for (int i = 0; i < count; ++i) {
            String name = in.getString();
            float duration = in.getFloat();
            boolean looping = in.getInt() != 0;
            int rotationCount = in.getCount(STRING_BYTES + Integer.BYTES * 2);
            List<Clip.RotationTrack> rotations = new ArrayList<>(rotationCount);
            for (int t = 0; t < rotationCount; ++t) {
                rotations.add(
                        new Clip.RotationTrack(in.getString(), in.getFloats(), in.getFloats()));
            }
            int translationCount = in.getCount(STRING_BYTES + Integer.BYTES * 2);
            List<Clip.TranslationTrack> translations = new ArrayList<>(translationCount);
            for (int t = 0; t < translationCount; ++t) {
                translations.add(
                        new Clip.TranslationTrack(in.getString(), in.getFloats(), in.getFloats()));
            }
            clips.add(
                    new ImportedCharacter.ClipData(
                            name,
                            duration,
                            looping,
                            List.copyOf(rotations),
                            List.copyOf(translations)));
        }
        return clips;
    }

    /**
     * Write a vector.
     *
     * @param out Where it goes.
     * @param vector The vector.
     */
    private static void putVector(BinaryOut out, Vector3f vector) {
        out.putFloat(vector.x);
        out.putFloat(vector.y);
        out.putFloat(vector.z);
    }

    /**
     * Read a vector.
     *
     * @param in Where it comes from.
     * @return The vector.
     */
    private static Vector3f getVector(BinaryIn in) {
        return new Vector3f(in.getFloat(), in.getFloat(), in.getFloat());
    }
}
