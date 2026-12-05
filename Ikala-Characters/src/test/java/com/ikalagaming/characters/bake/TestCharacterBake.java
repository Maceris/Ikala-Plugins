package com.ikalagaming.characters.bake;

import com.ikalagaming.characters.gltf.ImportedCharacter;
import com.ikalagaming.characters.pose.Clip;
import com.ikalagaming.characters.registry.BuiltInContent;
import com.ikalagaming.characters.registry.CharacterLoader;
import com.ikalagaming.characters.registry.CharacterRegistry;
import com.ikalagaming.characters.registry.ContentSource;
import com.ikalagaming.characters.view.CharacterFiles;
import com.ikalagaming.graphics.asset.AssetFile;
import com.ikalagaming.graphics.asset.AssetMetadata;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Map;

/**
 * Tests for baking characters into .ika files and reading them back.
 *
 * @author Ches Burks
 */
class TestCharacterBake {
    /** The test art, which isn't in git. */
    private static final Path TEST_CONTENT =
            Path.of("../../Ikala-Asset-Editor/test_content/characters");

    /** A body with meshes, materials and clips. */
    private static final Path MANNEQUIN = TEST_CONTENT.resolve("mannequin/male.glb");

    /** A generated hat with images and tint masks. */
    private static final Path HAT =
            Path.of(
                    "../../Ikala-Asset-Editor/test_content/characters_gen/accessory/adventurer_hat.glb");

    /** Builds go back to reading glTF files after each test. */
    @AfterEach
    void readRaw() {
        CharacterFiles.setReadBaked(false);
    }

    /**
     * The built-in definitions, which have the biped rig.
     *
     * @return The registry.
     * @throws IOException If they can't be read.
     */
    private static CharacterRegistry builtIn() throws IOException {
        Assumptions.assumeTrue(Files.exists(MANNEQUIN), "No mannequin");
        CharacterLoader.Result result = BuiltInContent.loadWith(List.of());
        return result.registry();
    }

    /**
     * Check two characters hold the same data.
     *
     * @param expected What was written.
     * @param actual What was read.
     */
    private static void assertSame(ImportedCharacter expected, ImportedCharacter actual) {
        Assertions.assertEquals(expected.name(), actual.name());
        Assertions.assertEquals(expected.rig().id(), actual.rig().id());
        Assertions.assertEquals(expected.rig().bones().size(), actual.rig().bones().size());
        for (int b = 0; b < expected.rig().bones().size(); ++b) {
            var want = expected.rig().bones().get(b);
            var got = actual.rig().bones().get(b);
            Assertions.assertEquals(want.name(), got.name());
            Assertions.assertEquals(want.parent(), got.parent());
            Assertions.assertEquals(want.kind(), got.kind());
            Assertions.assertEquals(
                    expected.rest().get(want.name()).translation(),
                    actual.rest().get(got.name()).translation());
            Assertions.assertEquals(
                    expected.rest().get(want.name()).rotation(),
                    actual.rest().get(got.name()).rotation());
        }
        Assertions.assertEquals(expected.parts().size(), actual.parts().size());
        for (int p = 0; p < expected.parts().size(); ++p) {
            ImportedCharacter.Part want = expected.parts().get(p);
            ImportedCharacter.Part got = actual.parts().get(p);
            Assertions.assertEquals(want.name(), got.name());
            Assertions.assertArrayEquals(want.vertices(), got.vertices());
            Assertions.assertArrayEquals(want.joints(), got.joints());
            Assertions.assertArrayEquals(want.weights(), got.weights());
            Assertions.assertArrayEquals(want.indices(), got.indices());
            Assertions.assertEquals(want.material(), got.material());
            Assertions.assertEquals(want.min(), got.min());
            Assertions.assertEquals(want.max(), got.max());
            Assertions.assertEquals(want.formTargets().keySet(), got.formTargets().keySet());
            want.formTargets()
                    .forEach(
                            (slot, moves) ->
                                    Assertions.assertArrayEquals(
                                            moves, got.formTargets().get(slot)));
        }
        Assertions.assertEquals(expected.materials().size(), actual.materials().size());
        for (int m = 0; m < expected.materials().size(); ++m) {
            ImportedCharacter.MaterialData want = expected.materials().get(m);
            ImportedCharacter.MaterialData got = actual.materials().get(m);
            Assertions.assertEquals(want.name(), got.name());
            Assertions.assertArrayEquals(want.baseColor(), got.baseColor());
            Assertions.assertEquals(want.image(), got.image());
            Assertions.assertEquals(want.metallic(), got.metallic());
            Assertions.assertEquals(want.roughness(), got.roughness());
            Assertions.assertEquals(want.tintMask(), got.tintMask());
            Assertions.assertEquals(want.normalImage(), got.normalImage());
            Assertions.assertEquals(want.ormImage(), got.ormImage());
            Assertions.assertEquals(want.packedOcclusion(), got.packedOcclusion());
            Assertions.assertEquals(want.emissiveImage(), got.emissiveImage());
            Assertions.assertArrayEquals(want.emissive(), got.emissive());
        }
        Assertions.assertEquals(expected.images().size(), actual.images().size());
        for (int i = 0; i < expected.images().size(); ++i) {
            Assertions.assertEquals(expected.images().get(i).name(), actual.images().get(i).name());
            Assertions.assertEquals(
                    expected.images().get(i).mimeType(), actual.images().get(i).mimeType());
            Assertions.assertArrayEquals(
                    expected.images().get(i).bytes(), actual.images().get(i).bytes());
        }
        Assertions.assertEquals(expected.clips().size(), actual.clips().size());
        for (int c = 0; c < expected.clips().size(); ++c) {
            ImportedCharacter.ClipData want = expected.clips().get(c);
            ImportedCharacter.ClipData got = actual.clips().get(c);
            Assertions.assertEquals(want.name(), got.name());
            Assertions.assertEquals(want.duration(), got.duration());
            Assertions.assertEquals(want.looping(), got.looping());
            Assertions.assertEquals(want.rotations().size(), got.rotations().size());
            for (int t = 0; t < want.rotations().size(); ++t) {
                Clip.RotationTrack track = want.rotations().get(t);
                Assertions.assertEquals(track.bone(), got.rotations().get(t).bone());
                Assertions.assertArrayEquals(track.times(), got.rotations().get(t).times());
                Assertions.assertArrayEquals(track.rotations(), got.rotations().get(t).rotations());
            }
            Assertions.assertEquals(want.translations().size(), got.translations().size());
            for (int t = 0; t < want.translations().size(); ++t) {
                Clip.TranslationTrack track = want.translations().get(t);
                Assertions.assertEquals(track.bone(), got.translations().get(t).bone());
                Assertions.assertArrayEquals(track.times(), got.translations().get(t).times());
                Assertions.assertArrayEquals(
                        track.translations(), got.translations().get(t).translations());
            }
        }
    }

    /**
     * A character written as sections reads back the same.
     *
     * @param file Its glTF file.
     * @param registry The loaded definitions.
     * @return The character.
     * @throws IOException If the file can't be read.
     */
    private static ImportedCharacter roundTrip(Path file, CharacterRegistry registry)
            throws IOException {
        ImportedCharacter placed = CharacterFiles.place(file, registry).character();
        ImportedCharacter read =
                CharacterSections.decode(
                        AssetFile.read(
                                CharacterSections.encode(placed, AssetMetadata.of("test", "1"))
                                        .toBuffer(),
                                CharacterSections.known()));
        assertSame(placed, read);
        return placed;
    }

    /** Meshes, clips, images and tint masks written as sections read back the same. */
    @Test
    void testRoundTrip() throws IOException {
        CharacterRegistry registry = builtIn();
        ImportedCharacter body = roundTrip(MANNEQUIN, registry);
        Assertions.assertFalse(body.clips().isEmpty(), "The mannequin has clips");
        Assumptions.assumeTrue(Files.exists(HAT), "No generated hat");
        ImportedCharacter hat = roundTrip(HAT, registry);
        Assertions.assertFalse(hat.images().isEmpty(), "The hat has images");
        Assertions.assertTrue(
                hat.materials().stream().anyMatch(m -> m.tintMask() >= 0), "The hat has a mask");
    }

    /**
     * Baking writes x.ika beside x.glb, leaves it alone while it is current, and builds that read
     * baked files read it, the same as the glTF file.
     */
    @Test
    void testBake(@TempDir Path folder) throws IOException {
        CharacterRegistry registry = builtIn();
        Path source = folder.resolve("body/male.glb");
        Files.createDirectories(source.getParent());
        Files.copy(MANNEQUIN, source);
        List<ContentSource> sources = List.of(new ContentSource("test", folder, "test"));

        CharacterBake.Result first = CharacterBake.bake(sources, registry, false);
        Assertions.assertEquals(1, first.baked(), first.toString());
        Path baked = folder.resolve("body/male.ika");
        Assertions.assertTrue(Files.isRegularFile(baked));
        Assertions.assertEquals(baked, CharacterBake.bakedFile(source));

        CharacterBake.Result again = CharacterBake.bake(sources, registry, false);
        Assertions.assertEquals(0, again.baked());
        Assertions.assertEquals(1, again.current());
        Assertions.assertEquals(
                CharacterBake.Outcome.BAKED, CharacterBake.bake(source, registry, true));

        ImportedCharacter raw = CharacterFiles.readAny(source, registry);
        CharacterFiles.setReadBaked(true);
        assertSame(raw, CharacterFiles.readAny(source, registry));
        assertSame(raw, CharacterFiles.readHeld(source, registry));
    }

    /**
     * A baked file is stale when its source changed after it, but not when only the source's time
     * moved, as a checkout writes files in any order.
     */
    @Test
    void testStaleness(@TempDir Path folder) throws IOException {
        CharacterRegistry registry = builtIn();
        Path source = folder.resolve("male.glb");
        Files.copy(MANNEQUIN, source);
        CharacterBake.bake(source, registry, false);
        Path baked = CharacterBake.bakedFile(source);
        Files.setLastModifiedTime(baked, FileTime.fromMillis(1_000_000));
        Assertions.assertNull(stale(source, baked, registry), "Same bytes, newer time");

        byte[] bytes = Files.readAllBytes(source);
        bytes[bytes.length - 1] ^= 1;
        Files.write(source, bytes);
        Assertions.assertNotNull(stale(source, baked, registry), "Changed source");
        CharacterBake.bake(source, registry, false);
        Assertions.assertNull(stale(source, baked, registry), "Baked again");
    }

    /**
     * Why a baked file is stale, as loading it checks.
     *
     * @param source The glTF file.
     * @param baked The baked file.
     * @param registry The loaded definitions.
     * @return Why, or null.
     * @throws IOException If a file can't be read.
     */
    private static String stale(Path source, Path baked, CharacterRegistry registry)
            throws IOException {
        AssetMetadata metadata = AssetFile.open(baked, CharacterSections.known()).metadata();
        return CharacterFiles.staleness(source, baked, metadata, registry);
    }

    /** A build that reads baked files fails on a glTF file that isn't baked or a damaged one. */
    @Test
    void testUnbakedAndDamaged(@TempDir Path folder) throws IOException {
        CharacterRegistry registry = builtIn();
        Path source = folder.resolve("male.glb");
        Files.copy(MANNEQUIN, source);
        CharacterFiles.setReadBaked(true);
        IOException unbaked =
                Assertions.assertThrows(
                        IOException.class, () -> CharacterFiles.readAny(source, registry));
        Assertions.assertTrue(unbaked.getMessage().contains("isn't baked"), unbaked.getMessage());

        CharacterBake.bake(source, registry, false);
        Path baked = CharacterBake.bakedFile(source);
        byte[] bytes = Files.readAllBytes(baked);
        Files.write(baked, java.util.Arrays.copyOf(bytes, bytes.length / 2));
        Assertions.assertThrows(IOException.class, () -> CharacterFiles.readAny(source, registry));
        // A damaged file isn't current, so the next bake writes it again
        Assertions.assertEquals(
                CharacterBake.Outcome.BAKED, CharacterBake.bake(source, registry, false));
    }

    /** A mesh damaged inside is named for what is wrong, so decoding can leave it out. */
    @Test
    void testDamage() {
        int[] joints = {0, 1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0};
        float[] weights = {1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0};
        int[] triangle = {0, 1, 2};
        Assertions.assertNull(CharacterSections.damage(3, joints, weights, triangle, Map.of(), 2));
        Assertions.assertNotNull(
                CharacterSections.damage(3, joints, weights, new int[] {0, 1, 3}, Map.of(), 2));
        Assertions.assertNotNull(
                CharacterSections.damage(3, joints, weights, new int[] {0, 1}, Map.of(), 2));
        Assertions.assertNotNull(
                CharacterSections.damage(3, joints, weights, triangle, Map.of(), 1),
                "joint 1 is past a rig of one bone");
        float[] negative = weights.clone();
        negative[0] = -0.5f;
        Assertions.assertNotNull(
                CharacterSections.damage(3, joints, negative, triangle, Map.of(), 2));
        float[] notANumber = weights.clone();
        notANumber[4] = Float.NaN;
        Assertions.assertNotNull(
                CharacterSections.damage(3, joints, notANumber, triangle, Map.of(), 2));
        Assertions.assertNotNull(
                CharacterSections.damage(
                        3, joints, weights, triangle, Map.of("torso", new float[6]), 2));
        Assertions.assertNull(
                CharacterSections.damage(
                        3, joints, weights, triangle, Map.of("torso", new float[9]), 2));
    }
}
