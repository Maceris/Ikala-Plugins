package com.ikalagaming.characters.view;

import com.ikalagaming.characters.TestContent;
import com.ikalagaming.characters.anim.Animator;
import com.ikalagaming.characters.anim.CharacterAnimations;
import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.definition.BodyPlan;
import com.ikalagaming.characters.definition.Design;
import com.ikalagaming.characters.definition.Part;
import com.ikalagaming.characters.design.Equipment;
import com.ikalagaming.characters.gltf.ImportedCharacter;
import com.ikalagaming.characters.pose.Pose;
import com.ikalagaming.characters.pose.Skeleton;
import com.ikalagaming.characters.registry.CharacterRegistry;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Characters built for a game wear what the editor shows: only the worn parts, with layers pushed
 * out over bulky body parts as the editor pushes them. Built from the test content.
 *
 * @author Ches Burks
 */
class TestCharacterBuilds {
    /** Floats per vertex. */
    private static final int STRIDE = 14;

    /** A bulky body part with standoffs. */
    private static final Id GOLEM_ARM = Id.parse("test:part/body/golem_arm_l");

    /** A layer with form targets. */
    private static final Id SHIRT = Id.parse("test:part/shirt/shirt");

    /** A body part in the hand slot whose cuff covers the forearm. */
    private static final Id GAUNTLET = Id.parse("test:part/hand/gauntlet_l");

    /** Where the test content is written. */
    @TempDir static Path folder;

    /** The built-in definitions and the test content's. */
    private static CharacterRegistry registry;

    /**
     * Write and load the test content.
     *
     * @throws IOException If it can't be written or read.
     */
    @BeforeAll
    static void load() throws IOException {
        registry = TestContent.load(folder);
    }

    /**
     * The male mannequin with a golem arm and a shirt over it.
     *
     * @return The design.
     */
    private static Design golemInShirt() {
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

    /** The head's parts are the head's meshes, and no other body part's. */
    @Test
    void testPartsOnSlot() throws IOException {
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
     * forearm, takes the forearm's skin inside it out of the build, keeping the rest.
     */
    @Test
    void testGauntletReplacesTheHand() throws IOException {
        Design mannequin = registry.get(Design.class, Id.parse("test:design/mannequin_male"));
        Id gauntlet = GAUNTLET;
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
        Assertions.assertNotEquals(0, built.hiddenRegions(), "The cuff hides the forearm under it");
        // The left forearm keeps the part near the elbow, which the cuff doesn't reach, and loses
        // what is inside the cuff; none of what it keeps is in a hidden region
        Id forearm = Id.parse("test:part/mannequin/lowerarm.l");
        CharacterBuilds.Built bare =
                CharacterBuilds.build(
                        mannequin, Equipment.NONE, registry, new HashMap<>(), new HeldItems());
        int kept = triangles(built, forearm);
        Assertions.assertTrue(kept > 0, "The cuff hides all of the forearm");
        Assertions.assertTrue(
                kept < triangles(bare, forearm), "The cuff hides none of the forearm");
        assertNothingHidden(built);
    }

    /**
     * How many triangles a part definition's meshes have in a built character.
     *
     * @param built The built character.
     * @param part The part definition.
     * @return The count.
     */
    private static int triangles(CharacterBuilds.Built built, Id part) {
        int count = 0;
        for (int p : meshesOf(built, part)) {
            count += built.character().parts().get(p).indices().length / 3;
        }
        return count;
    }

    /**
     * Check a built character has none of the triangles its worn parts hide, and no empty parts.
     *
     * @param built The built character.
     */
    private static void assertNothingHidden(CharacterBuilds.Built built) {
        long hidden = built.hiddenRegions();
        for (int p = 0; p < built.character().parts().size(); ++p) {
            ImportedCharacter.Part part = built.character().parts().get(p);
            Assertions.assertTrue(part.indices().length > 0, part.name() + " is empty");
            int[] regions = built.regions().get(p);
            if (regions == null) {
                continue;
            }
            for (int region : regions) {
                Assertions.assertFalse(
                        PartRegions.isHidden(region, hidden),
                        part.name() + " keeps a vertex in hidden region " + region);
            }
        }
        Assertions.assertEquals(built.character().parts().size(), built.partDefinitions().size());
        Assertions.assertEquals(built.character().parts().size(), built.regions().size());
        Assertions.assertEquals(built.character().parts().size(), built.channels().size());
        Assertions.assertEquals(built.character().parts().size(), built.fallbacks().size());
    }

    /** Only the worn parts are built, all shown, with the covered body hidden. */
    @Test
    void testOnlyWornParts() throws IOException {
        Design design = golemInShirt();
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
        assertNothingHidden(built);
        Assertions.assertTrue(
                built.slotStandoffs().keySet().stream().anyMatch(key -> key.startsWith("upper")),
                built.slotStandoffs().toString());
    }

    /**
     * Each reduced level has every part, none with more triangles than the finer level's, a part
     * too small to reduce kept as it is, and regions for every vertex where the build has them.
     */
    @Test
    void testLevels() throws IOException {
        CharacterBuilds.Built built =
                CharacterBuilds.build(
                        golemInShirt(), Equipment.NONE, registry, new HashMap<>(), new HeldItems());
        Assertions.assertEquals(CharacterLevels.SHARES.length, built.levels().reduced().size());
        List<ImportedCharacter.Part> full = built.character().parts();
        List<ImportedCharacter.Part> finer = full;
        for (CharacterLevels.Level level : built.levels().reduced()) {
            Assertions.assertEquals(finer.size(), level.parts().size());
            for (int p = 0; p < finer.size(); ++p) {
                ImportedCharacter.Part part = level.parts().get(p);
                Assertions.assertTrue(part.indices().length <= finer.get(p).indices().length);
                if (full.get(p).indices().length / 3 < CharacterLevels.MIN_TRIANGLES) {
                    Assertions.assertSame(full.get(p), part);
                }
                int[] regions = level.regions().get(p);
                if (regions != null) {
                    Assertions.assertEquals(part.vertices().length / 14, regions.length);
                }
            }
            finer = level.parts();
        }
        // The far level: one mesh, each part's vertices at the middle of its palette texel
        CharacterLevels.Far far = built.levels().far();
        Assertions.assertNotNull(far);
        Assertions.assertEquals(full.size(), far.colors().width());
        Assertions.assertEquals(full.size(), far.looks().width());
        Assertions.assertEquals(1, far.colors().height());
        float[] vertices = far.mesh().vertices();
        java.util.Set<Float> palette = new java.util.HashSet<>();
        for (int v = 0; v < vertices.length; v += 14) {
            palette.add(vertices[v + 12]);
            Assertions.assertEquals(0.5f, vertices[v + 13]);
        }
        Assertions.assertTrue(palette.size() <= full.size());
        for (float u : palette) {
            float texel = u * full.size() - 0.5f;
            Assertions.assertEquals(Math.round(texel), texel, 1e-4);
        }
        Assertions.assertEquals(2, built.levels().count() - 1);
    }

    /**
     * Only the materials the built meshes use are merged, and only the images those materials use,
     * each decoded already for showing.
     */
    @Test
    void testOnlyUsedMaterialsAndImages() throws IOException {
        CharacterBuilds.Built built =
                CharacterBuilds.build(
                        golemInShirt(), Equipment.NONE, registry, new HashMap<>(), new HeldItems());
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
        Design design = golemInShirt();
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
        Design design = golemInShirt();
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
