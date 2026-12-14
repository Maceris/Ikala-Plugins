package com.ikalagaming.characters.design;

import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.data.Problem;
import com.ikalagaming.characters.definition.BodyPlan;
import com.ikalagaming.characters.definition.Design;
import com.ikalagaming.characters.definition.FxUse;
import com.ikalagaming.characters.definition.Part;
import com.ikalagaming.characters.definition.Slider;
import com.ikalagaming.characters.registry.CharacterLoader;
import com.ikalagaming.characters.registry.CharacterRegistry;
import com.ikalagaming.characters.registry.ContentSource;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Tests for {@link WearRules}, and the look and design checks that use them, on the test content's
 * rule parts.
 *
 * @author Ches Burks
 */
class TestWearRules {
    /** A long coat, which is cloth. */
    private static final Id COAT = Id.parse("ikala:part/biped/coat_long");

    /** A cape, which is cloth too. */
    private static final Id CAPE = Id.parse("ikala:part/biped/cape_cloth");

    /** A jetpack, a back detail. */
    private static final Id JETPACK = Id.parse("ikala:part/biped/jetpack");

    /** Wings, another back detail. */
    private static final Id WINGS = Id.parse("ikala:part/biped/wings");

    /** A full helm, covering the hair, the face socket and the face sliders. */
    private static final Id FULL_HELM = Id.parse("ikala:part/biped/full_helm");

    /** A visor, which needs the iron helmet. */
    private static final Id VISOR = Id.parse("ikala:part/biped/visor");

    /** The iron helmet. */
    private static final Id IRON_HELM = Id.parse("ikala:part/biped/helmet_iron");

    /** The test content's definitions. */
    private static CharacterRegistry registry;

    /** The test plan. */
    private static BodyPlan plan;

    /** Problems loading the test content. */
    private static List<Problem> loadProblems;

    /**
     * Load the test content.
     *
     * @throws URISyntaxException If the content can't be found.
     */
    @BeforeAll
    static void load() throws URISyntaxException {
        Path content = Path.of(TestWearRules.class.getResource("/content/ikala").toURI());
        CharacterLoader.Result result =
                CharacterLoader.load(List.of(new ContentSource("ikala", content, "test")));
        registry = result.registry();
        loadProblems = result.problems();
        plan = registry.get(BodyPlan.class, Id.parse("ikala:biped"));
    }

    /**
     * A part from the test content.
     *
     * @param id Its ID.
     * @return The part.
     */
    private static Part part(Id id) {
        Part found = registry.get(Part.class, id);
        Assertions.assertNotNull(found, id + " should load");
        return found;
    }

    /** The rule parts load without problems, their pairs included. */
    @Test
    void ruleParts() {
        String messages =
                loadProblems.stream()
                        .filter(p -> p.severity() == Problem.Severity.ERROR)
                        .map(Problem::message)
                        .collect(Collectors.joining("\n"));
        Assertions.assertEquals("", messages);
        Assertions.assertEquals(
                Id.parse("ikala:part/biped/claw_r"),
                part(Id.parse("ikala:part/biped/claw_l")).pair());
    }

    /** Parts sharing an exclusive tag clash, either way round; others and a part itself don't. */
    @Test
    void clash() {
        Assertions.assertTrue(WearRules.clash(plan, part(COAT), part(CAPE)));
        Assertions.assertTrue(WearRules.clash(plan, part(CAPE), part(COAT)));
        Assertions.assertTrue(WearRules.clash(plan, part(JETPACK), part(WINGS)));
        Assertions.assertFalse(WearRules.clash(plan, part(COAT), part(JETPACK)));
        Assertions.assertFalse(WearRules.clash(plan, part(COAT), part(COAT)));
        Assertions.assertEquals(
                "cloth", WearRules.sharedExclusiveTag(plan, part(COAT), part(CAPE)));
    }

    /** The later of two clashing parts stays, and parts lose what they require. */
    @Test
    void settle() {
        Map<String, Id> worn = new LinkedHashMap<>();
        worn.put("jacket", COAT);
        worn.put("cape", CAPE);
        worn.put("face", VISOR);
        Map<String, Id> settled = WearRules.settle(plan, worn, id -> registry.get(Part.class, id));
        Assertions.assertEquals(List.of("cape"), List.copyOf(settled.keySet()));

        worn.put("helmet", IRON_HELM);
        settled = WearRules.settle(plan, worn, id -> registry.get(Part.class, id));
        Assertions.assertEquals(List.of("cape", "face", "helmet"), List.copyOf(settled.keySet()));
    }

    /** A full helm hides the hair layer and the face socket, and locks the face sliders. */
    @Test
    void fullHelm() {
        Part helm = part(FULL_HELM);
        Assertions.assertEquals(java.util.Set.of("hair"), WearRules.hiddenLayers(List.of(helm)));
        Assertions.assertTrue(
                WearRules.hides(plan.socket("face"), WearRules.hiddenSockets(List.of(helm))));
        Assertions.assertFalse(
                WearRules.hides(plan.socket("back"), WearRules.hiddenSockets(List.of(helm))));
        Slider nose = registry.get(Slider.class, Id.parse("ikala:slider/biped/nose"));
        Slider height = registry.get(Slider.class, Id.parse("ikala:slider/biped/height"));
        Assertions.assertTrue(WearRules.locks(helm, nose));
        Assertions.assertFalse(WearRules.locks(helm, height));
    }

    /** The shown look drops the earlier cloth piece and effects on covered sockets. */
    @Test
    void shownLook() {
        FxUse onFace =
                new FxUse(
                        Id.parse("ikala:fx/embers"),
                        null,
                        "face",
                        null,
                        null,
                        1,
                        1,
                        1,
                        FxUse.ALWAYS,
                        null,
                        false);
        Design design =
                new Design(
                        Id.parse("ikala:design/test"),
                        Id.parse("ikala:biped"),
                        "male",
                        null,
                        Map.of(),
                        Map.of(),
                        new LinkedHashMap<>(
                                Map.of("jacket", COAT, "cape", CAPE, "helmet", FULL_HELM)),
                        null,
                        Map.of(),
                        List.of(onFace));
        LookStack.Shown shown = LookStack.resolve(design, new Equipment(Map.of()), registry);
        Assertions.assertFalse(
                shown.worn().containsValue(COAT) && shown.worn().containsValue(CAPE),
                "Only one cloth piece is worn");
        Assertions.assertTrue(shown.worn().containsValue(FULL_HELM));
        Assertions.assertTrue(shown.fx().isEmpty(), "The face socket's effect is covered");
    }

    /** A hat hides horns, as a helmet hides hair; without the hat they show. */
    @Test
    void hatHidesHorns() {
        Id hat = Id.parse("ikala:part/biped/top_hat");
        Id horns = Id.parse("ikala:part/biped/ram_horns");
        Assertions.assertTrue(
                WearRules.hides(plan.socket("horns"), WearRules.hiddenSockets(List.of(part(hat)))));
        Map<String, Id> both = new LinkedHashMap<>(Map.of("horns", horns, "head_top", hat));
        LookStack.Shown shown = LookStack.resolve(design(both), new Equipment(Map.of()), registry);
        Assertions.assertFalse(shown.worn().containsValue(horns), "The hat covers the horns");
        Assertions.assertTrue(shown.worn().containsValue(hat));
        shown =
                LookStack.resolve(
                        design(new LinkedHashMap<>(Map.of("horns", horns))),
                        new Equipment(Map.of()),
                        registry);
        Assertions.assertTrue(shown.worn().containsValue(horns));
    }

    /**
     * A design wearing some parts, with nothing else set.
     *
     * @param worn The parts by place.
     * @return The design.
     */
    private static Design design(Map<String, Id> worn) {
        return new Design(
                Id.parse("ikala:design/test"),
                Id.parse("ikala:biped"),
                "male",
                null,
                Map.of(),
                Map.of(),
                worn,
                null,
                Map.of(),
                List.of());
    }

    /** Designs wearing two cloth pieces are reported. */
    @Test
    void designChecks() {
        Design design =
                new Design(
                        Id.parse("ikala:design/test"),
                        Id.parse("ikala:biped"),
                        "male",
                        null,
                        Map.of(),
                        Map.of(),
                        Map.of("jacket", COAT, "cape", CAPE),
                        null,
                        Map.of(),
                        List.of());
        String problems =
                design.validate(registry, Slider.CONTEXT_PLAYER).stream()
                        .map(Problem::message)
                        .collect(Collectors.joining("\n"));
        Assertions.assertTrue(problems.contains("'cloth'"), problems);
    }

    /**
     * A layer takes the thickest form of the body parts under it, falling back to thinner meshes.
     */
    @Test
    void forms() {
        Part wraps = part(Id.parse("ikala:part/biped/hand_wraps"));
        Part claw = part(Id.parse("ikala:part/biped/claw_l"));
        Part stump = part(Id.parse("ikala:part/biped/forearm_stump"));
        Assertions.assertEquals("bulky", WearRules.formFor(plan, wraps, List.of(stump, claw)));
        Assertions.assertNull(WearRules.formFor(plan, wraps, List.of(stump)));
        // A coat covers the torso, not the hands, so the claws don't change it
        Assertions.assertNull(WearRules.formFor(plan, part(COAT), List.of(claw)));

        // No bulky mesh, so the padded one; no form, or the reference body's, the plain one
        Assertions.assertEquals(
                "wraps.glb#padded",
                com.ikalagaming.characters.view.PartAssembler.meshFor(
                        wraps, "male", "bulky", plan));
        Assertions.assertEquals(
                "wraps.glb#plain",
                com.ikalagaming.characters.view.PartAssembler.meshFor(wraps, "male", null, plan));
        Assertions.assertEquals(
                "wraps.glb#plain",
                com.ikalagaming.characters.view.PartAssembler.meshFor(
                        wraps, "male", "tight", plan));
        Assertions.assertEquals(
                List.of("padded"),
                com.ikalagaming.characters.view.PartAssembler.formsOf(wraps, "male", plan));

        Design design =
                new Design(
                        Id.parse("ikala:design/test"),
                        Id.parse("ikala:biped"),
                        "male",
                        null,
                        Map.of(),
                        Map.of("hand.L", Id.parse("ikala:part/biped/claw_l")),
                        Map.of("wraps", wraps.id()),
                        null,
                        Map.of(),
                        List.of());
        LookStack.Shown shown = LookStack.resolve(design, new Equipment(Map.of()), registry);
        Assertions.assertEquals(Map.of("wraps", "bulky"), shown.forms());
        Assertions.assertEquals(Map.of("hand.L", "bulky"), shown.slotForms());
    }

    /**
     * A body part that also covers slots is clothing on them: it covers them, stacks at its own
     * order among layers, takes the form of the bulky part under it there, and stands out over the
     * slots it fills only, as body.
     */
    @Test
    void coveringBodyParts() {
        Part glove = part(Id.parse("ikala:part/biped/glove_l"));
        Part human = part(Id.parse("ikala:part/biped/hand_human_l"));
        Part bulky = part(Id.parse("ikala:part/biped/forearm_bulky_l"));
        Assertions.assertTrue(glove.covering());
        Assertions.assertFalse(human.covering());
        Assertions.assertEquals(java.util.Set.of("lowerArm.L"), glove.coveredSlots(plan));
        Assertions.assertEquals(25, glove.coveringOrder(plan));
        Assertions.assertEquals(Integer.MIN_VALUE, human.coveringOrder(plan));
        Assertions.assertTrue(glove.canReplace(human));
        Assertions.assertFalse(glove.canReplace(part(Id.parse("ikala:part/biped/claw_l"))));
        // No replaces: it takes the place of anything
        Assertions.assertTrue(human.canReplace(glove));

        // Over a bulky forearm the glove's cuff takes the bulky form, as a layer would
        Assertions.assertEquals("bulky", WearRules.formFor(plan, glove, List.of(bulky)));
        Assertions.assertEquals(
                "gloves.glb#glove_l_bulky",
                com.ikalagaming.characters.view.PartAssembler.meshFor(
                        glove, "male", "bulky", plan));
        // Its standoff over the covered forearm is clothing's, not body that layers push out over
        Assertions.assertFalse(
                WearRules.slotStandoffs(plan, List.of(glove)).containsKey("lowerArm.L"));
    }

    /** Each slot takes its body part's form; layers and thin body parts add none. */
    @Test
    void slotForms() {
        Part claw = part(Id.parse("ikala:part/biped/claw_l"));
        Part stump = part(Id.parse("ikala:part/biped/forearm_stump"));
        Part wraps = part(Id.parse("ikala:part/biped/hand_wraps"));
        Assertions.assertEquals(
                Map.of("hand.L", "bulky"), WearRules.slotForms(plan, List.of(stump, claw, wraps)));
        Assertions.assertEquals(Map.of(), WearRules.slotForms(plan, List.of(stump, wraps)));
    }

    /** A place's mirror is the slot's, else .L and .R swapped, else itself. */
    @Test
    void mirrored() {
        Assertions.assertEquals("hand.R", Part.mirrored(plan, "hand.L"));
        Assertions.assertEquals("shoulderPads.L", Part.mirrored(plan, "shoulderPads.R"));
        Assertions.assertEquals("helmet", Part.mirrored(plan, "helmet"));
    }

    /**
     * A body part leaving a slot unclothed locks out clothing for only that slot, wears clothing
     * covering more, and neither sizes nor pushes out clothing over that slot.
     */
    @Test
    void unclothed() {
        Part paw = part(Id.parse("ikala:part/biped/paw_arm_l"));
        Part wraps = part(Id.parse("ikala:part/biped/hand_wraps"));
        Part wrapLeft = part(Id.parse("ikala:part/biped/wrap_left"));
        Assertions.assertEquals(java.util.Set.of("hand.L"), WearRules.unclothedSlots(List.of(paw)));
        Assertions.assertEquals(
                java.util.Set.of("hand.L"), WearRules.unclothedSlots(List.of(paw, part(COAT))));

        Assertions.assertTrue(WearRules.lockedOut(plan, paw, wrapLeft));
        Assertions.assertFalse(WearRules.lockedOut(plan, paw, wraps));
        // The right one's hand is clothed: only the paw's own side is left off
        Assertions.assertFalse(
                WearRules.lockedOut(plan, part(Id.parse("ikala:part/biped/paw_arm_r")), wrapLeft));

        // Bulky, but only over the hand, which the wraps leave off
        Assertions.assertNull(WearRules.formFor(plan, wraps, List.of(paw)));
        Assertions.assertEquals(
                Map.of("lowerArm.L", "bulky"), WearRules.slotForms(plan, List.of(paw)));
        Map<String, Float> standoffs = WearRules.slotStandoffs(plan, List.of(paw));
        Assertions.assertTrue(standoffs.containsKey("lowerArm.L"), standoffs.toString());
        Assertions.assertFalse(standoffs.containsKey("hand.L"), standoffs.toString());
    }
}
