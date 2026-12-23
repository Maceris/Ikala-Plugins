package com.ikalagaming.characters.view;

import com.ikalagaming.characters.data.Color;
import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.definition.BodyPlan;
import com.ikalagaming.characters.definition.MaterialTemplate;
import com.ikalagaming.characters.definition.Part;
import com.ikalagaming.characters.definition.Rig;
import com.ikalagaming.characters.design.WearRules;
import com.ikalagaming.characters.gltf.ImportedCharacter;
import com.ikalagaming.characters.pose.Pose;
import com.ikalagaming.characters.pose.PoseSolver;
import com.ikalagaming.characters.pose.Proportions;
import com.ikalagaming.characters.pose.Skeleton;
import com.ikalagaming.characters.registry.CharacterRegistry;
import com.ikalagaming.graphics.SkinnedPart;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Builds one character out of part definitions: each part's mesh for a variant, read from the glTF
 * file its definition names and put on the plan's rig, all merged together with their materials,
 * images and clips. Every file is read once, however many parts come from it.
 *
 * <p>A part names its mesh as {@code file.glb#mesh}, relative to its namespace's content folder. A
 * glTF mesh with several materials comes in as several parts, all belonging to the one part
 * definition.
 *
 * @author Ches Burks
 */
@Slf4j
public final class PartAssembler {
    /** What separates a mesh's file from its name in a part's mesh path. */
    public static final char MESH_SEPARATOR = '#';

    /** A tint mask channel that takes no palette color. */
    public static final int NO_CHANNEL = -1;

    /** What joins a body part's mesh name to a seam's in the name of its cap mesh. */
    public static final String CAP_INFIX = "_cap_";

    /** Floats per vertex: position, normal, tangent, bitangent and texture coordinates. */
    private static final int VERTEX_FLOATS = 14;

    /** The tint mask channels, in order. */
    private static final List<String> MASK_CHANNELS = List.of("r", "g", "b", "a");

    /** Floats in a 4x4 matrix. */
    private static final int MATRIX_SIZE = 16;

    /** Below this, a vertex's blended skinning matrix has no inverse, so the vertex stays. */
    private static final float SINGULAR = 1e-12f;

    /** The most a color's channel holds, see {@link Color}. */
    private static final float COLOR_MAX = 255;

    /**
     * A character built from parts.
     *
     * @param character The merged character, on the plan's rig.
     * @param partIds Which part definition each of the character's parts comes from.
     * @param channels For each of the character's parts, the palette channel each tint mask channel
     *     takes, as a position in {@link BodyPlan#allChannels()}, or {@link #NO_CHANNEL}.
     * @param fallbacks For each of the character's parts, the color each tint mask channel shows
     *     while the design leaves its palette channel uncolored: its material slot's default,
     *     packed as {@link SkinnedPart#pack} packs, or white for none.
     * @param forms For each of the character's parts, the clothing form its mesh is for, or null
     *     for the part's plain mesh.
     */
    public record Assembled(
            @NonNull ImportedCharacter character,
            @NonNull List<Id> partIds,
            @NonNull List<int[]> channels,
            @NonNull List<int[]> fallbacks,
            @NonNull List<String> forms) {
        /**
         * The character's parts that come from a part definition's plain mesh.
         *
         * @param part The part definition's ID.
         * @return The indices of its meshes' parts.
         */
        public List<Integer> partsOf(@NonNull Id part) {
            return partsOf(part, null);
        }

        /**
         * The character's parts that come from a part definition's mesh for a clothing form.
         *
         * @param part The part definition's ID.
         * @param form The form, or null for the plain mesh.
         * @return The indices of its meshes' parts.
         */
        public List<Integer> partsOf(@NonNull Id part, String form) {
            List<Integer> indices = new ArrayList<>();
            for (int i = 0; i < partIds.size(); ++i) {
                if (partIds.get(i).equals(part) && java.util.Objects.equals(forms.get(i), form)) {
                    indices.add(i);
                }
            }
            return indices;
        }
    }

    /**
     * The mesh a part uses on a variant.
     *
     * @param part The part.
     * @param variant The variant.
     * @return Its mesh path, or null if it has none for the variant.
     */
    public static String meshFor(@NonNull Part part, @NonNull String variant) {
        String mesh = part.meshes().get(variant);
        return mesh != null ? mesh : part.meshes().get(Part.ANY_VARIANT);
    }

    /**
     * A layer's mesh for a variant and clothing form: the form's own mesh for the variant, else for
     * any variant, else the same for each thinner form, else the plain mesh for the variant.
     *
     * @param part The part.
     * @param variant The variant.
     * @param form The clothing form, or null for the plain mesh.
     * @param plan The plan, whose forms go thinnest first.
     * @return The mesh asset, or null if the part has none for the variant.
     */
    public static String meshFor(
            @NonNull Part part, @NonNull String variant, String form, @NonNull BodyPlan plan) {
        for (int index = form == null ? -1 : plan.formIndex(form); index >= 0; --index) {
            String suffix = Part.FORM_SEPARATOR + plan.forms().get(index).id();
            String mesh = part.meshes().get(variant + suffix);
            if (mesh == null) {
                mesh = part.meshes().get(Part.ANY_VARIANT + suffix);
            }
            if (mesh != null) {
                return mesh;
            }
        }
        return meshFor(part, variant);
    }

    /**
     * The clothing form whose own mesh a layer shows when worn in a form: the form, else the
     * thickest thinner one it has a mesh for, as {@link #meshFor(Part, String, String, BodyPlan)}
     * picks it.
     *
     * @param part The part.
     * @param variant The variant.
     * @param form The form it is worn in, or null for the reference body's.
     * @param plan The plan, whose forms go thinnest first.
     * @return The form of the mesh shown, or null for the plain mesh.
     */
    public static String formShown(
            @NonNull Part part, @NonNull String variant, String form, @NonNull BodyPlan plan) {
        List<String> own = formsOf(part, variant, plan);
        for (int index = form == null ? -1 : plan.formIndex(form); index > 0; --index) {
            String id = plan.forms().get(index).id();
            if (own.contains(id)) {
                return id;
            }
        }
        return null;
    }

    /**
     * The clothing forms a part has meshes of its own for, for a variant.
     *
     * @param part The part.
     * @param variant The variant.
     * @param plan The plan.
     * @return The forms' names, thinnest first.
     */
    public static List<String> formsOf(
            @NonNull Part part, @NonNull String variant, @NonNull BodyPlan plan) {
        List<String> found = new ArrayList<>();
        for (BodyPlan.Form form : plan.forms()) {
            String suffix = Part.FORM_SEPARATOR + form.id();
            if (part.meshes().containsKey(variant + suffix)
                    || part.meshes().containsKey(Part.ANY_VARIANT + suffix)) {
                found.add(form.id());
            }
        }
        return found;
    }

    /**
     * The name of the mesh that closes a body part's seam ring, shown where the neighbor across the
     * seam is open, like a skeleton forearm below a regular upper arm.
     *
     * @param mesh The body part's mesh name.
     * @param seam The seam.
     * @return The cap mesh's name in the same file.
     */
    public static String capMesh(@NonNull String mesh, @NonNull String seam) {
        return mesh + CAP_INFIX + seam;
    }

    /**
     * The seams where each body part shows a cap: those it welds where the body part across is
     * open. Seams inside a part that fills several slots aren't between parts, so have none.
     *
     * @param parts The parts.
     * @param plan The plan.
     * @return Each capped part's capped seams.
     */
    public static Map<Part, List<String>> cappedSeams(
            @NonNull Collection<Part> parts, @NonNull BodyPlan plan) {
        Map<String, List<Part>> bySeam = new HashMap<>();
        for (Part part : parts) {
            for (String seam : part.outerSeams(plan)) {
                bySeam.computeIfAbsent(seam, s -> new ArrayList<>()).add(part);
            }
        }
        Map<Part, List<String>> capped = new LinkedHashMap<>();
        for (Part part : parts) {
            for (String seam : part.outerSeams(plan)) {
                if (part.seamMode(seam) != Part.SeamMode.WELD) {
                    continue;
                }
                boolean openAcross =
                        bySeam.get(seam).stream()
                                .anyMatch(
                                        other ->
                                                other != part
                                                        && other.seamMode(seam)
                                                                == Part.SeamMode.OPEN);
                if (openAcross) {
                    capped.computeIfAbsent(part, p -> new ArrayList<>()).add(seam);
                }
            }
        }
        return capped;
    }

    /**
     * Build a character out of parts. Parts with no mesh for the variant, or whose file can't be
     * read, are left out with a warning.
     *
     * @param parts The parts, all for the plan.
     * @param plan The plan.
     * @param variant The variant, which picks each part's mesh.
     * @param registry The loaded definitions, which find the parts' files.
     * @return The character, or null if no part could be loaded.
     */
    public static Assembled assemble(
            @NonNull Collection<Part> parts,
            @NonNull BodyPlan plan,
            @NonNull String variant,
            @NonNull CharacterRegistry registry) {
        return assemble(parts, plan, variant, registry, new HashMap<>());
    }

    /**
     * Build a character out of parts, reusing files read before. Reading and moving a file onto the
     * plan's rig is the slow part, so an editor keeps the files it has read.
     *
     * @param parts The parts, all for the plan.
     * @param plan The plan.
     * @param variant The variant, which picks each part's mesh.
     * @param registry The loaded definitions, which find the parts' files.
     * @param files Files read before, on the plan's rig, added to; null for a file that couldn't be
     *     read. It must be safe to use from the calling thread.
     * @return The character, or null if no part could be loaded.
     */
    public static Assembled assemble(
            @NonNull Collection<Part> parts,
            @NonNull BodyPlan plan,
            @NonNull String variant,
            @NonNull CharacterRegistry registry,
            @NonNull Map<Path, ImportedCharacter> files) {
        return assemble(parts, plan, variant, registry, files, false);
    }

    /**
     * Build a character out of parts as {@link #assemble(Collection, BodyPlan, String,
     * CharacterRegistry, Map)} does, and with every layer's meshes for each clothing form too, for
     * an editor that switches between them as body parts change; see {@link Assembled#partsOf(Id,
     * String)}.
     *
     * @param parts The parts, all for the plan.
     * @param plan The plan.
     * @param variant The variant, which picks each part's mesh.
     * @param registry The loaded definitions, which find the parts' files.
     * @param files Files read before, on the plan's rig, added to.
     * @param allForms Whether to add each layer's meshes for every clothing form it has.
     * @return The character, or null if no part could be loaded.
     */
    public static Assembled assemble(
            @NonNull Collection<Part> parts,
            @NonNull BodyPlan plan,
            @NonNull String variant,
            @NonNull CharacterRegistry registry,
            @NonNull Map<Path, ImportedCharacter> files,
            boolean allForms) {
        return assemble(parts, plan, variant, registry, files, allForms, Map.of(), Map.of());
    }

    /**
     * Build a character out of parts all worn together, as a game shows it: each layer in the
     * clothing form it is worn in, layers whose meshes have form targets pushed out over the slots
     * of bulky body parts (see {@link PartForms}), and accessories moved out to rest on what is
     * worn under them (see {@link AccessoryRests}). The editor builds every part's meshes and moves
     * the worn ones by the same rules as they change.
     *
     * @param parts The parts worn, all for the plan.
     * @param plan The plan.
     * @param variant The variant, which picks each part's mesh.
     * @param registry The loaded definitions, which find the parts' files.
     * @param files Files read before, on the plan's rig, added to.
     * @param forms The clothing form each layer is worn in, by part; layers left out show their
     *     plain mesh. See {@link com.ikalagaming.characters.design.WearRules#formFor}.
     * @param slotStandoffs How far the body part in each slot stands out, as a share of the slot's
     *     radius, and on each side where it gives sides; see {@link
     *     com.ikalagaming.characters.design.WearRules#slotStandoffs}.
     * @return The character, or null if no part could be loaded.
     */
    public static Assembled assembleWorn(
            @NonNull Collection<Part> parts,
            @NonNull BodyPlan plan,
            @NonNull String variant,
            @NonNull CharacterRegistry registry,
            @NonNull Map<Path, ImportedCharacter> files,
            @NonNull Map<Id, String> forms,
            @NonNull Map<String, Float> slotStandoffs) {
        return assemble(parts, plan, variant, registry, files, false, forms, slotStandoffs);
    }

    /**
     * Build a character out of parts.
     *
     * @param parts The parts, all for the plan.
     * @param plan The plan.
     * @param variant The variant, which picks each part's mesh.
     * @param registry The loaded definitions, which find the parts' files.
     * @param files Files read before, on the plan's rig, added to.
     * @param allForms Whether to add each layer's meshes for every clothing form it has; if not,
     *     the parts are all worn together, so accessories move out to rest on them, and clothing
     *     leaves off the slots body parts leave unclothed.
     * @param forms The clothing form each layer is worn in, by part, when not adding every form.
     * @param slotStandoffs How far the body part in each slot stands out, which layers with form
     *     targets are pushed out by.
     * @return The character, or null if no part could be loaded.
     */
    private static Assembled assemble(
            Collection<Part> parts,
            BodyPlan plan,
            String variant,
            CharacterRegistry registry,
            Map<Path, ImportedCharacter> files,
            boolean allForms,
            Map<Id, String> forms,
            Map<String, Float> slotStandoffs) {
        List<String> channels = plan.allChannels();
        Map<Part, List<String>> caps = cappedSeams(parts, plan);
        Merger merger =
                new Merger(
                        PartForms.shares(plan, slotStandoffs),
                        plan,
                        template -> registry.get(MaterialTemplate.class, template),
                        allForms ? Set.of() : WearRules.unclothedSlots(parts));
        // Placements turn about the sockets of the rig's rest skeleton, built when first needed
        Skeleton[] restSkeleton = {null};
        for (Part part : parts) {
            AccessoryRests.Resting push =
                    allForms || part.kind() != Part.PartKind.ACCESSORY
                            ? AccessoryRests.Resting.NONE
                            : AccessoryRests.resting(
                                    plan, AccessoryRests.socketOf(plan, part), parts, variant);
            String worn = allForms ? null : formShown(part, variant, forms.get(part.id()), plan);
            addMesh(
                    part,
                    meshFor(part, variant, worn, plan),
                    worn,
                    push,
                    caps,
                    plan,
                    variant,
                    registry,
                    files,
                    merger,
                    channels,
                    restSkeleton);
            if (allForms && part.covering()) {
                for (String form : formsOf(part, variant, plan)) {
                    addMesh(
                            part,
                            meshFor(part, variant, form, plan),
                            form,
                            AccessoryRests.Resting.NONE,
                            Map.of(),
                            plan,
                            variant,
                            registry,
                            files,
                            merger,
                            channels,
                            restSkeleton);
                }
            }
        }
        return merger.result();
    }

    /**
     * Add one of a part's meshes, and its caps, to a character being built.
     *
     * @param part The part.
     * @param mesh The mesh asset, or null to add nothing.
     * @param form The clothing form the mesh is for, or null for the part's plain mesh.
     * @param resting How an accessory moves and grows to rest on what is worn.
     * @param caps The seams where each part shows a cap.
     * @param plan The plan.
     * @param variant The variant.
     * @param registry The loaded definitions.
     * @param files Files read before, added to.
     * @param merger Where the meshes go.
     * @param channels The palette channels tints are numbered by.
     * @param restSkeleton The rig's rest skeleton, built when first needed, in [0].
     */
    private static void addMesh(
            Part part,
            String mesh,
            String form,
            AccessoryRests.Resting resting,
            Map<Part, List<String>> caps,
            BodyPlan plan,
            String variant,
            CharacterRegistry registry,
            Map<Path, ImportedCharacter> files,
            Merger merger,
            List<String> channels,
            Skeleton[] restSkeleton) {
        if (mesh == null) {
            return;
        }
        int split = mesh.indexOf(MESH_SEPARATOR);
        String fileName = split < 0 ? mesh : mesh.substring(0, split);
        String meshName = split < 0 ? null : mesh.substring(split + 1);
        Path file = registry.asset(part.id().namespace(), fileName);
        if (file == null) {
            log.warn("{} names {}, but its namespace has no folder on disk", part.id(), mesh);
            return;
        }
        ImportedCharacter source = files.get(file);
        if (source == null && !files.containsKey(file)) {
            source = read(file, registry, plan);
            files.put(file, source);
        }
        if (source != null) {
            Part.Placement placement =
                    part.kind() == Part.PartKind.ACCESSORY
                            ? part.placementFor(variant)
                            : Part.Placement.NONE;
            if ((placement != Part.Placement.NONE || !resting.none()) && restSkeleton[0] == null) {
                Rig rig = registry.get(Rig.class, plan.rig());
                restSkeleton[0] = rig != null && rig.hasRest() ? rig.skeleton() : source.skeleton();
            }
            merger.add(source, part, meshName, channels, placement, resting, restSkeleton[0], form);
            for (String seam : caps.getOrDefault(part, List.of())) {
                if (meshName == null) {
                    log.warn("{} has no mesh name to find its {} cap by", part.id(), seam);
                    continue;
                }
                merger.add(
                        source,
                        part,
                        capMesh(meshName, seam),
                        channels,
                        Part.Placement.NONE,
                        AccessoryRests.Resting.NONE,
                        null,
                        null);
            }
        }
    }

    /**
     * Read a file onto the plan's rig.
     *
     * @param file The file.
     * @param registry The loaded definitions.
     * @param plan The plan.
     * @return The character, or null if it can't be read or isn't on the plan's rig.
     */
    private static ImportedCharacter read(Path file, CharacterRegistry registry, BodyPlan plan) {
        try {
            ImportedCharacter character = CharacterFiles.readAny(file, registry);
            if (!character.rig().id().equals(plan.rig())) {
                log.warn("{} isn't on {} or a rig mapped to it", file, plan.rig());
                return null;
            }
            return character;
        } catch (IOException | IllegalArgumentException e) {
            log.warn("Couldn't read {}: {}", file, e.getMessage());
            return null;
        }
    }

    /** Merges the chosen meshes of several characters on the same rig into one. */
    private static final class Merger {
        /** How far layers push out over each body slot; see {@link PartForms#shares}. */
        private final Map<String, Float> amounts;

        /** The plan, whose chains parts on them are made for. */
        private final BodyPlan plan;

        /** The rig and rest pose, from the first character. */
        private ImportedCharacter first;

        /** The merged parts. */
        private final List<ImportedCharacter.Part> parts = new ArrayList<>();

        /** Which part definition each merged part comes from. */
        private final List<Id> partIds = new ArrayList<>();

        /** The clothing form each part's mesh is for, or null for a plain mesh. */
        private final List<String> forms = new ArrayList<>();

        /** Each merged part's tint mask channels' colors while their channels are uncolored. */
        private final List<int[]> fallbacks = new ArrayList<>();

        /** Each merged part's tint mask channels' palette channels. */
        private final List<int[]> channels = new ArrayList<>();

        /** The merged materials. */
        private final List<ImportedCharacter.MaterialData> materials = new ArrayList<>();

        /** The merged images. */
        private final List<ImportedCharacter.ImageData> images = new ArrayList<>();

        /** The clips by name, the first character's of each name. */
        private final Map<String, ImportedCharacter.ClipData> clips = new LinkedHashMap<>();

        /**
         * Each character's materials among the merged ones, by their index in the character: only
         * those its chosen meshes use are merged, so one mesh from a batch file doesn't bring every
         * other part's textures.
         */
        private final Map<ImportedCharacter, Map<Integer, Integer>> mergedMaterials =
                new HashMap<>();

        /** Each character's images among the merged ones, by their index in the character. */
        private final Map<ImportedCharacter, Map<Integer, Integer>> mergedImages = new HashMap<>();

        /** Finds a material template by its ID, null for one that isn't loaded. */
        private final Function<Id, MaterialTemplate> templates;

        /** The body slots worn body parts leave unclothed, which covering parts leave off. */
        private final Set<String> unclothed;

        /**
         * A merger.
         *
         * @param amounts How far layers push out over each body slot.
         * @param plan The plan.
         * @param templates Finds a material template by its ID, null for one that isn't loaded.
         * @param unclothed The body slots worn body parts leave unclothed.
         */
        Merger(
                Map<String, Float> amounts,
                BodyPlan plan,
                Function<Id, MaterialTemplate> templates,
                Set<String> unclothed) {
            this.amounts = amounts;
            this.plan = plan;
            this.templates = templates;
            this.unclothed = unclothed;
        }

        /**
         * Add a part's meshes from a character.
         *
         * @param source The character read from the part's file.
         * @param part The part definition.
         * @param meshName The glTF mesh's name, or null for every mesh in the file.
         * @param channelNames The palette channels tints are numbered by.
         * @param placement Where an accessory's meshes move on their socket.
         * @param resting How an accessory's meshes move and grow to rest on what is worn.
         * @param reference The rig's rest skeleton, whose sockets placements turn about; null when
         *     there is no placement or rest.
         * @param form The clothing form the mesh is for, or null for the part's plain mesh.
         */
        void add(
                ImportedCharacter source,
                Part part,
                String meshName,
                List<String> channelNames,
                Part.Placement placement,
                AccessoryRests.Resting resting,
                Skeleton reference,
                String form) {
            if (first == null) {
                first = source;
            }
            boolean found = false;
            for (ImportedCharacter.Part piece : source.parts()) {
                // A mesh with several materials comes in as name.0, name.1 and so on; caps come
                // only by name, where the neighbor across their seam is open
                boolean matches =
                        meshName == null
                                ? !piece.name().contains(CAP_INFIX)
                                : piece.name().equals(meshName)
                                        || piece.name().startsWith(meshName + ".");
                if (!matches) {
                    continue;
                }
                found = true;
                if (placement != Part.Placement.NONE || !resting.none()) {
                    piece = placed(piece, reference, placement, resting);
                }
                float[] chainLengths = part.chainLengths(plan);
                if (chainLengths != null) {
                    piece =
                            onRigChain(
                                    piece,
                                    source.skeleton(),
                                    plan,
                                    Map.of(part.extension(), chainLengths));
                }
                if (part.covering() && !amounts.isEmpty()) {
                    piece = PartForms.displace(piece, amounts);
                }
                if (part.covering() && !unclothed.isEmpty()) {
                    piece =
                            UnclothedSlots.without(
                                    piece, UnclothedSlots.bones(source.rig(), plan, unclothed));
                }
                int material = material(source, piece.material(), part);
                parts.add(
                        new ImportedCharacter.Part(
                                piece.name(),
                                piece.vertices(),
                                piece.joints(),
                                piece.weights(),
                                piece.indices(),
                                material,
                                piece.min(),
                                piece.max(),
                                piece.formTargets()));
                partIds.add(part.id());
                forms.add(form);
                String materialName =
                        material < 0 ? null : source.materials().get(piece.material()).name();
                channels.add(maskChannels(part, materialName, channelNames));
                fallbacks.add(maskFallbacks(part, materialName));
            }
            if (!found) {
                log.warn("{} names the mesh {}, which isn't in its file", part.id(), meshName);
            }
            source.clips().forEach(clip -> clips.putIfAbsent(clip.name(), clip));
        }

        /**
         * A character's material among the merged ones, merged with the images it uses the first
         * time it is asked for.
         *
         * @param source The character.
         * @param index The material's index in the character, or -1 for none.
         * @param part The part the mesh using it is for, to name in a warning.
         * @return The material's index among the merged ones, or -1 for none, as for an index the
         *     character has no material for.
         */
        private int material(ImportedCharacter source, int index, Part part) {
            if (index < 0) {
                return -1;
            }
            if (index >= source.materials().size()) {
                log.warn(
                        "{} has a mesh with material {}, which its file doesn't have",
                        part.id(),
                        index);
                return -1;
            }
            Map<Integer, Integer> merged =
                    mergedMaterials.computeIfAbsent(source, s -> new HashMap<>());
            Integer known = merged.get(index);
            if (known != null) {
                return known;
            }
            Map<Integer, Integer> sourceImages =
                    mergedImages.computeIfAbsent(source, s -> new HashMap<>());
            ImportedCharacter.MaterialData data =
                    source.materials()
                            .get(index)
                            .remapped(
                                    image -> {
                                        if (image >= source.images().size()) {
                                            return -1;
                                        }
                                        return sourceImages.computeIfAbsent(
                                                image,
                                                i -> {
                                                    images.add(source.images().get(i));
                                                    return images.size() - 1;
                                                });
                                    });
            materials.add(data.withShading(shading(part, data.name())));
            merged.put(index, materials.size() - 1);
            return materials.size() - 1;
        }

        /**
         * The shading a part's material takes from the template of its material slot. A file's
         * material is merged once, so the first part to use it decides.
         *
         * @param part The part.
         * @param materialName The material's name in the file.
         * @return The shading, none if no slot names the material or its template isn't loaded.
         */
        private ImportedCharacter.Shading shading(Part part, String materialName) {
            for (Part.MaterialSlot slot : part.materialSlots()) {
                if (!slot.name().equals(materialName)) {
                    continue;
                }
                MaterialTemplate template = templates.apply(slot.template());
                if (template == null) {
                    break;
                }
                return new ImportedCharacter.Shading(
                        template.subsurface(), template.sheen(), template.sheenTint());
            }
            return ImportedCharacter.Shading.NONE;
        }

        /**
         * Which palette channel each tint mask channel of a mesh takes, from the part's material
         * slot of the mesh's material.
         *
         * @param part The part.
         * @param materialName The mesh's material's name, or null.
         * @param channelNames The palette channels tints are numbered by.
         * @return The channels, r, g, b and a.
         */
        private static int[] maskChannels(
                Part part, String materialName, List<String> channelNames) {
            int[] mapped = new int[MASK_CHANNELS.size()];
            Arrays.fill(mapped, NO_CHANNEL);
            for (Part.MaterialSlot slot : part.materialSlots()) {
                if (materialName != null && !slot.name().equals(materialName)) {
                    continue;
                }
                for (int c = 0; c < MASK_CHANNELS.size(); ++c) {
                    String channel = slot.channels().get(MASK_CHANNELS.get(c));
                    if (channel != null) {
                        mapped[c] = channelNames.indexOf(channel);
                    }
                }
                break;
            }
            return mapped;
        }

        /**
         * The color each of a part's tint mask channels shows while its palette channel is
         * uncolored: its material slot's default.
         *
         * @param part The part definition.
         * @param materialName The mesh's material's name, or null for the part's first slot.
         * @return The packed colors, white where the slot has no default.
         */
        private static int[] maskFallbacks(Part part, String materialName) {
            int[] colors = new int[MASK_CHANNELS.size()];
            Arrays.fill(colors, SkinnedPart.WHITE);
            for (Part.MaterialSlot slot : part.materialSlots()) {
                if (materialName != null && !slot.name().equals(materialName)) {
                    continue;
                }
                for (int c = 0; c < MASK_CHANNELS.size(); ++c) {
                    Color color = slot.defaults().get(MASK_CHANNELS.get(c));
                    if (color != null) {
                        colors[c] =
                                SkinnedPart.pack(
                                        color.red() / COLOR_MAX,
                                        color.green() / COLOR_MAX,
                                        color.blue() / COLOR_MAX);
                    }
                }
                break;
            }
            return colors;
        }

        /**
         * The merged character.
         *
         * @return It, or null if nothing was added.
         */
        Assembled result() {
            if (first == null) {
                return null;
            }
            ImportedCharacter merged =
                    new ImportedCharacter(
                            first.name(),
                            first.rig(),
                            first.rest(),
                            parts,
                            new ArrayList<>(clips.values()),
                            materials,
                            images);
            return new Assembled(merged, partIds, channels, fallbacks, forms);
        }
    }

    /**
     * Where a bone is at rest, in model space.
     *
     * @param skeleton The skeleton.
     * @param bone The bone's index.
     * @param out Where to put it.
     * @return out.
     */
    public static Vector3f restPosition(Skeleton skeleton, int bone, Vector3f out) {
        return skeleton.inverseBind(bone, new Matrix4f()).invert().getTranslation(out);
    }

    /**
     * Move an accessory's mesh by its placement, about its socket on the rig's rest skeleton. A
     * rigid accessory is weighted to its socket bone, so the bone with the most weight over the
     * mesh is the socket; a joint slot with no weight doesn't count. Form targets turn and scale
     * with the mesh.
     *
     * @param piece The mesh.
     * @param reference The rig's rest skeleton.
     * @param placement The placement.
     * @return The moved mesh.
     */
    static ImportedCharacter.Part placed(
            ImportedCharacter.Part piece, Skeleton reference, Part.Placement placement) {
        return placed(piece, reference, placement, AccessoryRests.Resting.NONE);
    }

    /**
     * Move an accessory's mesh by its placement and then its rest on what is worn, both about its
     * socket on the rig's rest skeleton (see {@link #placed(ImportedCharacter.Part, Skeleton,
     * Part.Placement)}).
     *
     * @param piece The mesh.
     * @param reference The rig's rest skeleton.
     * @param placement The placement.
     * @param resting How it rests on what is worn.
     * @return The moved mesh.
     */
    static ImportedCharacter.Part placed(
            ImportedCharacter.Part piece,
            Skeleton reference,
            Part.Placement placement,
            AccessoryRests.Resting resting) {
        int bone = heaviestBone(piece);
        if (bone < 0) {
            return piece;
        }
        Vector3f socket = restPosition(reference, bone, new Vector3f());
        Matrix4f move = placement.matrix(socket, new Matrix4f());
        if (!resting.none()) {
            resting.matrix(socket, new Matrix4f()).mul(move, move);
        }
        return transformed(piece, move);
    }

    /**
     * A mesh moved by a transform in model space, its normals, tangents and form targets with it.
     *
     * @param piece The mesh.
     * @param move The transform.
     * @return The moved mesh.
     */
    static ImportedCharacter.Part transformed(ImportedCharacter.Part piece, Matrix4f move) {
        // A scale that differs by axis leans normals the other way from the surface
        Matrix3f normals = move.normal(new Matrix3f());
        float[] vertices = piece.vertices().clone();
        Vector3f min = new Vector3f(Float.POSITIVE_INFINITY);
        Vector3f max = new Vector3f(Float.NEGATIVE_INFINITY);
        Vector3f v = new Vector3f();
        for (int base = 0; base < vertices.length; base += VERTEX_FLOATS) {
            move.transformPosition(v.set(vertices[base], vertices[base + 1], vertices[base + 2]));
            put(v, vertices, base);
            min.min(v);
            max.max(v);
            v.set(vertices[base + 3], vertices[base + 4], vertices[base + 5]);
            put(normals.transform(v).normalize(), vertices, base + 3);
            // Tangent and bitangent lie along the surface, so they stretch with it
            for (int direction = base + 6; direction < base + 12; direction += 3) {
                v.set(vertices[direction], vertices[direction + 1], vertices[direction + 2]);
                put(move.transformDirection(v).normalize(), vertices, direction);
            }
        }
        // A target is how far each vertex moves, so it takes the move's turn and scale only
        Map<String, float[]> targets = new LinkedHashMap<>();
        for (Map.Entry<String, float[]> target : piece.formTargets().entrySet()) {
            float[] offsets = target.getValue().clone();
            for (int at = 0; at + 2 < offsets.length; at += 3) {
                v.set(offsets[at], offsets[at + 1], offsets[at + 2]);
                put(move.transformDirection(v), offsets, at);
            }
            targets.put(target.getKey(), offsets);
        }
        return new ImportedCharacter.Part(
                piece.name(),
                vertices,
                piece.joints(),
                piece.weights(),
                piece.indices(),
                piece.material(),
                min,
                max,
                targets);
    }

    /**
     * The bone with the most weight over a mesh.
     *
     * @param piece The mesh.
     * @return The bone's index, or -1 if no vertex has weight.
     */
    static int heaviestBone(ImportedCharacter.Part piece) {
        Map<Integer, Float> total = new HashMap<>();
        int count = Math.min(piece.joints().length, piece.weights().length);
        for (int i = 0; i < count; ++i) {
            if (piece.weights()[i] > 0) {
                total.merge(piece.joints()[i], piece.weights()[i], Float::sum);
            }
        }
        int heaviest = -1;
        float most = 0;
        for (Map.Entry<Integer, Float> bone : total.entrySet()) {
            // Ties go to the lower index, so the choice doesn't depend on the map's order
            if (bone.getValue() > most || bone.getValue() == most && bone.getKey() < heaviest) {
                heaviest = bone.getKey();
                most = bone.getValue();
            }
        }
        return heaviest;
    }

    /**
     * Move a mesh made on a longer extension chain back onto the rig's own chain, so that posing
     * with the longer chain (see {@link Proportions#withChains}) puts it where it was made. Each
     * vertex goes through the inverse of its weighted bones' skinning matrices for the longer
     * chain.
     *
     * @param piece The mesh, made on the longer chain.
     * @param skeleton The skeleton it is skinned to.
     * @param plan The plan, which lists the chains' bones.
     * @param chains How much longer each chain's bones are, by chain.
     * @return The mesh at the rig's lengths.
     */
    public static ImportedCharacter.Part onRigChain(
            @NonNull ImportedCharacter.Part piece,
            @NonNull Skeleton skeleton,
            @NonNull BodyPlan plan,
            @NonNull Map<String, float[]> chains) {
        Proportions longer = Proportions.neutral(skeleton).withChains(plan, chains);
        PoseSolver solver = new PoseSolver(skeleton);
        solver.solve(new Pose(skeleton), longer);
        float[] palette = new float[skeleton.size() * Skeleton.MATRIX_FLOATS];
        solver.writePalette(longer, palette, 0);
        Matrix4f[] skins = new Matrix4f[skeleton.size()];
        for (int b = 0; b < skins.length; ++b) {
            skins[b] = new Matrix4f().set(palette, b * Skeleton.MATRIX_FLOATS);
        }
        float[] vertices = piece.vertices().clone();
        Vector3f min = new Vector3f(Float.POSITIVE_INFINITY);
        Vector3f max = new Vector3f(Float.NEGATIVE_INFINITY);
        Vector3f v = new Vector3f();
        Matrix4f blend = new Matrix4f();
        Matrix3f normals = new Matrix3f();
        float[] sum = new float[MATRIX_SIZE];
        float[] one = new float[MATRIX_SIZE];
        int[] joints = piece.joints();
        float[] weights = piece.weights();
        for (int vertex = 0; vertex * VERTEX_FLOATS < vertices.length; ++vertex) {
            int base = vertex * VERTEX_FLOATS;
            // The renderer blends the matrices element by element, so undo that blend
            Arrays.fill(sum, 0);
            for (int k = 0; k < 4; ++k) {
                float weight = weights[vertex * 4 + k];
                if (weight > 0) {
                    skins[joints[vertex * 4 + k]].get(one);
                    for (int e = 0; e < MATRIX_SIZE; ++e) {
                        sum[e] += weight * one[e];
                    }
                }
            }
            blend.set(sum);
            v.set(vertices[base], vertices[base + 1], vertices[base + 2]);
            if (Math.abs(blend.determinant()) < SINGULAR) {
                min.min(v);
                max.max(v);
                continue;
            }
            blend.invert().transformPosition(v);
            put(v, vertices, base);
            min.min(v);
            max.max(v);
            blend.normal(normals);
            v.set(vertices[base + 3], vertices[base + 4], vertices[base + 5]);
            put(normals.transform(v).normalize(), vertices, base + 3);
            for (int direction = base + 6; direction < base + 12; direction += 3) {
                v.set(vertices[direction], vertices[direction + 1], vertices[direction + 2]);
                put(blend.transformDirection(v).normalize(), vertices, direction);
            }
        }
        return piece.withVertices(vertices, min, max);
    }

    /**
     * Write a vector into an array.
     *
     * @param v The vector.
     * @param out The array.
     * @param at Where its x goes.
     */
    private static void put(Vector3f v, float[] out, int at) {
        out[at] = v.x;
        out[at + 1] = v.y;
        out[at + 2] = v.z;
    }

    /** Static methods only. */
    private PartAssembler() {}
}
