package com.ikalagaming.characters.view;

import com.ikalagaming.characters.data.Color;
import com.ikalagaming.characters.data.ColorCode;
import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.data.Range;
import com.ikalagaming.characters.definition.BodyPlan;
import com.ikalagaming.characters.definition.Decal;
import com.ikalagaming.characters.definition.DecalUse;
import com.ikalagaming.characters.definition.Design;
import com.ikalagaming.characters.definition.FxUse;
import com.ikalagaming.characters.definition.Palette;
import com.ikalagaming.characters.definition.Part;
import com.ikalagaming.characters.definition.Rig;
import com.ikalagaming.characters.definition.Slider;
import com.ikalagaming.characters.design.Equipment;
import com.ikalagaming.characters.design.LookStack;
import com.ikalagaming.characters.design.WearRules;
import com.ikalagaming.characters.gltf.ImportedCharacter;
import com.ikalagaming.characters.pose.Proportions;
import com.ikalagaming.characters.pose.Skeleton;
import com.ikalagaming.characters.pose.SpringChains;
import com.ikalagaming.characters.pose.WingMotion;
import com.ikalagaming.characters.registry.CharacterRegistry;
import com.ikalagaming.graphics.SkinnedPart;
import com.ikalagaming.graphics.Skins;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3d;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * Builds characters as a game shows them: a design with its equipment in, the worn parts' meshes
 * out, with layers in the forms they are worn in and pushed out by the slots' standoffs,
 * accessories rested, the body's covered regions hidden, proportions from the sliders, tints, the
 * decal and the held items on their sockets. Only the worn parts are read. The character editor
 * builds every part instead so choosing one loads nothing, but works out each of these with the
 * same rules, many of them the static helpers here.
 *
 * <p>{@link #build} is slow and runs off the render thread; {@link #show} and {@link #dress} put
 * the result on a {@link ShownCharacter}.
 *
 * @author Ches Burks
 */
@Slf4j
public final class CharacterBuilds {
    /** The most a color's channel holds, see {@link Color}. */
    private static final float COLOR_MAX = 255;

    /**
     * A decal ready to show.
     *
     * @param art Its art.
     * @param restToBox From the rest pose into the decal's box; see {@link
     *     CharacterDecals#restToBox}.
     * @param slotA The tint slot its first color takes, or -1.
     * @param slotB The tint slot its second color takes, or -1.
     * @param fallbackA Its first color while that slot is unset, packed.
     * @param fallbackB Its second color while that slot is unset, packed.
     * @param showing Whether each of the character's parts shows it.
     */
    public record ShownDecal(
            ImportedCharacter.@NonNull ImageData art,
            @NonNull Matrix4f restToBox,
            int slotA,
            int slotB,
            int fallbackA,
            int fallbackB,
            boolean @NonNull [] showing) {}

    /**
     * A character built from a design and its equipment.
     *
     * @param design The design.
     * @param plan Its plan.
     * @param look What it shows: the design with its equipment on top.
     * @param character The worn parts' meshes, merged, with base parts split along the regions'
     *     borders and the triangles their hidden regions hold taken out; parts left with none are
     *     dropped.
     * @param partDefinitions The part definition each of the character's parts comes from.
     * @param wornParts Every part worn, once each, in the order their meshes come, including any
     *     whose meshes were all hidden.
     * @param regions Each part's mask region per vertex; see {@link PartRegions}. None of the
     *     vertices left is in a hidden region.
     * @param levels Its reduced levels of detail, finest first; see {@link CharacterLevels}.
     * @param channels For each part, the palette channel each tint mask channel takes.
     * @param fallbacks For each part, each tint mask channel's color while its channel is unset.
     * @param hiddenRegions The body's regions the worn parts cover, one bit each.
     * @param slotStandoffs How far the body part in each slot stands out, which the layers were
     *     pushed out by; see {@link WearRules#slotStandoffs}.
     * @param proportions The proportions its sliders give.
     * @param tints The tint slots' colors; see {@link #tints}.
     * @param colors The palette channels' colors, the design's over the worn parts' own, for
     *     effects.
     * @param fx The effects it wears: the parts', the design's and the items'.
     * @param decal Its decal, or null for none.
     * @param held Its held items' meshes on their sockets.
     * @param images The character's images decoded, by index, so showing it only loads them.
     * @param share Shares the meshes, textures and materials loaded for it between every character
     *     shown from it, so a crowd in one outfit loads them once.
     */
    public record Built(
            @NonNull Design design,
            @NonNull BodyPlan plan,
            LookStack.@NonNull Shown look,
            @NonNull ImportedCharacter character,
            @NonNull List<Part> partDefinitions,
            @NonNull Set<Part> wornParts,
            @NonNull List<int[]> regions,
            CharacterLevels.@NonNull Levels levels,
            @NonNull List<int[]> channels,
            @NonNull List<int[]> fallbacks,
            long hiddenRegions,
            @NonNull Map<String, Float> slotStandoffs,
            @NonNull Proportions proportions,
            float @NonNull [] tints,
            @NonNull Map<String, Color> colors,
            @NonNull List<FxUse> fx,
            ShownDecal decal,
            @NonNull List<ShownCharacter.HeldMesh> held,
            @NonNull List<ShownCharacter.DecodedImage> images,
            @NonNull SharedParts share) {
        /**
         * The parts to show: all of them, since only worn parts are built.
         *
         * @return The indices of the character's parts.
         */
        public List<Integer> shown() {
            List<Integer> all = new ArrayList<>(character.parts().size());
            for (int p = 0; p < character.parts().size(); ++p) {
                all.add(p);
            }
            return all;
        }

        /**
         * The part definitions worn.
         *
         * @return Each worn part once, in the order their meshes come, including any whose meshes
         *     were all hidden.
         */
        public Set<Part> worn() {
            return wornParts;
        }

        /**
         * The extension chains the worn parts are on, like a cape or a tail.
         *
         * @return The chains' names.
         */
        public Set<String> chains() {
            return chainsOf(wornParts);
        }
    }

    /**
     * Build a character from a design and what it has equipped. Safe to run off the render thread
     * if the registry isn't reloaded meanwhile.
     *
     * @param design The design.
     * @param equipment What it has equipped.
     * @param registry The loaded definitions.
     * @param files Files read before, added to; it must be safe to use from the calling thread.
     * @param heldItems Reads held items' files.
     * @return The built character.
     * @throws IllegalArgumentException If its plan isn't loaded or none of its parts load.
     */
    public static Built build(
            @NonNull Design design,
            @NonNull Equipment equipment,
            @NonNull CharacterRegistry registry,
            @NonNull Map<Path, ImportedCharacter> files,
            @NonNull HeldItems heldItems) {
        LookStack.Shown look = LookStack.resolve(design, equipment, registry);
        BodyPlan plan = registry.get(BodyPlan.class, design.plan());
        List<Part> worn = new ArrayList<>();
        Map<Id, String> forms = new HashMap<>();
        look.worn()
                .forEach(
                        (place, partId) -> {
                            Part part = registry.get(Part.class, partId);
                            if (part != null
                                    && PartAssembler.meshFor(part, design.variant()) != null) {
                                worn.add(part);
                                String form = look.forms().get(place);
                                if (form != null) {
                                    forms.put(partId, form);
                                }
                            }
                        });
        Map<String, Float> standoffs = WearRules.slotStandoffs(plan, worn);
        PartAssembler.Assembled assembled =
                PartAssembler.assembleWorn(
                        worn, plan, design.variant(), registry, files, forms, standoffs);
        if (assembled == null) {
            throw new IllegalArgumentException("None of " + design.id() + "'s parts loaded");
        }
        PartRegions regions = regionsOf(assembled, registry, plan);
        List<Part> allDefinitions =
                assembled.partIds().stream().map(id -> registry.get(Part.class, id)).toList();
        List<Integer> all = new ArrayList<>();
        for (int p = 0; p < regions.character().parts().size(); ++p) {
            all.add(p);
        }
        long hidden = regions.hidden(all);
        // A game's worn parts don't change, so what they hide is taken out for good rather than
        // hidden in the shader: it is never fetched, skinned or set up, and a body part left with
        // nothing isn't registered at all
        PartRegions.Trimmed trimmed = regions.withoutHidden(hidden);
        ImportedCharacter character = trimmed.character();
        List<Part> definitions = trimmed.kept().stream().map(allDefinitions::get).toList();
        List<int[]> channels = trimmed.kept().stream().map(assembled.channels()::get).toList();
        List<int[]> fallbacks = trimmed.kept().stream().map(assembled.fallbacks()::get).toList();

        Skeleton skeleton = character.skeleton();
        List<Slider> sliders = sliders(plan, registry);
        Proportions proportions;
        try {
            proportions =
                    proportions(
                            skeleton,
                            plan,
                            sliders,
                            sliderValues(plan, design, sliders),
                            new LinkedHashSet<>(allDefinitions));
        } catch (IllegalArgumentException e) {
            log.warn("The sliders don't fit {}: {}", design.id(), e.getMessage());
            proportions =
                    Proportions.neutral(skeleton)
                            .withChains(plan, Proportions.chainLengths(plan, allDefinitions));
        }

        Map<String, Integer> codes = colorCodes(design, registry);
        // Every worn part's colors and effects, including those of parts hidden whole
        Map<String, Integer> withParts = new HashMap<>(partColors(allDefinitions));
        withParts.putAll(codes);
        Map<String, Color> colors = new LinkedHashMap<>();
        for (String channel : plan.allChannels()) {
            Integer code = withParts.get(channel);
            if (code != null) {
                colors.put(channel, ColorCode.toColor(code));
            }
        }
        List<FxUse> fx = new ArrayList<>();
        new LinkedHashSet<>(allDefinitions).forEach(part -> fx.addAll(part.fx()));
        fx.addAll(look.fx());
        fx.addAll(look.itemFx());

        List<Part> wornNow = new ArrayList<>(new LinkedHashSet<>(allDefinitions));
        float[] tints = tints(plan.allChannels(), codes::get);
        List<ShownCharacter.DecodedImage> images = ShownCharacter.decodeImages(character);
        return new Built(
                design,
                plan,
                look,
                character,
                definitions,
                Collections.unmodifiableSet(new LinkedHashSet<>(allDefinitions)),
                trimmed.regions(),
                levels(
                        design,
                        character,
                        trimmed.regions(),
                        new CharacterLevels.Look(
                                character.materials(), images, channels, fallbacks, tints)),
                channels,
                fallbacks,
                hidden,
                standoffs,
                proportions,
                tints,
                colors,
                fx,
                decal(plan, look.decal(), registry, skeleton, definitions),
                heldItems.meshes(look.held(), wornNow, plan, skeleton, registry),
                images,
                new SharedParts());
    }

    /**
     * Make a built character's reduced levels of detail, logging how long they took.
     *
     * @param design The design, for the log.
     * @param character The character as built.
     * @param regions Its parts' regions.
     * @param look What its parts look like.
     * @return The levels.
     */
    private static CharacterLevels.Levels levels(
            Design design,
            ImportedCharacter character,
            List<int[]> regions,
            CharacterLevels.Look look) {
        final long start = System.nanoTime();
        CharacterLevels.Levels levels = CharacterLevels.make(character, regions, look);
        log.debug(
                "Made {}'s levels of detail in {} ms",
                design.id(),
                (System.nanoTime() - start) / 1_000_000);
        return levels;
    }

    /**
     * Put a built character in the world, dressed (see {@link #dress}).
     *
     * @param built The built character.
     * @param plugin The plugin whose graphics context owns it.
     * @param position Where its root stands.
     * @param facing Which way it faces; characters face +Z.
     * @return The shown character, which the caller closes.
     */
    public static ShownCharacter show(
            @NonNull Built built,
            @NonNull String plugin,
            @NonNull Vector3d position,
            @NonNull Quaternionf facing) {
        ShownCharacter shown =
                new ShownCharacter(
                        plugin,
                        built.character(),
                        built.regions(),
                        built.channels(),
                        built.fallbacks(),
                        built.images(),
                        built.share(),
                        built.levels(),
                        position,
                        facing,
                        built.shown());
        dress(shown, built);
        return shown;
    }

    /**
     * Give a shown character a built character's hidden regions, proportions, tints, decal, held
     * items, and springs and wings for its chains. Effects need the particle system and are put on
     * by whoever has it, from {@link Built#fx} and {@link Built#colors}.
     *
     * @param shown The shown character, made from the built character's meshes.
     * @param built The built character.
     */
    public static void dress(@NonNull ShownCharacter shown, @NonNull Built built) {
        shown.setHiddenRegions(built.hiddenRegions());
        shown.setProportions(built.proportions());
        shown.setTints(built.tints());
        applyDecal(shown, built.decal());
        shown.setHeld(built.held());
        Set<String> chains = built.chains();
        SpringChains springs = new SpringChains(shown.getSkeleton(), built.plan(), chains);
        shown.setSprings(springs.isEmpty() ? null : springs);
        shown.setWings(wings(shown.getSkeleton(), built.plan(), chains, null, built.worn()));
    }

    /**
     * The parts that mostly follow a slot's bones or the bones below them: for the head, the head
     * itself and what is worn on it, like hair, a hat or a helmet, whether skinned or on a socket.
     * For a first-person player, whose camera is inside their head.
     *
     * @param built The character.
     * @param slot The slot, like "head".
     * @return The parts' indices, in order; none if the plan has no such slot.
     */
    public static List<Integer> partsOnSlot(@NonNull Built built, @NonNull String slot) {
        BodyPlan.Slot found = built.plan().slot(slot);
        if (found == null) {
            return List.of();
        }
        List<Rig.Bone> bones = built.character().rig().bones();
        Set<String> names = new LinkedHashSet<>(found.bones());
        boolean[] onSlot = new boolean[bones.size()];
        // Each bone is listed after its parent, so one pass takes in every bone below the slot's
        for (int b = 0; b < bones.size(); ++b) {
            Rig.Bone bone = bones.get(b);
            if (names.contains(bone.name())
                    || (bone.parent() != null && names.contains(bone.parent()))) {
                names.add(bone.name());
                onSlot[b] = true;
            }
        }
        List<Integer> parts = new ArrayList<>();
        List<ImportedCharacter.Part> meshes = built.character().parts();
        for (int p = 0; p < meshes.size(); ++p) {
            if (mostlyOn(meshes.get(p), onSlot)) {
                parts.add(p);
            }
        }
        return parts;
    }

    /**
     * How high some bones stand at rest, on average, above the character's root, like its eyes.
     *
     * @param skeleton The skeleton.
     * @param bones The bones' names; those the skeleton lacks are skipped.
     * @return The height, or NaN if it has none of them.
     */
    public static float restHeight(@NonNull Skeleton skeleton, @NonNull String... bones) {
        Matrix4f bind = new Matrix4f();
        float sum = 0;
        int found = 0;
        for (String name : bones) {
            int bone = skeleton.index(name);
            if (bone >= 0) {
                // The inverse bind matrix takes the root's space to the bone's; inverted, its
                // translation is where the bone is
                sum += skeleton.inverseBind(bone, bind).invert().m31();
                ++found;
            }
        }
        return found == 0 ? Float.NaN : sum / found;
    }

    /**
     * Whether more than half of a mesh's skin weight is on some bones.
     *
     * @param mesh The mesh.
     * @param bones Which bones, by index.
     * @return True if so.
     */
    private static boolean mostlyOn(ImportedCharacter.Part mesh, boolean[] bones) {
        double on = 0;
        double all = 0;
        int[] joints = mesh.joints();
        float[] weights = mesh.weights();
        for (int i = 0; i < weights.length; ++i) {
            all += weights[i];
            if (joints[i] >= 0 && joints[i] < bones.length && bones[joints[i]]) {
                on += weights[i];
            }
        }
        return all > 0 && on > all / 2;
    }

    /**
     * Work out the mask regions of an assembled character: body parts are the base, layers not on
     * chains are worn over it, stacking by the highest layer each fills.
     *
     * @param assembled The assembled character.
     * @param registry The loaded definitions.
     * @param plan Its plan.
     * @return The regions.
     */
    public static PartRegions regionsOf(
            PartAssembler.@NonNull Assembled assembled,
            @NonNull CharacterRegistry registry,
            @NonNull BodyPlan plan) {
        ImportedCharacter character = assembled.character();
        boolean[] base = new boolean[character.parts().size()];
        boolean[] wearable = new boolean[character.parts().size()];
        // Where each layer part stacks: the highest of the layers it fills, so an outfit
        // filling a shirt and pants layer goes under a jacket
        int[] order = new int[character.parts().size()];
        // A body part's triangles on slots it leaves unclothed are never hidden: clothing leaves
        // them off, and in the editor the candidates covering them are whole
        boolean[][] uncovered = new boolean[base.length][];
        for (int p = 0; p < base.length; ++p) {
            Part part = registry.get(Part.class, assembled.partIds().get(p));
            base[p] = part.kind() == Part.PartKind.BODY;
            // A layer on a chain, like a cape, swings away from the body, so it hides none; a body
            // part covering slots, like a knee boot, is worn over the ones it covers
            wearable[p] = part.covering() && part.extension() == null;
            order[p] = part.coveringOrder(plan);
            if (base[p] && !part.unclothed().isEmpty()) {
                uncovered[p] =
                        UnclothedSlots.bareTriangles(
                                character.parts().get(p),
                                UnclothedSlots.bones(character.rig(), plan, part.unclothed()));
            }
        }
        return PartRegions.of(character, base, wearable, order, uncovered);
    }

    /**
     * A plan's sliders.
     *
     * @param plan The plan.
     * @param registry The loaded definitions.
     * @return The sliders it matches, none if it lists none.
     */
    public static List<Slider> sliders(
            @NonNull BodyPlan plan, @NonNull CharacterRegistry registry) {
        return plan.sliders() == null
                ? List.of()
                : plan.matchingSliders(registry.all(Slider.class));
    }

    /**
     * A design's slider values over where its variant starts them, or 0.
     *
     * @param plan The plan.
     * @param design The design.
     * @param sliders The plan's sliders.
     * @return The values by slider ID, one or three each.
     */
    public static Map<Id, float[]> sliderValues(
            @NonNull BodyPlan plan, @NonNull Design design, @NonNull List<Slider> sliders) {
        BodyPlan.Variant variant = plan.variant(design.variant());
        Map<Id, float[]> values = new LinkedHashMap<>();
        for (Slider slider : sliders) {
            float[] value = new float[slider.vector() ? 3 : 1];
            BodyPlan.SliderSetting setting =
                    variant == null || variant.sliders() == null
                            ? null
                            : variant.sliders().get(slider.id().toString());
            Arrays.fill(value, setting == null ? 0 : setting.initial());
            List<Float> own = design.sliders().get(slider.id().toString());
            if (own != null && own.size() == value.length) {
                // Within the widest range the variant allows, the NPCs': a design that skipped
                // validation would otherwise scale bones on past it, as far as it likes
                Range range =
                        variant == null
                                ? slider.range(Slider.CONTEXT_NPC)
                                : variant.range(slider, Slider.CONTEXT_NPC);
                for (int i = 0; i < value.length; ++i) {
                    float wanted = own.get(i);
                    if (!Float.isNaN(wanted)) {
                        value[i] = Math.clamp(wanted, range.min(), range.max());
                    }
                }
            }
            values.put(slider.id(), value);
        }
        return values;
    }

    /**
     * The proportions sliders give, with extension chains as long as the parts worn on them.
     *
     * @param skeleton The skeleton.
     * @param plan The plan.
     * @param sliders The sliders.
     * @param values Their values by ID.
     * @param worn The parts worn.
     * @return The proportions.
     * @throws IllegalArgumentException If the sliders don't fit the skeleton.
     */
    public static Proportions proportions(
            @NonNull Skeleton skeleton,
            @NonNull BodyPlan plan,
            @NonNull List<Slider> sliders,
            @NonNull Map<Id, float[]> values,
            @NonNull Collection<Part> worn) {
        return Proportions.fromSliders(skeleton, plan, sliders, values, 1)
                .withChains(plan, Proportions.chainLengths(plan, worn));
    }

    /**
     * A design's colors as codes: its palette's, with its own over them.
     *
     * @param design The design.
     * @param registry The loaded definitions, which find its palette.
     * @return The color codes, by palette channel.
     */
    public static Map<String, Integer> colorCodes(
            @NonNull Design design, @NonNull CharacterRegistry registry) {
        Map<String, Integer> codes = new HashMap<>();
        Palette palette =
                design.palette() == null ? null : registry.get(Palette.class, design.palette());
        if (palette != null) {
            palette.colors()
                    .forEach((channel, color) -> codes.put(channel, ColorCode.encode(color)));
        }
        design.colors().forEach((channel, color) -> codes.put(channel, ColorCode.encode(color)));
        return codes;
    }

    /**
     * The colors worn parts give palette channels a design may leave uncolored: for each channel,
     * the first default of a material slot whose tint mask channel takes it.
     *
     * @param worn The parts worn.
     * @return The color codes, by palette channel.
     */
    public static Map<String, Integer> partColors(@NonNull Collection<Part> worn) {
        Map<String, Integer> found = new HashMap<>();
        for (Part part : worn) {
            if (part == null) {
                continue;
            }
            for (Part.MaterialSlot slot : part.materialSlots()) {
                slot.channels()
                        .forEach(
                                (mask, channel) -> {
                                    Color color = slot.defaults().get(mask);
                                    if (color != null) {
                                        found.putIfAbsent(channel, ColorCode.encode(color));
                                    }
                                });
            }
        }
        return found;
    }

    /**
     * The tint slots' colors: one per palette channel, up to {@link Skins#TINT_SLOTS}, unset where
     * there is no color so each part shows its own default.
     *
     * @param channels The plan's palette channels, in order.
     * @param code Each channel's color code, or null for none.
     * @return Three floats per slot.
     */
    public static float[] tints(
            @NonNull List<String> channels, @NonNull Function<String, Integer> code) {
        float[] tints = new float[3 * Math.min(channels.size(), Skins.TINT_SLOTS)];
        Arrays.fill(tints, 1);
        float[] rgb = new float[3];
        for (int c = 0; c < tints.length / 3; ++c) {
            Integer color = code.apply(channels.get(c));
            if (color != null) {
                ColorCode.decode(color, rgb);
                System.arraycopy(rgb, 0, tints, 3 * c, 3);
            } else {
                tints[3 * c] = Skins.UNSET;
            }
        }
        return tints;
    }

    /**
     * Get a decal ready to show: its art, its box on the plan's place, the tint slots its colors
     * take and its defaults, and the parts that show it.
     *
     * @param plan The plan.
     * @param use The decal worn, or null.
     * @param registry The loaded definitions, which find its art.
     * @param skeleton The character's skeleton.
     * @param parts The part definition each of the character's parts comes from.
     * @return The decal, or null for none or for art that can't be found.
     */
    public static ShownDecal decal(
            @NonNull BodyPlan plan,
            DecalUse use,
            @NonNull CharacterRegistry registry,
            @NonNull Skeleton skeleton,
            @NonNull List<Part> parts) {
        if (use == null) {
            return null;
        }
        Decal art = registry.get(Decal.class, use.decal());
        BodyPlan.DecalPlace place = plan.decalPlace(use.place());
        byte[] bytes = null;
        if (art != null) {
            try {
                bytes = registry.readAsset(art.id().namespace(), art.image());
            } catch (IOException e) {
                log.warn("Couldn't read the decal {}: {}", art.image(), e.getMessage());
            }
        }
        Matrix4f box = place == null ? null : CharacterDecals.restToBox(skeleton, place);
        if (bytes == null || box == null) {
            log.debug("No decal art for {} on {}", use.decal(), use.place());
            return null;
        }
        List<String> all = plan.allChannels();
        int[] slots = new int[2];
        int[] fallbacks = new int[2];
        List<String> masks = List.of(Decal.FIRST, Decal.SECOND);
        for (int c = 0; c < masks.size(); ++c) {
            String channel = use.channels().get(masks.get(c));
            int slot = channel == null ? -1 : all.indexOf(channel);
            slots[c] = slot < Skins.TINT_SLOTS ? slot : -1;
            Color color = art.defaults().get(masks.get(c));
            fallbacks[c] =
                    color == null
                            ? SkinnedPart.WHITE
                            : SkinnedPart.pack(
                                    color.red() / COLOR_MAX,
                                    color.green() / COLOR_MAX,
                                    color.blue() / COLOR_MAX);
        }
        return new ShownDecal(
                new ImportedCharacter.ImageData(art.image(), "image/png", bytes),
                box,
                slots[0],
                slots[1],
                fallbacks[0],
                fallbacks[1],
                CharacterDecals.partsShowing(plan, place, parts));
    }

    /**
     * Show a decal on a character, or none.
     *
     * @param shown The shown character.
     * @param decal The decal, or null for none.
     */
    public static void applyDecal(@NonNull ShownCharacter shown, ShownDecal decal) {
        if (decal == null) {
            shown.setDecal(null, null, -1, -1, SkinnedPart.WHITE, SkinnedPart.WHITE);
            return;
        }
        shown.setDecal(
                decal.art(),
                decal.restToBox(),
                decal.slotA(),
                decal.slotB(),
                decal.fallbackA(),
                decal.fallbackB());
        shown.setDecalParts(decal.showing());
    }

    /**
     * The extension chains some parts are on.
     *
     * @param worn The parts.
     * @return The chains' names, sorted.
     */
    public static Set<String> chainsOf(@NonNull Collection<Part> worn) {
        Set<String> chains = new TreeSet<>();
        worn.stream()
                .filter(Objects::nonNull)
                .map(Part::extension)
                .filter(Objects::nonNull)
                .forEach(chains::add);
        return chains;
    }

    /**
     * The worn wings' motion, each wing part folding or sitting its own way where it says.
     *
     * @param skeleton The skeleton.
     * @param plan The plan.
     * @param chains The chains worn.
     * @param state What the wings do, or null to follow the character's motion.
     * @param worn The parts worn.
     * @return The motion, or null if no wings are worn.
     */
    public static WingMotion wings(
            @NonNull Skeleton skeleton,
            @NonNull BodyPlan plan,
            @NonNull Collection<String> chains,
            WingMotion.State state,
            @NonNull Collection<Part> worn) {
        Map<String, BodyPlan.WingPoses> own = new HashMap<>();
        worn.stream()
                .filter(part -> part != null && part.extension() != null && part.wing() != null)
                .forEach(part -> own.put(part.extension(), part.wing()));
        WingMotion wings =
                new WingMotion(
                        skeleton, plan, chains, state == null ? WingMotion.State.FOLD : state, own);
        if (state == null) {
            wings.setAutomatic();
        }
        return wings.isEmpty() ? null : wings;
    }

    /** Static methods only. */
    private CharacterBuilds() {}
}
