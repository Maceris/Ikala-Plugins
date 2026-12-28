package com.ikalagaming.characters.design;

import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.definition.BodyPlan;
import com.ikalagaming.characters.definition.Design;
import com.ikalagaming.characters.definition.FxUse;
import com.ikalagaming.characters.definition.Part;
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

/**
 * Tests for {@link LookStack}, on the test knight and items.
 *
 * @author Ches Burks
 */
class TestLookStack {
    /** The sword. */
    private static final Id SWORD = Id.parse("ikala:item/sword");

    /** The zombie style, which the sword and the knight both use. */
    private static final Id ZOMBIE = Id.parse("ikala:style/zombie");

    /** The test content's definitions. */
    private static CharacterRegistry registry;

    /** The test knight. */
    private static Design knight;

    /**
     * Load the test content.
     *
     * @throws URISyntaxException If the content can't be found.
     */
    @BeforeAll
    static void load() throws URISyntaxException {
        Path content = Path.of(TestLookStack.class.getResource("/content/ikala").toURI());
        registry =
                CharacterLoader.load(List.of(new ContentSource("ikala", content, "test")))
                        .registry();
        knight = registry.get(Design.class, Id.parse("ikala:design/knight"));
    }

    /**
     * What the knight shows with some equipment.
     *
     * @param slots What is in each slot.
     * @return What it shows.
     */
    private static LookStack.Shown shown(Map<String, Equipment.Equipped> slots) {
        return LookStack.resolve(knight, new Equipment(slots), registry);
    }

    /** Held items go to the first socket their state names that has room. */
    @Test
    void testHeld() {
        Map<String, Equipment.Equipped> slots = new LinkedHashMap<>();
        slots.put("mainHand", new Equipment.Equipped(SWORD, "sheathed", null, false, Map.of()));
        slots.put("offHand", new Equipment.Equipped(SWORD, null, null, false, Map.of()));
        LookStack.Shown shown = shown(slots);
        Assertions.assertEquals(2, shown.held().size());
        Assertions.assertEquals("back", shown.held().get(0).socket().id());
        Assertions.assertNotNull(shown.held().get(0).attach());
        Assertions.assertEquals("grip.L", shown.held().get(1).socket().id());
        Assertions.assertNull(shown.held().get(1).attach());
        // Item styles come before the design's, one per item
        Assertions.assertEquals(List.of(ZOMBIE, ZOMBIE, ZOMBIE), shown.styles());
        // The design's embers, and apart from them each sword's sparks and trail
        Assertions.assertEquals(knight.fx(), shown.fx());
        Assertions.assertEquals(4, shown.itemFx().size());
        // The sheathed sword's trail moves onto the back, turned as the sword is there
        FxUse trail = shown.itemFx().get(1);
        Assertions.assertEquals("back", trail.socket());
        Assertions.assertEquals(0, trail.offset().y(), 1e-5f);
        Assertions.assertEquals(-0.1f, trail.offset().z(), 1e-5f);
        Assertions.assertEquals(-0.7f, trail.to().y(), 1e-5f);
        Assertions.assertEquals("grip.L", shown.itemFx().get(3).socket());

        // Only one item fits on the back
        slots.put("offHand", new Equipment.Equipped(SWORD, "sheathed", null, false, Map.of()));
        Assertions.assertEquals(1, shown(slots).held().size());
    }

    /** An effect of the design's on a covered socket goes without taking the items' with it. */
    @Test
    void testCoveredDesignEffectKeepsItemEffects() {
        FxUse embers = knight.fx().getFirst();
        FxUse onFace = embers.onSocket("face", embers.offsetOrZero(), embers.to());
        Design design =
                new Design(
                        Id.parse("ikala:design/covered"),
                        knight.plan(),
                        "male",
                        null,
                        Map.of(),
                        Map.of(),
                        Map.of("helmet", Id.parse("ikala:part/biped/full_helm")),
                        null,
                        Map.of(),
                        List.of(onFace, embers));
        Equipment sword =
                new Equipment(
                        Map.of(
                                "mainHand",
                                new Equipment.Equipped(SWORD, "sheathed", null, false, Map.of())));
        LookStack.Shown shown = LookStack.resolve(design, sword, registry);
        Assertions.assertEquals(List.of(embers), shown.fx());
        // The sword's sparks on the hand and its trail on the back
        Assertions.assertEquals(2, shown.itemFx().size());
        Assertions.assertEquals("hand.R", shown.itemFx().get(0).bone());
        Assertions.assertEquals("back", shown.itemFx().get(1).socket());
    }

    /**
     * Effects parts carry go too while a socket they are on is covered, and those on bones stay.
     */
    @Test
    void testUncoveredEffects() {
        BodyPlan plan = registry.get(BodyPlan.class, knight.plan());
        Part helm = registry.get(Part.class, Id.parse("ikala:part/biped/full_helm"));
        FxUse embers = knight.fx().getFirst();
        FxUse onFace = embers.onSocket("face", embers.offsetOrZero(), embers.to());
        List<FxUse> uses = List.of(onFace, embers);
        Assertions.assertEquals(List.of(embers), LookStack.uncovered(uses, plan, List.of(helm)));
        Assertions.assertEquals(uses, LookStack.uncovered(uses, plan, List.of()));
    }

    /** The gloves item. */
    private static final Id GLOVES = Id.parse("ikala:item/gloves");

    /** The left glove, which fills a hand and covers the forearm. */
    private static final Id GLOVE_L = Id.parse("ikala:part/biped/glove_l");

    /** The right glove. */
    private static final Id GLOVE_R = Id.parse("ikala:part/biped/glove_r");

    /**
     * A male design wearing some body parts, with nothing else set.
     *
     * @param parts The body parts by slot.
     * @return The design.
     */
    private static Design bodyDesign(Map<String, Id> parts) {
        return new Design(
                Id.parse("ikala:design/hands"),
                Id.parse("ikala:biped"),
                "male",
                null,
                Map.of(),
                parts,
                Map.of(),
                null,
                Map.of(),
                List.of());
    }

    /** Gloves wearing the gloves item, worn over a design. */
    private static LookStack.Shown gloved(Design design) {
        return LookStack.resolve(
                design,
                new Equipment(
                        Map.of(
                                "hands",
                                new Equipment.Equipped(GLOVES, null, null, false, Map.of()))),
                registry);
    }

    /**
     * Gloves replace both human hands from one item, a pair, and taking them off brings the hands
     * back, as the highest source filling a slot wins.
     */
    @Test
    void testGlovesReplaceHands() {
        Id handL = Id.parse("ikala:part/biped/hand_human_l");
        Id handR = Id.parse("ikala:part/biped/hand_human_r");
        Design human = bodyDesign(Map.of("hand.L", handL, "hand.R", handR));
        LookStack.Shown bare = LookStack.resolve(human, new Equipment(Map.of()), registry);
        Assertions.assertEquals(handL, bare.worn().get("hand.L"));
        Assertions.assertEquals(handR, bare.worn().get("hand.R"));

        LookStack.Shown shown = gloved(human);
        Assertions.assertTrue(shown.worn().containsValue(GLOVE_L), shown.worn().toString());
        Assertions.assertTrue(shown.worn().containsValue(GLOVE_R), shown.worn().toString());
        Assertions.assertFalse(shown.worn().containsValue(handL));
        Assertions.assertFalse(shown.worn().containsValue(handR));
    }

    /**
     * A glove goes only over a body part it can replace: not over a claw, nor the knight's stump,
     * which fill those hands; a hand with nothing in it takes it.
     */
    @Test
    void testGlovesOnlyReplaceWhatTheyName() {
        Id claw = Id.parse("ikala:part/biped/claw_l");
        Id handR = Id.parse("ikala:part/biped/hand_human_r");
        LookStack.Shown clawed = gloved(bodyDesign(Map.of("hand.L", claw, "hand.R", handR)));
        Assertions.assertEquals(claw, clawed.worn().get("hand.L"));
        Assertions.assertFalse(clawed.worn().containsValue(GLOVE_L));
        Assertions.assertTrue(clawed.worn().containsValue(GLOVE_R), clawed.worn().toString());

        // The knight's right arm is a stump filling the hand too; his left hand is empty
        LookStack.Shown knightGloved = gloved(knight);
        Assertions.assertTrue(knightGloved.worn().containsValue(GLOVE_L));
        Assertions.assertFalse(knightGloved.worn().containsValue(GLOVE_R));
        Assertions.assertEquals(
                Id.parse("ikala:part/biped/forearm_stump"), knightGloved.worn().get("lowerArm.R"));
    }

    /**
     * A closed helmet made for human heads goes on over one, and not over a wolf's head, which
     * stays bare; the editor locks it out over the wolf's.
     */
    @Test
    void testClosedHelmOnlyOverHumanHeads() {
        Id helm = Id.parse("ikala:part/biped/closed_helm");
        Equipment helmed =
                new Equipment(
                        Map.of(
                                "head",
                                new Equipment.Equipped(
                                        Id.parse("ikala:item/closed_helm"),
                                        null,
                                        null,
                                        false,
                                        Map.of())));
        Id human = Id.parse("ikala:part/biped/head_human");
        Id wolf = Id.parse("ikala:part/biped/head_wolf");
        LookStack.Shown onHuman =
                LookStack.resolve(bodyDesign(Map.of("head", human)), helmed, registry);
        Assertions.assertEquals(helm, onHuman.worn().get("helmet"), onHuman.worn().toString());
        Assertions.assertEquals(human, onHuman.worn().get("head"));
        LookStack.Shown onWolf =
                LookStack.resolve(bodyDesign(Map.of("head", wolf)), helmed, registry);
        Assertions.assertFalse(onWolf.worn().containsValue(helm), onWolf.worn().toString());
        Assertions.assertEquals(wolf, onWolf.worn().get("head"));
        BodyPlan plan = registry.get(BodyPlan.class, Id.parse("ikala:biped"));
        Part helmPart = registry.get(Part.class, helm);
        Assertions.assertTrue(WearRules.lockedOut(plan, registry.get(Part.class, wolf), helmPart));
        Assertions.assertFalse(
                WearRules.lockedOut(plan, registry.get(Part.class, human), helmPart));
    }

    /**
     * Locks are the editor's only: hand tape made for padded hands at most, which the editor locks
     * out over bulky claws, still goes on over them in a game build, in the claws' form.
     */
    @Test
    void testLockedLayerWornInGame() {
        Id clawL = Id.parse("ikala:part/biped/claw_l");
        Id clawR = Id.parse("ikala:part/biped/claw_r");
        Id wraps = Id.parse("ikala:part/biped/hand_tape");
        BodyPlan plan = registry.get(BodyPlan.class, Id.parse("ikala:biped"));
        Assertions.assertTrue(
                WearRules.lockedOut(
                        plan, registry.get(Part.class, clawL), registry.get(Part.class, wraps)));
        LookStack.Shown shown =
                LookStack.resolve(
                        bodyDesign(Map.of("hand.L", clawL, "hand.R", clawR, "wraps", wraps)),
                        new Equipment(Map.of()),
                        registry);
        Assertions.assertEquals(wraps, shown.worn().get("wraps"), shown.worn().toString());
        Assertions.assertEquals("bulky", shown.forms().get("wraps"));
    }

    /** Worn items replace the design's layer, and hidden ones show what is under them. */
    @Test
    void testWorn() {
        Id helm = Id.parse("ikala:item/iron_helm");
        LookStack.Shown plain = shown(Map.of());
        Assertions.assertEquals(
                Id.parse("ikala:part/biped/helmet_iron"), plain.worn().get("helmet"));
        Assertions.assertEquals(List.of(ZOMBIE), plain.styles());

        LookStack.Shown hidden =
                shown(Map.of("head", new Equipment.Equipped(helm, null, null, true, Map.of())));
        Assertions.assertEquals(plain.worn(), hidden.worn());
        LookStack.Shown helmed =
                shown(
                        Map.of(
                                "head",
                                new Equipment.Equipped(
                                        helm,
                                        null,
                                        null,
                                        false,
                                        Map.of(
                                                "primary",
                                                com.ikalagaming.characters.data.Color.parse(
                                                        "#ff0000")))));
        Assertions.assertEquals(
                Id.parse("ikala:part/biped/helmet_iron"), helmed.worn().get("helmet"));
        Assertions.assertTrue(helmed.dyes().containsKey(Id.parse("ikala:part/biped/helmet_iron")));
    }
}
