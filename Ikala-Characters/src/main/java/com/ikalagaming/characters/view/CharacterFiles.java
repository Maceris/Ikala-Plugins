package com.ikalagaming.characters.view;

import com.ikalagaming.characters.bake.CharacterBake;
import com.ikalagaming.characters.bake.CharacterSections;
import com.ikalagaming.characters.definition.Rig;
import com.ikalagaming.characters.definition.RigMap;
import com.ikalagaming.characters.gltf.GltfImporter;
import com.ikalagaming.characters.gltf.ImportedCharacter;
import com.ikalagaming.characters.registry.CharacterRegistry;
import com.ikalagaming.characters.retarget.Retargeter;
import com.ikalagaming.graphics.asset.AssetFile;
import com.ikalagaming.graphics.asset.AssetFormatException;
import com.ikalagaming.graphics.asset.AssetMetadata;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Reads characters from glTF files onto the loaded rigs: straight onto a rig with the same bones,
 * or moved onto one through a rig map that covers the file's bones.
 *
 * <p>A game reads baked files instead: for each glTF file a build names, the {@code .ika} file
 * beside it that {@link CharacterBake} wrote, already on its rig, so it reads no glTF and moves
 * nothing at runtime. Which one is read is set for the whole program; see {@link
 * #setReadBaked(boolean)}.
 *
 * @author Ches Burks
 */
@Slf4j
public final class CharacterFiles {
    /** What a glTF file's tint mask folder's name ends with. */
    public static final String MASK_FOLDER_SUFFIX = "_masks";

    /**
     * The system property that has a game read glTF files rather than baked ones, to try parts
     * before they are baked: {@code -Dikala.characters.raw=true}.
     */
    public static final String RAW_PROPERTY = "ikala.characters.raw";

    /** Whether builds read the baked files beside the glTF files they name. */
    private static volatile boolean readBaked;

    /**
     * A character read from its glTF file and put on a rig, and what that took.
     *
     * @param character The character.
     * @param inputs The definitions it was put on its rig with, as text: the rig it matched, or the
     *     rig map and rig it was moved through, or nothing. A bake is out of date when they change.
     */
    public record Placed(@NonNull ImportedCharacter character, @NonNull String inputs) {}

    /**
     * Have builds read baked files rather than glTF files, as a game does, or glTF files, as the
     * editor does while parts are tried before they are baked.
     *
     * @param baked Whether to read baked files.
     */
    public static void setReadBaked(boolean baked) {
        readBaked = baked;
    }

    /** Have builds read baked files, as a game does, unless {@value #RAW_PROPERTY} is set. */
    public static void readBakedUnlessRaw() {
        setReadBaked(!Boolean.getBoolean(RAW_PROPERTY));
    }

    /**
     * Whether builds read baked files.
     *
     * @return Whether they do.
     */
    public static boolean readsBaked() {
        return readBaked;
    }

    /**
     * Read a character, putting it on the loaded rig with exactly its bones if there is one.
     *
     * @param file The glTF file.
     * @param registry The loaded definitions.
     * @return The character.
     * @throws IOException If the file can't be read.
     * @throws IllegalArgumentException If it holds no usable character.
     */
    public static ImportedCharacter read(@NonNull Path file, @NonNull CharacterRegistry registry)
            throws IOException {
        ImportedCharacter character = withTintMasks(file, GltfImporter.read(file));
        Rig definition = matchingRig(character.rig(), registry);
        return definition == null ? character : character.onRig(definition);
    }

    /**
     * Read a character moved onto a rig through the loaded rig map that covers its bones. The map's
     * rig's rest skeleton gives the bones and twists the character doesn't.
     *
     * @param file The character's glTF file.
     * @param registry The loaded definitions.
     * @return The moved character.
     * @throws IOException If the file can't be read.
     * @throws IllegalArgumentException If no rig map covers the character, or the map's rig gives
     *     no rest skeleton.
     */
    public static ImportedCharacter readRetargeted(
            @NonNull Path file, @NonNull CharacterRegistry registry) throws IOException {
        ImportedCharacter source = withTintMasks(file, GltfImporter.read(file));
        RigMap map = coveringMap(source.rig(), registry);
        if (map == null) {
            throw new IllegalArgumentException("No loaded rig map covers the skeleton's bones");
        }
        return retarget(source, map, registry);
    }

    /**
     * Read a character onto a loaded rig whichever way works: straight on if a rig has its bones,
     * else moved through a rig map, else as it is in the file. While builds read baked files, the
     * baked file beside it is read instead.
     *
     * @param file The character's glTF file.
     * @param registry The loaded definitions.
     * @return The character.
     * @throws IOException If the file, or its baked file, can't be read.
     * @throws IllegalArgumentException If it holds no usable character, or it is to be moved onto a
     *     rig that gives no rest skeleton.
     */
    public static ImportedCharacter readAny(@NonNull Path file, @NonNull CharacterRegistry registry)
            throws IOException {
        if (readBaked) {
            return readBaked(file, registry);
        }
        return place(file, registry).character();
    }

    /**
     * Read a character from its glTF file onto a loaded rig as {@link #readAny} does, whether or
     * not builds read baked files, and say what that took. This is what a bake writes.
     *
     * @param file The character's glTF file.
     * @param registry The loaded definitions.
     * @return The character and the definitions it was placed with.
     * @throws IOException If the file can't be read.
     * @throws IllegalArgumentException If it holds no usable character, or it is to be moved onto a
     *     rig that gives no rest skeleton.
     */
    public static Placed place(@NonNull Path file, @NonNull CharacterRegistry registry)
            throws IOException {
        ImportedCharacter character = withTintMasks(file, GltfImporter.read(file));
        Rig definition = matchingRig(character.rig(), registry);
        if (definition != null) {
            return new Placed(character.onRig(definition), "rig " + definition);
        }
        RigMap map = coveringMap(character.rig(), registry);
        if (map == null) {
            return new Placed(character, "");
        }
        return new Placed(
                retarget(character, map, registry),
                "map " + map + " onto " + registry.get(Rig.class, map.rig()));
    }

    /**
     * Read a file of held items, like weapons: the meshes as they are in the glTF file, or its
     * baked file while builds read baked files.
     *
     * @param file The glTF file.
     * @param registry The loaded definitions.
     * @return The file's meshes.
     * @throws IOException If the file, or its baked file, can't be read.
     * @throws IllegalArgumentException If it holds no usable meshes.
     */
    public static ImportedCharacter readHeld(
            @NonNull Path file, @NonNull CharacterRegistry registry) throws IOException {
        return readBaked ? readBaked(file, registry) : GltfImporter.read(file);
    }

    /**
     * Read the baked file beside a glTF file, put on the loaded rig with its bones.
     *
     * @param file The glTF file.
     * @param registry The loaded definitions.
     * @return The character.
     * @throws IOException If there is no baked file, or it can't be read.
     */
    static ImportedCharacter readBaked(Path file, CharacterRegistry registry) throws IOException {
        Path baked = CharacterBake.bakedFile(file);
        if (!Files.isRegularFile(baked)) {
            throw new IOException(
                    file.getFileName() + " isn't baked; bake the characters to write " + baked);
        }
        ImportedCharacter character;
        try {
            AssetFile asset = AssetFile.open(baked, CharacterSections.known());
            String stale = staleness(file, baked, asset.metadata(), registry);
            if (stale != null) {
                log.warn("Loading {}, which is stale: {}; bake the characters again", baked, stale);
            }
            character = CharacterSections.decode(asset);
        } catch (AssetFormatException | UncheckedIOException e) {
            throw new IOException("Couldn't read " + baked + ": " + e.getMessage(), e);
        }
        Rig definition = matchingRig(character.rig(), registry);
        return definition == null ? character : character.onRig(definition);
    }

    /**
     * Why a baked file may not match its glTF file, checked as it loads: the bake that wrote it is
     * another version, or the glTF file or its tint masks are newer than it and the inputs' hash no
     * longer matches the one it records. Times alone can't tell, as a checkout writes files in any
     * order, so the hash, which reads the sources, is only taken when the times disagree.
     *
     * @param file The glTF file.
     * @param baked The baked file.
     * @param metadata The baked file's metadata.
     * @param registry The loaded definitions, which the hash covers.
     * @return Why it is stale, or null if it is current.
     * @throws IOException If the files can't be read.
     */
    public static String staleness(
            Path file, Path baked, AssetMetadata metadata, CharacterRegistry registry)
            throws IOException {
        if (!CharacterBake.EXPORTER.equals(metadata.exporter())
                || !CharacterBake.BAKE_VERSION.equals(metadata.exporterVersion())) {
            return "made by " + metadata.exporter() + " " + metadata.exporterVersion();
        }
        if (!Files.isRegularFile(file) || !newerThan(file, baked)) {
            return null;
        }
        String recorded = metadata.get(AssetMetadata.SOURCE_HASH);
        return CharacterBake.sourceHash(file, registry).equals(recorded)
                ? null
                : file.getFileName() + ", its tint masks or the rigs changed after it was baked";
    }

    /**
     * Whether a glTF file or any of its tint masks was written after a baked file.
     *
     * @param file The glTF file.
     * @param baked The baked file.
     * @return Whether one is newer.
     * @throws IOException If the times can't be read.
     */
    private static boolean newerThan(Path file, Path baked) throws IOException {
        FileTime bakedAt = Files.getLastModifiedTime(baked);
        if (Files.getLastModifiedTime(file).compareTo(bakedAt) > 0) {
            return true;
        }
        Path masks = maskFolder(file);
        if (!Files.isDirectory(masks)) {
            return false;
        }
        try (Stream<Path> list = Files.list(masks)) {
            for (Path mask : (Iterable<Path>) list::iterator) {
                if (Files.getLastModifiedTime(mask).compareTo(bakedAt) > 0) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Move a character onto a rig map's rig, about the rig's rest skeleton.
     *
     * @param character The character, on the map's source bones.
     * @param map The rig map.
     * @param registry The loaded definitions.
     * @return The moved character.
     * @throws IllegalArgumentException If the map's rig isn't loaded or gives no rest skeleton.
     */
    private static ImportedCharacter retarget(
            ImportedCharacter character, RigMap map, CharacterRegistry registry) {
        Rig target = registry.get(Rig.class, map.rig());
        if (target == null || !target.hasRest()) {
            throw new IllegalArgumentException(
                    "The rig " + map.rig() + " isn't loaded with a rest skeleton to move onto");
        }
        return Retargeter.retarget(character, map, target, target.rest());
    }

    /**
     * The folder beside a glTF file that holds its tint masks: the file's name without its
     * extension, then {@value #MASK_FOLDER_SUFFIX}, like {@code top_hat_masks} for {@code
     * top_hat.glb}. glTF has no place for tint masks, and exporters drop images nothing uses.
     *
     * @param file The glTF file.
     * @return The folder.
     */
    public static Path maskFolder(@NonNull Path file) {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return file.resolveSibling((dot > 0 ? name.substring(0, dot) : name) + MASK_FOLDER_SUFFIX);
    }

    /**
     * Give a character the tint masks beside its file: for each base color image, a PNG in the mask
     * folder with the image's name, like {@code top_hat_masks/top_hat_emit.png}.
     *
     * @param file The glTF file.
     * @param character The character read from it.
     * @return The character with its masks, or as it was if it has none.
     * @throws IOException If a mask can't be read.
     */
    static ImportedCharacter withTintMasks(Path file, ImportedCharacter character)
            throws IOException {
        Path folder = maskFolder(file);
        if (!Files.isDirectory(folder)) {
            return character;
        }
        Map<Integer, ImportedCharacter.ImageData> masks = new HashMap<>();
        for (int i = 0; i < character.images().size(); ++i) {
            String name = character.images().get(i).name();
            int dot = name.lastIndexOf('.');
            String stem = dot > 0 ? name.substring(0, dot) : name;
            Path mask = folder.resolve(stem + ".png");
            if (Files.isRegularFile(mask)) {
                masks.put(
                        i,
                        new ImportedCharacter.ImageData(
                                stem + MASK_FOLDER_SUFFIX, "image/png", Files.readAllBytes(mask)));
            }
        }
        return character.withTintMasks(masks);
    }

    /**
     * Find a loaded rig with exactly the imported skeleton's bones.
     *
     * @param imported The imported rig.
     * @param registry The loaded definitions.
     * @return The definition, or null if none matches.
     */
    private static Rig matchingRig(Rig imported, CharacterRegistry registry) {
        Set<String> names = names(imported.bones());
        for (Rig rig : registry.all(Rig.class)) {
            if (names(rig.bones()).equals(names)) {
                return rig;
            }
        }
        return null;
    }

    /**
     * The names of some bones.
     *
     * @param bones The bones.
     * @return Their names.
     */
    private static Set<String> names(List<Rig.Bone> bones) {
        Set<String> names = new HashSet<>();
        bones.forEach(bone -> names.add(bone.name()));
        return names;
    }

    /**
     * Find a loaded rig map that maps or drops every bone of a skeleton.
     *
     * @param imported The skeleton's rig.
     * @param registry The loaded definitions.
     * @return The map, or null if none does.
     */
    private static RigMap coveringMap(Rig imported, CharacterRegistry registry) {
        for (RigMap map : registry.all(RigMap.class)) {
            boolean covers =
                    imported.bones().stream()
                            .allMatch(
                                    bone ->
                                            map.bones().containsKey(bone.name())
                                                    || map.drop().contains(bone.name()));
            if (covers) {
                return map;
            }
        }
        return null;
    }

    /** Static methods only. */
    private CharacterFiles() {}
}
