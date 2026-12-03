package com.ikalagaming.characters.view;

import com.ikalagaming.characters.definition.Rig;
import com.ikalagaming.characters.definition.RigMap;
import com.ikalagaming.characters.gltf.GltfImporter;
import com.ikalagaming.characters.gltf.ImportedCharacter;
import com.ikalagaming.characters.registry.CharacterRegistry;
import com.ikalagaming.characters.retarget.Retargeter;

import lombok.NonNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads characters from glTF files onto the loaded rigs: straight onto a rig with the same bones,
 * or moved onto one through a rig map that covers the file's bones.
 *
 * @author Ches Burks
 */
public final class CharacterFiles {
    /** What a glTF file's tint mask folder's name ends with. */
    public static final String MASK_FOLDER_SUFFIX = "_masks";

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
     * else moved through a rig map, else as it is in the file.
     *
     * @param file The character's glTF file.
     * @param registry The loaded definitions.
     * @return The character.
     * @throws IOException If the file can't be read.
     * @throws IllegalArgumentException If it holds no usable character, or it is to be moved onto a
     *     rig that gives no rest skeleton.
     */
    public static ImportedCharacter readAny(@NonNull Path file, @NonNull CharacterRegistry registry)
            throws IOException {
        ImportedCharacter character = withTintMasks(file, GltfImporter.read(file));
        Rig definition = matchingRig(character.rig(), registry);
        if (definition != null) {
            return character.onRig(definition);
        }
        RigMap map = coveringMap(character.rig(), registry);
        if (map == null) {
            return character;
        }
        return retarget(character, map, registry);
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
