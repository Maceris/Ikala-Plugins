package com.ikalagaming.characters.design;

import com.ikalagaming.characters.data.Color;
import com.ikalagaming.characters.data.ColorCode;
import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.data.Problem;
import com.ikalagaming.characters.data.Vec3;
import com.ikalagaming.characters.definition.BodyPlan;
import com.ikalagaming.characters.definition.Decal;
import com.ikalagaming.characters.definition.DecalUse;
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
 * Tests for {@link Design} validation and {@link DesignCodec}.
 *
 * @author Ches Burks
 */
class TestDesign {
    /** The test knight's ID. */
    private static final Id KNIGHT = Id.parse("ikala:design/knight");

    /** The sparks effect's ID. */
    private static final Id SPARKS = Id.parse("ikala:fx/sparks");

    /** The height slider's ID. */
    private static final String HEIGHT = "ikala:slider/biped/height";

    /** The test content's definitions. */
    private static CharacterRegistry registry;

    /**
     * Load the test content.
     *
     * @throws URISyntaxException If the content can't be found.
     */
    @BeforeAll
    static void load() throws URISyntaxException {
        Path content = Path.of(TestDesign.class.getResource("/content/ikala").toURI());
        CharacterLoader.Result result =
                CharacterLoader.load(List.of(new ContentSource("ikala", content, "test")));
        Assertions.assertTrue(
                result.problems().isEmpty(),
                result.problems().stream().map(Problem::toString).collect(Collectors.joining()));
        registry = result.registry();
    }

    /**
     * A design like the knight with some fields changed.
     *
     * @param sliders The slider values.
     * @param parts The body parts.
     * @param layers The layer parts.
     * @param colors The colors.
     * @return The design.
     */
    private static Design design(
            Map<String, List<Float>> sliders,
            Map<String, Id> parts,
            Map<String, Id> layers,
            Map<String, Color> colors) {
        return new Design(
                Id.parse("ikala:design/test"),
                Id.parse("ikala:biped"),
                "male",
                null,
                sliders,
                parts,
                layers,
                null,
                colors,
                List.of());
    }

    /**
     * A design wearing effects and nothing else.
     *
     * @param fx The effects.
     * @return The design.
     */
    private static Design wearing(FxUse... fx) {
        return new Design(
                Id.parse("ikala:design/test"),
                Id.parse("ikala:biped"),
                "male",
                null,
                Map.of(),
                Map.of(),
                Map.of(),
                null,
                Map.of(),
                List.of(fx));
    }

    /**
     * Sparks with a bone, a socket and tuning.
     *
     * @param bone The bone, or null.
     * @param socket The socket, or null.
     * @param color The palette channel, or null.
     * @param scale The scale.
     * @param rate The rate.
     * @return The effect.
     */
    private static FxUse sparks(String bone, String socket, String color, float scale, float rate) {
        return new FxUse(
                SPARKS, bone, socket, null, color, scale, rate, 1, FxUse.ALWAYS, null, false);
    }

    /**
     * The messages of a design's problems for players.
     *
     * @param design The design.
     * @return The messages, joined.
     */
    private static String problems(Design design) {
        return design.validate(registry, Slider.CONTEXT_PLAYER).stream()
                .map(Problem::message)
                .collect(Collectors.joining("\n"));
    }

    /** The test knight loads, is valid for players, and wears the variant's default forearm. */
    @Test
    void testKnight() {
        Design knight = registry.get(Design.class, KNIGHT);
        Assertions.assertNotNull(knight);
        Assertions.assertEquals("", problems(knight));

        BodyPlan biped = registry.get(BodyPlan.class, knight.plan());
        Map<String, Id> worn = knight.worn(biped, id -> registry.get(Part.class, id));
        Assertions.assertEquals(
                Map.of(
                        "lowerArm.R", Id.parse("ikala:part/biped/forearm_stump"),
                        "helmet", Id.parse("ikala:part/biped/helmet_iron"),
                        "lowerArm.L", Id.parse("ikala:part/biped/forearm_robot")),
                worn);
    }

    /** Validation names what is wrong. */
    @Test
    void testProblems() {
        Id stump = Id.parse("ikala:part/biped/forearm_stump");
        Id helmet = Id.parse("ikala:part/biped/helmet_iron");
        Assertions.assertTrue(
                problems(design(Map.of(), Map.of("tail", stump), Map.of(), Map.of()))
                        .contains("no body slot 'tail'"));
        Assertions.assertTrue(
                problems(design(Map.of(), Map.of("head", stump), Map.of(), Map.of()))
                        .contains("doesn't fill 'head'"));
        Assertions.assertTrue(
                problems(design(Map.of(), Map.of(), Map.of("hair", helmet), Map.of()))
                        .contains("doesn't fill 'hair'"));
        // The stump also fills hand.R, so another part there clashes
        Map<String, Id> both = new LinkedHashMap<>();
        both.put("lowerArm.R", stump);
        both.put("hand.R", stump);
        Assertions.assertTrue(
                problems(design(Map.of(), both, Map.of(), Map.of())).contains("already filled"));
        // Players get -1 to 1 on height, NPCs -2 to 2
        Design tall = design(Map.of(HEIGHT, List.of(1.5f)), Map.of(), Map.of(), Map.of());
        Assertions.assertTrue(problems(tall).contains("outside"));
        Assertions.assertTrue(tall.validate(registry, Slider.CONTEXT_NPC).isEmpty());
        Assertions.assertTrue(
                problems(design(Map.of(HEIGHT, List.of(0f, 0f)), Map.of(), Map.of(), Map.of()))
                        .contains("takes 1 values"));
        Assertions.assertTrue(
                problems(
                                design(
                                        Map.of(),
                                        Map.of(),
                                        Map.of(),
                                        Map.of("fur", Color.parse("#123456"))))
                        .contains("no palette channel 'fur'"));
    }

    /** A style must exist and be for the design's plan. */
    @Test
    void testStyleProblems() {
        Design knight = registry.get(Design.class, KNIGHT);
        Design missing =
                new Design(
                        knight.id(),
                        knight.plan(),
                        knight.variant(),
                        Id.parse("ikala:style/missing"),
                        knight.sliders(),
                        knight.parts(),
                        knight.layers(),
                        knight.palette(),
                        knight.colors(),
                        knight.fx());
        Assertions.assertTrue(problems(missing).contains("ikala:style/missing"));
    }

    /** Effects are checked against the plan, its rig and the effect limits. */
    @Test
    void testFxProblems() {
        Assertions.assertEquals("", problems(wearing(sparks("hand.L", null, "accent", 2, 0.5f))));
        Assertions.assertEquals("", problems(wearing(sparks(null, "back", null, 1, 1))));
        Assertions.assertTrue(
                problems(wearing(sparks("hand.L", "back", null, 1, 1)))
                        .contains("either a bone or a socket"));
        Assertions.assertTrue(
                problems(wearing(sparks(null, null, null, 1, 1)))
                        .contains("either a bone or a socket"));
        Assertions.assertTrue(
                problems(wearing(sparks("tail.01", null, null, 1, 1)))
                        .contains("no bone named 'tail.01'"));
        Assertions.assertTrue(
                problems(wearing(sparks(null, "tail_tip", null, 1, 1)))
                        .contains("no socket 'tail_tip'"));
        Assertions.assertTrue(
                problems(wearing(sparks("hand.L", null, "fur", 1, 1)))
                        .contains("no palette channel 'fur'"));
        Assertions.assertTrue(
                problems(wearing(sparks("hand.L", null, null, 0, 1))).contains("The scale"));
        Assertions.assertTrue(
                problems(wearing(sparks("hand.L", null, null, 1, 5))).contains("The rate"));
        Assertions.assertTrue(
                problems(
                                wearing(
                                        new FxUse(
                                                Id.parse("ikala:fx/missing"),
                                                "hand.L",
                                                null,
                                                null,
                                                null,
                                                1,
                                                1,
                                                1,
                                                FxUse.ALWAYS,
                                                null,
                                                false)))
                        .contains("ikala:fx/missing"));
        Assertions.assertTrue(
                problems(
                                wearing(
                                        new FxUse(
                                                SPARKS,
                                                "hand.L",
                                                null,
                                                new Vec3(0, 2, 0),
                                                null,
                                                1,
                                                1,
                                                1,
                                                FxUse.ALWAYS,
                                                null,
                                                false)))
                        .contains("Offsets go up to"));
        Assertions.assertTrue(
                problems(wearing(sparks("hand.L", null, null, 1, 1).withWhen("Wings!")))
                        .contains("When is lowercase"));
        Assertions.assertEquals(
                "", problems(wearing(sparks("hand.L", null, null, 1, 1).withWhen("wings.flap"))));
        FxUse[] many = new FxUse[Design.MAX_FX + 1];
        java.util.Arrays.fill(many, sparks("hand.L", null, null, 1, 1));
        Assertions.assertTrue(problems(wearing(many)).contains("up to " + Design.MAX_FX));
    }

    /** A design survives encoding once its values are on the encoding's steps. */
    @Test
    void testRoundTrip() {
        Design knight = registry.get(Design.class, KNIGHT);
        byte[] bytes = DesignCodec.encode(knight, registry);
        Assertions.assertTrue(
                bytes.length < 50 + DesignCodec.REGISTRY_BYTES,
                "The knight took " + bytes.length + " bytes");
        Design back = DesignCodec.decode(bytes, KNIGHT, registry);

        Assertions.assertEquals(knight.plan(), back.plan());
        Assertions.assertEquals(knight.variant(), back.variant());
        Assertions.assertEquals(Id.parse("ikala:style/zombie"), back.style());
        Assertions.assertEquals(knight.parts(), back.parts());
        Assertions.assertEquals(knight.layers(), back.layers());
        Assertions.assertEquals(knight.palette(), back.palette());
        Assertions.assertEquals(knight.fx(), back.fx());
        Assertions.assertEquals(DesignCodec.snap(0.25f), back.sliders().get(HEIGHT).getFirst());
        Assertions.assertEquals(
                ColorCode.toColor(ColorCode.encode(Color.parse("#3355aa"))),
                back.colors().get("primary"));

        // Snapped values come back exactly, so a decoded design encodes to the same bytes
        Assertions.assertArrayEquals(bytes, DesignCodec.encode(back, registry));
        Assertions.assertEquals(DesignCodec.hash(bytes), DesignCodec.hash(bytes.clone()));
    }

    /** A decal goes through the codec, and designs from before decals still decode. */
    @Test
    void testDecal() {
        Design knight = registry.get(Design.class, KNIGHT);
        DecalUse emblem =
                new DecalUse(
                        Id.parse("ikala:decal/emblem"),
                        "chest",
                        Map.of(Decal.FIRST, "accent", Decal.SECOND, "primary"));
        Design worn =
                new Design(
                        knight.id(),
                        knight.plan(),
                        knight.variant(),
                        knight.style(),
                        knight.sliders(),
                        knight.parts(),
                        knight.layers(),
                        knight.palette(),
                        knight.colors(),
                        knight.fx(),
                        emblem);
        Assertions.assertEquals("", problems(worn));
        Design back = DesignCodec.decode(DesignCodec.encode(worn, registry), KNIGHT, registry);
        Assertions.assertEquals(emblem.decal(), back.decal().decal());
        Assertions.assertEquals("chest", back.decal().place());
        Assertions.assertEquals(emblem.channels(), back.decal().channels());

        // Format 2 had no registry tag, and format 1 nothing after the effects either
        byte[] bytes = DesignCodec.encode(knight, registry);
        byte[] untagged = untagged(bytes);
        untagged[0] = (byte) DesignCodec.FORMAT_NO_REGISTRY;
        Assertions.assertEquals(
                knight.parts(), DesignCodec.decode(untagged, KNIGHT, registry).parts());
        byte[] old = java.util.Arrays.copyOf(untagged, untagged.length - 1);
        old[0] = (byte) DesignCodec.FORMAT_NO_DECAL;
        Assertions.assertNull(DesignCodec.decode(old, KNIGHT, registry).decal());

        Design misplaced =
                new Design(
                        knight.id(),
                        knight.plan(),
                        knight.variant(),
                        knight.style(),
                        knight.sliders(),
                        knight.parts(),
                        knight.layers(),
                        knight.palette(),
                        knight.colors(),
                        knight.fx(),
                        new DecalUse(
                                Id.parse("ikala:decal/emblem"),
                                "back",
                                Map.of(Decal.FIRST, "fur")));
        String found = problems(misplaced);
        Assertions.assertTrue(found.contains("decal place 'back'"), found);
        Assertions.assertTrue(found.contains("palette channel 'fur'"), found);
    }

    /** Broken bytes are refused rather than read as something else. */
    @Test
    void testBrokenBytes() {
        byte[] bytes = DesignCodec.encode(registry.get(Design.class, KNIGHT), registry);
        byte[] shorter = java.util.Arrays.copyOf(bytes, bytes.length - 1);
        Assertions.assertThrows(
                IllegalArgumentException.class,
                () -> DesignCodec.decode(shorter, KNIGHT, registry));
        byte[] longer = java.util.Arrays.copyOf(bytes, bytes.length + 1);
        Assertions.assertThrows(
                IllegalArgumentException.class, () -> DesignCodec.decode(longer, KNIGHT, registry));
        byte[] newer = bytes.clone();
        newer[0] = (byte) (DesignCodec.FORMAT + 1);
        Assertions.assertThrows(
                IllegalArgumentException.class, () -> DesignCodec.decode(newer, KNIGHT, registry));
        // Written against other definitions, it would name the wrong parts
        byte[] elsewhere = bytes.clone();
        elsewhere[1] ^= 1;
        IllegalArgumentException other =
                Assertions.assertThrows(
                        IllegalArgumentException.class,
                        () -> DesignCodec.decode(elsewhere, KNIGHT, registry));
        Assertions.assertTrue(other.getMessage().contains("other definitions"), other.getMessage());
    }

    /**
     * A design's bytes without the registry tag, as format 2 wrote them.
     *
     * @param bytes The encoded design.
     * @return The bytes without the tag.
     */
    private static byte[] untagged(byte[] bytes) {
        byte[] untagged = new byte[bytes.length - DesignCodec.REGISTRY_BYTES];
        untagged[0] = bytes[0];
        System.arraycopy(
                bytes,
                1 + DesignCodec.REGISTRY_BYTES,
                untagged,
                1,
                bytes.length - 1 - DesignCodec.REGISTRY_BYTES);
        return untagged;
    }
}
