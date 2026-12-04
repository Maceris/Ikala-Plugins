package com.ikalagaming.characters.view;

import com.ikalagaming.characters.anim.Animator;
import com.ikalagaming.characters.anim.CharacterAnimations;
import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.data.Problem;
import com.ikalagaming.characters.definition.BodyPlan;
import com.ikalagaming.characters.definition.Design;
import com.ikalagaming.characters.definition.Part;
import com.ikalagaming.characters.definition.Rig;
import com.ikalagaming.characters.design.Equipment;
import com.ikalagaming.characters.gltf.ImportedCharacter;
import com.ikalagaming.characters.pose.Pose;
import com.ikalagaming.characters.pose.Skeleton;
import com.ikalagaming.characters.registry.BuiltInContent;
import com.ikalagaming.characters.registry.CharacterLoader;
import com.ikalagaming.characters.registry.CharacterRegistry;
import com.ikalagaming.characters.registry.ContentSource;

import org.joml.Quaternionf;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Characters built for a game wear what the editor shows: only the worn parts, with layers pushed
 * out over bulky body parts as the editor pushes them. Skipped when the asset editor's test content
 * isn't there.
 *
 * @author Ches Burks
 */
class TestCharacterBuilds {
    /** The test art's folder, relative to the plugin's folder. */
    private static final Path TEST_CONTENT =
            Path.of("../../Ikala-Asset-Editor/test_content/characters");

    /** The generated parts' folder, relative to the plugin's folder. */
    private static final Path GEN_CONTENT =
            Path.of("../../Ikala-Asset-Editor/test_content/characters_gen");

    /** Floats per vertex. */
    private static final int STRIDE = 14;

    /** A bulky body part with standoffs. */
    private static final Id GOLEM_ARM = Id.parse("gen:part/body/golem_arm_l");

    /** A layer with form targets. */
    private static final Id SHIRT = Id.parse("gen:part/shirt/linen_shirt");

    /**
     * Load the built-in definitions, the test art's and the generated parts.
     *
     * @return The registry.
     * @throws IOException If the built-in definitions can't be read.
     */
    private static CharacterRegistry load() throws IOException {
        Assumptions.assumeTrue(Files.isDirectory(TEST_CONTENT), "No test art");
        Assumptions.assumeTrue(
                Files.exists(GEN_CONTENT.resolve("part/golem_arm_l.json")), "No generated parts");
        CharacterLoader.Result result =
                BuiltInContent.loadWith(
                        List.of(
                                new ContentSource("test", TEST_CONTENT, "test"),
                                new ContentSource("gen", GEN_CONTENT, "gen")));
        String errors =
                result.problems().stream()
                        .filter(p -> p.severity() == Problem.Severity.ERROR)
                        .map(Problem::toString)
                        .collect(Collectors.joining("\n"));
        Assertions.assertEquals("", errors);
        return result.registry();
    }

    /**
     * The male mannequin with a golem arm and a linen shirt over it.
     *
     * @param registry The loaded definitions.
     * @return The design.
     */
    private static Design golemInShirt(CharacterRegistry registry) {
        Design mannequin = registry.get(Design.class, Id.parse("test:design/mannequin_male"));
        Map<String, Id> parts = new LinkedHashMap<>(mannequin.parts());
        parts.remove("lowerArm.L");
        parts.remove("hand.L");
        parts.put("upperArm.L", GOLEM_ARM);
        return new Design(
                Id.parse("test:design/golem_in_shirt"),
                mannequin.plan(),
                mannequin.variant(),
                null,
                Map.of(),
                parts,
                Map.of("shirt", SHIRT),
                null,
                Map.of(),
                List.of(),
                null,
                Map.of());
    }

    /**
     * A vertex's position, exactly, as a key.
     *
     * @param vertices The vertices.
     * @param start Where the vertex starts.
     * @return The position's bits.
     */
    private static List<Integer> position(float[] vertices, int start) {
        return List.of(
                Float.floatToIntBits(vertices[start]),
                Float.floatToIntBits(vertices[start + 1]),
                Float.floatToIntBits(vertices[start + 2]));
    }

    /**
     * The indices of a part definition's meshes among a built character's parts.
     *
     * @param built The built character.
     * @param part The part definition.
     * @return The indices.
     */
    private static List<Integer> meshesOf(CharacterBuilds.Built built, Id part) {
        List<Integer> found = new ArrayList<>();
        for (int p = 0; p < built.partDefinitions().size(); ++p) {
            if (built.partDefinitions().get(p).id().equals(part)) {
                found.add(p);
            }
        }
        return found;
    }

    /**
     * The biped rig's rest skeleton is the male mannequin's, which parts and clips from other rigs
     * are moved onto; after the mannequin is rebuilt, writeRigRest copies its rest again.
     */
    @Test
    void testRigRestIsTheMannequins() throws IOException {
        CharacterRegistry registry = load();
        Rig rig = registry.get(Rig.class, Id.parse("ikala:rig/biped"));
        Assertions.assertTrue(rig.hasRest());
        Map<String, Skeleton.Rest> mannequin =
                CharacterFiles.read(TEST_CONTENT.resolve("mannequin/male.glb"), registry).rest();
        rig.rest()
                .forEach(
                        (bone, rest) -> {
                            Skeleton.Rest file = mannequin.get(bone);
                            Assertions.assertNotNull(file, bone);
                            float moved = rest.translation().distance(file.translation());
                            Assertions.assertTrue(
                                    moved < 1e-5f, bone + " moved: rerun writeRigRest");
                            float turn =
                                    new Quaternionf(rest.rotation())
                                            .dot(new Quaternionf(file.rotation()));
                            Assertions.assertTrue(
                                    Math.abs(Math.abs(turn) - 1) < 1e-5f,
                                    bone + " turned: rerun writeRigRest");
                        });
    }

    /** The head's parts are the head's meshes, and no other body part's. */
    @Test
    void testPartsOnSlot() throws IOException {
        CharacterRegistry registry = load();
        Design design = registry.get(Design.class, Id.parse("test:design/mannequin_male"));
        CharacterBuilds.Built built =
                CharacterBuilds.build(
                        design, Equipment.NONE, registry, new HashMap<>(), new HeldItems());
        List<Integer> head = CharacterBuilds.partsOnSlot(built, "head");
        Assertions.assertFalse(head.isEmpty());
        Assertions.assertEquals(meshesOf(built, Id.parse("test:part/mannequin/head")), head);
        Assertions.assertEquals(List.of(), CharacterBuilds.partsOnSlot(built, "no such slot"));
        // The reference body's eyes are near the top of its 2 m
        Skeleton skeleton = new Skeleton(built.character().rig(), built.character().rest());
        Assertions.assertEquals(1.87, CharacterBuilds.restHeight(skeleton, "eye.L", "eye.R"), 0.05);
        Assertions.assertTrue(Float.isNaN(CharacterBuilds.restHeight(skeleton, "no such bone")));
    }

    /**
     * A gauntlet in a design's hand slot replaces the mannequin's hand, and its cuff, covering the
     * forearm, hides the forearm's skin inside it.
     */
    @Test
    void testGauntletReplacesTheHand() throws IOException {
        CharacterRegistry registry = load();
        Design mannequin = registry.get(Design.class, Id.parse("test:design/mannequin_male"));
        Id gauntlet = Id.parse("gen:part/hand/steel_gauntlet_l");
        Assumptions.assumeTrue(registry.get(Part.class, gauntlet) != null, "No gauntlet part");
        Map<String, Id> parts = new LinkedHashMap<>(mannequin.parts());
        parts.put("hand.L", gauntlet);
        Design gloved =
                new Design(
                        Id.parse("test:design/gloved"),
                        mannequin.plan(),
                        mannequin.variant(),
                        null,
                        Map.of(),
                        parts,
                        Map.of(),
                        null,
                        Map.of(),
                        List.of(),
                        null,
                        Map.of());
        CharacterBuilds.Built built =
                CharacterBuilds.build(
                        gloved, Equipment.NONE, registry, new HashMap<>(), new HeldItems());
        Assertions.assertFalse(meshesOf(built, gauntlet).isEmpty());
        Assertions.assertTrue(meshesOf(built, Id.parse("test:part/mannequin/hand.l")).isEmpty());
        // Some of the left forearm's triangles are in a region the cuff hides
        long hidden = built.hiddenRegions();
        boolean forearmHidden = false;
        for (int p : meshesOf(built, Id.parse("test:part/mannequin/lowerarm.l"))) {
            for (int region : built.regions().get(p)) {
                if (region >= 0 && region < 64 && ((hidden >>> region) & 1) != 0) {
                    forearmHidden = true;
                }
            }
        }
        Assertions.assertTrue(forearmHidden, "The cuff hides the forearm under it");
    }

    /** Only the worn parts are built, all shown, with the covered body hidden. */
    @Test
    void testOnlyWornParts() throws IOException {
        CharacterRegistry registry = load();
        Design design = golemInShirt(registry);
        CharacterBuilds.Built built =
                CharacterBuilds.build(
                        design, Equipment.NONE, registry, new HashMap<>(), new HeldItems());
        Assertions.assertEquals(
                built.look().worn().values().stream().sorted().toList(),
                built.worn().stream().map(Part::id).sorted().toList());
        Assertions.assertEquals(built.character().parts().size(), built.shown().size());
        Assertions.assertFalse(meshesOf(built, GOLEM_ARM).isEmpty());
        Assertions.assertFalse(meshesOf(built, SHIRT).isEmpty());
        Assertions.assertNotEquals(0, built.hiddenRegions(), "The shirt covers the torso");
        Assertions.assertTrue(
                built.slotStandoffs().keySet().stream().anyMatch(key -> key.startsWith("upper")),
                built.slotStandoffs().toString());
    }

    /**
     * Only the materials the built meshes use are merged, and only the images those materials use,
     * each decoded already for showing.
     */
    @Test
    void testOnlyUsedMaterialsAndImages() throws IOException {
        CharacterRegistry registry = load();
        CharacterBuilds.Built built =
                CharacterBuilds.build(
                        golemInShirt(registry),
                        Equipment.NONE,
                        registry,
                        new HashMap<>(),
                        new HeldItems());
        ImportedCharacter character = built.character();
        Set<Integer> usedMaterials = new HashSet<>();
        for (ImportedCharacter.Part part : character.parts()) {
            if (part.material() >= 0) {
                usedMaterials.add(part.material());
            }
        }
        Assertions.assertEquals(character.materials().size(), usedMaterials.size());
        Set<Integer> usedImages = new HashSet<>();
        for (ImportedCharacter.MaterialData material : character.materials()) {
            for (int image :
                    new int[] {
                        material.image(),
                        material.tintMask(),
                        material.normalImage(),
                        material.ormImage(),
                        material.emissiveImage()
                    }) {
                if (image >= 0) {
                    Assertions.assertTrue(image < character.images().size());
                    usedImages.add(image);
                }
            }
        }
        Assertions.assertEquals(character.images().size(), usedImages.size());
        Assertions.assertEquals(character.images().size(), built.images().size());
    }

    /**
     * The shirt over the golem arm is pushed out as the editor pushes it: its plain mesh, built
     * with every part the editor offers, displaced by the shares of the worn slots' standoffs.
     */
    @Test
    void testShirtPushedAsTheEditorPushesIt() throws IOException {
        CharacterRegistry registry = load();
        Design design = golemInShirt(registry);
        Map<Path, ImportedCharacter> files = new HashMap<>();
        CharacterBuilds.Built built =
                CharacterBuilds.build(design, Equipment.NONE, registry, files, new HeldItems());
        BodyPlan plan = built.plan();

        List<Part> worn = new ArrayList<>(built.worn());
        PartAssembler.Assembled every =
                PartAssembler.assemble(worn, plan, design.variant(), registry, files, true);
        Assertions.assertNotNull(every);
        String form =
                PartAssembler.formShown(
                        registry.get(Part.class, SHIRT),
                        design.variant(),
                        built.look().forms().get("shirt"),
                        plan);
        List<Integer> plain = every.partsOf(SHIRT, form);
        Assertions.assertFalse(plain.isEmpty());
        Map<String, Float> amounts = PartForms.shares(plan, built.slotStandoffs());
        // Splitting along the regions' borders reorders and copies vertices, so every built
        // vertex is matched by position, exactly, since both ran the same arithmetic
        Set<List<Integer>> expected = new HashSet<>();
        boolean moved = false;
        for (int index : plain) {
            ImportedCharacter.Part before = every.character().parts().get(index);
            ImportedCharacter.Part after =
                    PartForms.displace(before, PartForms.forPart(before, amounts));
            moved |= after != before;
            float[] v = after.vertices();
            for (int i = 0; i < v.length; i += STRIDE) {
                expected.add(position(v, i));
            }
        }
        int checked = 0;
        for (int index : meshesOf(built, SHIRT)) {
            float[] v = built.character().parts().get(index).vertices();
            for (int i = 0; i < v.length; i += STRIDE) {
                Assertions.assertTrue(
                        expected.contains(position(v, i)),
                        "Vertex " + i / STRIDE + " isn't where the editor puts it");
                ++checked;
            }
        }
        Assertions.assertTrue(checked >= expected.size(), checked + " < " + expected.size());
        Assertions.assertTrue(moved, "The golem arm pushes the shirt's sleeve out");
    }

    /**
     * A built character animates as the editor's does: its plan's actions play on its skeleton, and
     * characters of one plan share its clips.
     */
    @Test
    void testBuiltCharacterAnimates() throws IOException {
        CharacterRegistry registry = load();
        Design design = golemInShirt(registry);
        CharacterBuilds.Built built =
                CharacterBuilds.build(
                        design, Equipment.NONE, registry, new HashMap<>(), new HeldItems());
        CharacterAnimations animations = new CharacterAnimations();
        Animator animator =
                animations
                        .animator(
                                registry,
                                built.plan(),
                                design.variant(),
                                built.look().styles(),
                                built.character().skeleton(),
                                Runnable::run)
                        .join();
        Assertions.assertNotNull(animator, "The mannequin's plan has actions");
        animator.update(0.1f, new Pose(built.character().skeleton()));
        Animator.Playing movement = animator.movement();
        Assertions.assertNotNull(movement);
        Assertions.assertNotNull(movement.clip(), "Idle has a clip");
        Assertions.assertSame(
                animations.library(registry, built.plan(), built.character().skeleton()),
                animations.library(registry, built.plan(), built.character().skeleton()));
    }
}
