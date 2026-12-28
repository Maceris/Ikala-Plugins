package com.ikalagaming.characters.view;

import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.definition.Rig;
import com.ikalagaming.characters.gltf.ImportedCharacter;

import org.joml.Vector3f;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tests for {@link PartRegions}.
 *
 * @author Ches Burks
 */
class TestPartRegions {
    /** Partgen's pose test, which hides skin the way {@link PartRegions} does. */
    private static final Path POSE_TEST = Path.of("tools/partgen/blender/weight_layer.py");

    /** The pose test hides skin by the same numbers, so the holes it counts are ones shown. */
    @Test
    void testPoseTestMatches() throws IOException {
        String script = Files.readString(POSE_TEST);
        Assertions.assertEquals(PartRegions.INSIDE, constant(script, "HIDE_INSIDE"));
        Assertions.assertEquals(PartRegions.REACH, constant(script, "HIDE_REACH"));
        Assertions.assertEquals(PartRegions.CORNER_INSET, constant(script, "CORNER_INSET"));
        Assertions.assertEquals(PartRegions.LOOK_INSIDE, constant(script, "LOOK_INSIDE"));
        Assertions.assertEquals(PartRegions.LOOK_ANGLE, constant(script, "LOOK_ANGLE"));
        Assertions.assertEquals(PartRegions.LOOK_RAYS, constant(script, "LOOK_RAYS"));
        Assertions.assertEquals(PartRegions.SEEN_RAYS, constant(script, "SEEN_RAYS"));
    }

    /**
     * Read a number a Python script defines.
     *
     * @param script The script's text.
     * @param name The constant's name.
     * @return Its value.
     */
    private static float constant(String script, String name) {
        Matcher line = Pattern.compile("(?m)^" + name + " = ([0-9.]+)").matcher(script);
        Assertions.assertTrue(line.find(), name);
        return Float.parseFloat(line.group(1));
    }

    /**
     * A square facing up, of two triangles, moved entirely by one bone.
     *
     * @param name Its name.
     * @param height How high it is.
     * @param minX Its left edge.
     * @param maxX Its right edge.
     * @param bone The bone moving it.
     * @return The part.
     */
    private static ImportedCharacter.Part square(
            String name, float height, float minX, float maxX, int bone) {
        return squares(name, height, bone, minX, maxX);
    }

    /** How far bodies' squares reach front and back. */
    private static final float BODY_DEPTH = 1;

    /** How far garments' squares reach front and back: past the body's, so they close it in. */
    private static final float GARMENT_DEPTH = 1.5f;

    /**
     * Squares facing up side by side, as deep as a body's.
     *
     * @param name Its name.
     * @param height How high it is.
     * @param bone The bone moving it.
     * @param edges Each square's left and right edges, in turn.
     * @return The part.
     */
    private static ImportedCharacter.Part squares(
            String name, float height, int bone, float... edges) {
        return deepSquares(name, height, bone, BODY_DEPTH, edges);
    }

    /**
     * Squares facing up side by side, as deep as a garment's.
     *
     * @param name Its name.
     * @param height How high it is.
     * @param edges Each square's left and right edges, in turn.
     * @return The part.
     */
    private static ImportedCharacter.Part garment(String name, float height, float... edges) {
        return deepSquares(name, height, 0, GARMENT_DEPTH, edges);
    }

    /**
     * Squares facing up side by side, of two triangles each, moved entirely by one bone.
     *
     * @param name Its name.
     * @param height How high it is.
     * @param bone The bone moving it.
     * @param depth How far it reaches front and back.
     * @param edges Each square's left and right edges, in turn.
     * @return The part.
     */
    private static ImportedCharacter.Part deepSquares(
            String name, float height, int bone, float depth, float... edges) {
        int count = edges.length / 2;
        float[] vertices = new float[count * 4 * 14];
        int[] joints = new int[count * 4 * 4];
        float[] weights = new float[count * 4 * 4];
        int[] indices = new int[count * 6];
        int[] square = {0, 1, 2, 0, 2, 3};
        for (int s = 0; s < count; ++s) {
            float minX = edges[s * 2];
            float maxX = edges[s * 2 + 1];
            float[][] corners = {{minX, -depth}, {minX, depth}, {maxX, depth}, {maxX, -depth}};
            for (int i = 0; i < 4; ++i) {
                int v = s * 4 + i;
                vertices[v * 14] = corners[i][0];
                vertices[v * 14 + 1] = height;
                vertices[v * 14 + 2] = corners[i][1];
                vertices[v * 14 + 4] = 1;
                joints[v * 4] = bone;
                weights[v * 4] = 1;
            }
            for (int i = 0; i < 6; ++i) {
                indices[s * 6 + i] = s * 4 + square[i];
            }
        }
        return new ImportedCharacter.Part(
                name,
                vertices,
                joints,
                weights,
                indices,
                -1,
                new Vector3f(edges[0], height, -depth),
                new Vector3f(edges[edges.length - 1], height, depth));
    }

    /**
     * A character of some parts on a two-bone rig.
     *
     * @param parts Its parts.
     * @return The character.
     */
    private static ImportedCharacter character(List<ImportedCharacter.Part> parts) {
        Rig rig =
                new Rig(
                        Id.parse("test:rig/two"),
                        List.of(
                                new Rig.Bone("a", null, Rig.BoneKind.DEFORM),
                                new Rig.Bone("b", "a", Rig.BoneKind.DEFORM)));
        return new ImportedCharacter("test", rig, Map.of(), parts, List.of(), List.of(), List.of());
    }

    /**
     * Taking hidden triangles out keeps the shown ones as they were, with only the vertices they
     * use and bounds round them, drops parts left with none, and leaves parts that are never hidden
     * alone.
     */
    @Test
    void testWithoutHidden() {
        // Two squares in regions 0 and 1, one square all in region 0, and one never hidden
        ImportedCharacter.Part half = squares("half", 0, 0, -2, -1, 1, 2);
        ImportedCharacter.Part whole = square("whole", 1, -1, 1, 0);
        ImportedCharacter.Part never = square("never", 2, -1, 1, 0);
        PartRegions regions =
                new PartRegions(
                        character(List.of(half, whole, never)),
                        Arrays.asList(
                                new int[] {0, 0, 0, 0, 1, 1, 1, 1}, new int[] {0, 0, 0, 0}, null),
                        new long[] {0, 0, 0});

        PartRegions.Trimmed trimmed = regions.withoutHidden(1L);

        Assertions.assertEquals(List.of(0, 2), trimmed.kept());
        ImportedCharacter.Part left = trimmed.character().parts().getFirst();
        Assertions.assertArrayEquals(new int[] {0, 1, 2, 0, 2, 3}, left.indices());
        Assertions.assertEquals(4 * 14, left.vertices().length);
        Assertions.assertEquals(4 * 4, left.joints().length);
        Assertions.assertArrayEquals(new int[] {1, 1, 1, 1}, trimmed.regions().getFirst());
        // The second square's corners, in the order its triangles use them
        Assertions.assertEquals(1f, left.vertices()[0]);
        Assertions.assertEquals(new Vector3f(1, 0, -BODY_DEPTH), left.min());
        Assertions.assertEquals(new Vector3f(2, 0, BODY_DEPTH), left.max());
        Assertions.assertSame(never, trimmed.character().parts().get(1));
        Assertions.assertNull(trimmed.regions().get(1));

        // Nothing hidden takes nothing out
        PartRegions.Trimmed untouched = regions.withoutHidden(0);
        Assertions.assertEquals(List.of(0, 1, 2), untouched.kept());
        Assertions.assertSame(half, untouched.character().parts().getFirst());
    }

    /** A wearable part just outside a base region hides it; one far away hides nothing. */
    @Test
    void testCovering() {
        // The base: two squares side by side, moved by different bones, so two regions
        List<ImportedCharacter.Part> parts =
                List.of(
                        square("left", 0, -2, 0, 0),
                        square("right", 0, 0, 2, 1),
                        garment("cover", 0.05f, -2.5f, 0.5f),
                        square("far", 1, -2, 2, 0));
        Rig rig =
                new Rig(
                        Id.parse("test:rig/two"),
                        List.of(
                                new Rig.Bone("a", null, Rig.BoneKind.DEFORM),
                                new Rig.Bone("b", "a", Rig.BoneKind.DEFORM)));
        ImportedCharacter character =
                new ImportedCharacter(
                        "test", rig, Map.of(), parts, List.of(), List.of(), List.of());
        PartSlots slots =
                new PartSlots(
                        List.of(
                                new PartSlots.Slot(
                                        "body", List.of(List.of(0, 1)), List.of("body"), false, 0),
                                new PartSlots.Slot(
                                        "armor",
                                        List.of(List.of(2), List.of(3)),
                                        List.of("cover", "far"),
                                        true,
                                        -1)));
        PartRegions regions = PartRegions.of(character, slots);

        // The left square is region 0 and is covered; the right one is only partly covered, so
        // never hidden
        Assertions.assertEquals(1L, regions.hidden(List.of(2)));
        Assertions.assertEquals(0L, regions.hidden(List.of(3)));
        Assertions.assertEquals(0L, regions.hidden(List.of(0, 1)));
        Assertions.assertArrayEquals(new int[] {0, 0, 0, 0}, regions.regions().get(0));
        int never = PartRegions.NEVER_HIDDEN;
        Assertions.assertArrayEquals(
                new int[] {never, never, never, never}, regions.regions().get(1));
        Assertions.assertNull(regions.regions().get(2));
    }

    /**
     * A garment open in the middle, like a jacket's open front, hides the body only where it covers
     * it: the body showing through the opening stays, though one bone moves it all.
     */
    @Test
    void testOpening() {
        List<ImportedCharacter.Part> parts =
                List.of(
                        squares("body", 0, 0, -3, -1.5f, -1.5f, 1.5f, 1.5f, 3),
                        garment("jacket", 0.05f, -3.5f, -1, 1, 3.5f));
        PartRegions regions =
                PartRegions.of(
                        character(parts), new boolean[] {true, false}, new boolean[] {false, true});

        Assertions.assertEquals(1L, regions.hidden(List.of(1)));
        int never = PartRegions.NEVER_HIDDEN;
        // Square by square, four vertices each: the middle one shows through the opening
        Assertions.assertArrayEquals(
                new int[] {0, 0, 0, 0, never, never, never, never, 0, 0, 0, 0},
                regions.regions().getFirst());
    }

    /**
     * Body near an opening's edge, which can be seen through it at an angle, like a wrist inside a
     * loose cuff, stays; body deep inside is hidden.
     */
    @Test
    void testSeenThroughOpening() {
        List<ImportedCharacter.Part> parts =
                List.of(
                        squares("deep", 0, 0, -3, -1.5f),
                        squares("edge", 0, 1, -1.1f, -1.02f),
                        garment("sleeve", 0.05f, -3.5f, -1));
        PartRegions regions =
                PartRegions.of(
                        character(parts),
                        new boolean[] {true, true, false},
                        new boolean[] {false, false, true});
        int never = PartRegions.NEVER_HIDDEN;
        Assertions.assertNotEquals(never, regions.regions().get(0)[0]);
        for (int region : regions.regions().get(1)) {
            Assertions.assertEquals(never, region);
        }
        Assertions.assertEquals(1L << regions.regions().get(0)[0], regions.hidden(List.of(2)));
    }

    /**
     * A jacket worn over a shirt hides only what it covers itself, and the shirt everything it
     * covers, so the body under the jacket's opening hides only while the shirt is worn.
     */
    @Test
    void testLayers() {
        List<ImportedCharacter.Part> parts =
                List.of(
                        squares("body", 0, 0, -3, -1.5f, -1.5f, 1.5f, 1.5f, 3),
                        garment("shirt", 0.03f, -3.5f, 3.5f),
                        garment("jacket", 0.06f, -3.5f, -1, 1, 3.5f));
        PartRegions regions =
                PartRegions.of(
                        character(parts),
                        new boolean[] {true, false, false},
                        new boolean[] {false, true, true});

        int[] body = regions.regions().getFirst();
        long sides = 1L << body[0];
        long middle = 1L << body[4];
        Assertions.assertNotEquals(sides, middle);
        Assertions.assertEquals(sides, regions.hidden(List.of(2)));
        Assertions.assertEquals(sides | middle, regions.hidden(List.of(1)));
        Assertions.assertEquals(sides | middle, regions.hidden(List.of(1, 2)));
    }

    /**
     * Given how layers stack, a jacket hides the shirt under it where it covers it, so the shirt
     * can't poke through, and leaves the shirt in its open front; nothing hides the jacket, and
     * without an order, layers never hide each other.
     */
    @Test
    void testLayerUnderLayer() {
        List<ImportedCharacter.Part> parts =
                List.of(
                        squares("body", 0, 0, -3, -1.5f, -1.5f, 1.5f, 1.5f, 3),
                        squares("shirt", 0.01f, 0, -3, -1.5f, -1.5f, 1.5f, 1.5f, 3),
                        garment("jacket", 0.02f, -3.5f, -1, 1, 3.5f));
        boolean[] base = {true, false, false};
        boolean[] wearable = {false, true, true};
        int shirtOrder = 10;
        int jacketOrder = 20;
        PartRegions regions =
                PartRegions.of(
                        character(parts), base, wearable, new int[] {0, shirtOrder, jacketOrder});

        int never = PartRegions.NEVER_HIDDEN;
        int[] shirt = regions.regions().get(1);
        Assertions.assertNotEquals(never, shirt[0]);
        Assertions.assertEquals(never, shirt[4]);
        Assertions.assertEquals(shirt[0], shirt[8]);
        for (int region : regions.regions().get(2)) {
            Assertions.assertEquals(never, region);
        }
        long jacketHides = regions.hidden(List.of(2));
        Assertions.assertNotEquals(0L, jacketHides & (1L << shirt[0]));
        // The shirt hides only the body
        Assertions.assertEquals(0L, regions.hidden(List.of(1)) & (1L << shirt[0]));

        PartRegions unordered = PartRegions.of(character(parts), base, wearable);
        Assertions.assertNull(unordered.regions().get(1));
    }

    /**
     * Past the most regions there can be, the least area's sets of covering parts merge into sets
     * of fewer of the same parts, so they hide less, never more.
     */
    @Test
    void testMerging() {
        final int coatPart = 100;
        final int extra = 5;
        Map<BitSet, Float> areas = new LinkedHashMap<>();
        BitSet coat = new BitSet();
        coat.set(coatPart);
        areas.put(coat, 10f);
        for (int i = 0; i < PartRegions.MAX_REGIONS + extra; ++i) {
            BitSet covering = new BitSet();
            covering.set(i);
            covering.set(coatPart);
            areas.put(covering, 1f + i);
        }
        Map<BitSet, BitSet> merged = PartRegions.merge(areas);

        Assertions.assertEquals(areas.size() - PartRegions.MAX_REGIONS, merged.size());
        for (Map.Entry<BitSet, BitSet> entry : merged.entrySet()) {
            // The smallest went, each into the coat alone, which they all hold
            Assertions.assertEquals(coat, entry.getValue());
            Assertions.assertTrue(entry.getKey().nextSetBit(0) <= extra);
        }
    }
}
