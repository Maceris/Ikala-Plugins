package com.ikalagaming.graphics.asset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.graph.Material;

import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.util.stream.Stream;

/** Tests for material sections and their text form. */
class MaterialSectionTest {

    /**
     * A material with every value set to something other than its default.
     *
     * @return The material.
     */
    private static Material everything() {
        final Material material = new Material();
        material.setTransparency(Material.Transparency.CUTOUT);
        material.getBaseColor().set(0.1f, 0.2f, 0.3f, 0.4f);
        material.getEmissive().set(5, 6, 7);
        material.setAnisotropic(0.11f);
        material.setClearcoat(0.12f);
        material.setClearcoatGloss(0.13f);
        material.setMetallic(0.14f);
        material.setRoughness(0.15f);
        material.setSheen(0.16f);
        material.setSheenTint(0.17f);
        material.setSpecular(0.18f);
        material.setSpecularTint(0.19f);
        material.setSubsurface(0.2f);
        material.setNormalGreenDown(true);
        material.setTriplanar(true);
        material.setFiber(true);
        material.getPressedTint().set(0.21f, 0.22f, 0.23f);
        material.setPressedSmoothing(0.24f);
        material.setPressedDepth(0.25f);
        material.setGlint(0.26f);
        material.setGlintDensity(27_000f);
        material.setFurLength(0.028f);
        material.setFurDensity(300f);
        material.setFurThickness(0.29f);
        material.setFurLean(0.3f);
        material.getFurRootTint().set(0.31f, 0.32f, 0.33f);
        return material;
    }

    /** The names used with {@link #everything()}. */
    private static final MaterialSection.Textures NAMES =
            new MaterialSection.Textures(
                    "color.png", null, "../maps/ä orm.png", "glow.png", "fur.png");

    /** The bytes the fur map's name takes in a section: its length, then the name. */
    private static final int FUR_NAME_BYTES = Integer.BYTES + "fur.png".length();

    /**
     * Set a material's fur to the defaults, as a section written before fur reads.
     *
     * @param material The material.
     */
    private static void noFur(Material material) {
        final Material plain = new Material();
        material.setFurLength(plain.getFurLength());
        material.setFurDensity(plain.getFurDensity());
        material.setFurThickness(plain.getFurThickness());
        material.setFurLean(plain.getFurLean());
        material.getFurRootTint().set(plain.getFurRootTint());
    }

    /**
     * Check two materials hold the same values.
     *
     * @param expected What they should be.
     * @param actual What they are.
     */
    private static void assertSame(Material expected, Material actual) {
        assertEquals(expected.getTransparency(), actual.getTransparency());
        assertEquals(expected.getBaseColor(), actual.getBaseColor());
        assertEquals(expected.getEmissive(), actual.getEmissive());
        assertEquals(expected.getAnisotropic(), actual.getAnisotropic());
        assertEquals(expected.getClearcoat(), actual.getClearcoat());
        assertEquals(expected.getClearcoatGloss(), actual.getClearcoatGloss());
        assertEquals(expected.getMetallic(), actual.getMetallic());
        assertEquals(expected.getRoughness(), actual.getRoughness());
        assertEquals(expected.getSheen(), actual.getSheen());
        assertEquals(expected.getSheenTint(), actual.getSheenTint());
        assertEquals(expected.getSpecular(), actual.getSpecular());
        assertEquals(expected.getSpecularTint(), actual.getSpecularTint());
        assertEquals(expected.getSubsurface(), actual.getSubsurface());
        assertEquals(expected.isNormalGreenDown(), actual.isNormalGreenDown());
        assertEquals(expected.isPackedOcclusion(), actual.isPackedOcclusion());
        assertEquals(expected.isTriplanar(), actual.isTriplanar());
        assertEquals(expected.isFiber(), actual.isFiber());
        assertEquals(expected.getPressedTint(), actual.getPressedTint());
        assertEquals(expected.getPressedSmoothing(), actual.getPressedSmoothing());
        assertEquals(expected.getPressedDepth(), actual.getPressedDepth());
        assertEquals(expected.getGlint(), actual.getGlint());
        assertEquals(expected.getGlintDensity(), actual.getGlintDensity());
        assertEquals(expected.getFurLength(), actual.getFurLength());
        assertEquals(expected.getFurDensity(), actual.getFurDensity());
        assertEquals(expected.getFurThickness(), actual.getFurThickness());
        assertEquals(expected.getFurLean(), actual.getFurLean());
        assertEquals(expected.getFurRootTint(), actual.getFurRootTint());
    }

    /** Every value and name comes back from a file as it went in. */
    @Test
    void testFileRoundTrip() {
        final ByteBuffer bytes =
                MaterialSection.file(everything(), NAMES, AssetMetadata.of("test", "1"));
        final MaterialSection.Stored read = MaterialSection.read(AssetFile.read(bytes));
        assertSame(everything(), read.material());
        assertEquals(NAMES, read.textures());
    }

    /** Text holds the same as the binary form, both ways, byte for byte. */
    @Test
    void testTextRoundTrip() {
        final String text = MaterialText.write(everything(), NAMES);
        final MaterialSection.Stored read = MaterialText.read(text);
        assertSame(everything(), read.material());
        assertEquals(NAMES, read.textures());
        assertEquals(text, MaterialText.write(read.material(), read.textures()));
        assertEquals(
                MaterialSection.encode(everything(), NAMES),
                MaterialSection.encode(read.material(), read.textures()));
    }

    /** Numbers are written short, as typed. */
    @Test
    void testShortNumbers() {
        final Material material = MaterialText.defaults();
        material.setRoughness(0.8f);
        final String text = MaterialText.write(material, MaterialSection.Textures.NONE);
        assertTrue(text.contains("roughness: 0.8\n"), text);
        assertTrue(text.contains("baseColor: [1, 1, 1, 1]\n"), text);
        assertTrue(!text.contains("textures"), text);
    }

    /** Missing keys take the defaults: a matte non-metal reflecting 4%. */
    @Test
    void testDefaults() {
        final MaterialSection.Stored read = MaterialText.read("roughness: 0.3\n");
        final Material expected = MaterialText.defaults();
        expected.setRoughness(0.3f);
        assertSame(expected, read.material());
        assertEquals(0.5f, read.material().getSpecular());
        assertNull(read.textures().baseColor());
        assertSame(MaterialText.defaults(), MaterialText.read("").material());
    }

    /**
     * Unknown keys, values of the wrong kind and text that isn't a map are refused.
     *
     * @param text The material text.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "rough: 1",
                "roughness: high",
                "baseColor: [1, 1]",
                "transparency: glass",
                "textures: {bump: a}",
                "- a list",
                "a: [unclosed"
            })
    void testBadText(String text) {
        assertThrows(AssetFormatException.class, () -> MaterialText.read(text));
    }

    /** A record from a later version, with more fields, still reads. */
    @Test
    void testLongerRecord() {
        final ByteBuffer encoded = MaterialSection.encode(everything(), NAMES);
        final ByteBuffer longer =
                ByteBuffer.allocate(encoded.remaining() + 8)
                        .order(java.nio.ByteOrder.LITTLE_ENDIAN);
        longer.putInt(MaterialSection.RECORD_SIZE + 8);
        longer.put(encoded.slice(4, MaterialSection.RECORD_SIZE - 4));
        longer.putLong(0);
        longer.put(
                encoded.slice(
                        MaterialSection.RECORD_SIZE,
                        encoded.limit() - MaterialSection.RECORD_SIZE));
        final MaterialSection.Stored read =
                MaterialSection.decode(
                        new Section(
                                MaterialSection.TAG, MaterialSection.VERSION, 1, longer.flip()));
        assertSame(everything(), read.material());
        assertEquals(NAMES, read.textures());
    }

    /**
     * A record written before the pressed look and glints, which ends after subsurface, reads with
     * their defaults.
     */
    @Test
    void testFirstRecord() {
        final ByteBuffer encoded = MaterialSection.encode(everything(), NAMES);
        final int names = encoded.limit() - MaterialSection.RECORD_SIZE;
        final ByteBuffer first =
                ByteBuffer.allocate(MaterialSection.FIRST_RECORD_SIZE + names)
                        .order(java.nio.ByteOrder.LITTLE_ENDIAN);
        first.putInt(MaterialSection.FIRST_RECORD_SIZE);
        first.put(encoded.slice(4, MaterialSection.FIRST_RECORD_SIZE - 4));
        first.put(encoded.slice(MaterialSection.RECORD_SIZE, names));
        final MaterialSection.Stored read =
                MaterialSection.decode(
                        new Section(MaterialSection.TAG, MaterialSection.VERSION, 1, first.flip()));
        final Material expected = everything();
        final Material plain = new Material();
        expected.getPressedTint().set(plain.getPressedTint());
        expected.setPressedSmoothing(plain.getPressedSmoothing());
        expected.setPressedDepth(plain.getPressedDepth());
        expected.setGlint(plain.getGlint());
        expected.setGlintDensity(plain.getGlintDensity());
        noFur(expected);
        assertSame(expected, read.material());
        assertEquals(NAMES, read.textures());
    }

    /**
     * A section written before fur, whose record ends after glint density and which names four
     * textures, reads with no fur and no fur map.
     */
    @Test
    void testBeforeFur() {
        final ByteBuffer encoded = MaterialSection.encode(everything(), NAMES);
        final int names = encoded.limit() - MaterialSection.RECORD_SIZE - FUR_NAME_BYTES;
        final ByteBuffer before =
                ByteBuffer.allocate(MaterialSection.SECOND_RECORD_SIZE + names)
                        .order(java.nio.ByteOrder.LITTLE_ENDIAN);
        before.putInt(MaterialSection.SECOND_RECORD_SIZE);
        before.put(encoded.slice(4, MaterialSection.SECOND_RECORD_SIZE - 4));
        before.put(encoded.slice(MaterialSection.RECORD_SIZE, names));
        final MaterialSection.Stored read =
                MaterialSection.decode(
                        new Section(
                                MaterialSection.TAG, MaterialSection.VERSION, 1, before.flip()));
        final Material expected = everything();
        noFur(expected);
        assertSame(expected, read.material());
        assertEquals(
                new MaterialSection.Textures(
                        NAMES.baseColor(), NAMES.normal(), NAMES.packed(), NAMES.emissive()),
                read.textures());
    }

    /**
     * Sections that are wrong in one way each: cut short, from a later version, or not a material.
     *
     * @return The sections, named.
     */
    static Stream<Named<Section>> badSections() {
        final ByteBuffer encoded = MaterialSection.encode(everything(), NAMES);
        return Stream.of(
                Named.of(
                        "Cut short",
                        new Section(
                                MaterialSection.TAG,
                                MaterialSection.VERSION,
                                1,
                                encoded.slice(0, encoded.limit() - 3))),
                Named.of(
                        "A later version",
                        new Section(
                                MaterialSection.TAG,
                                MaterialSection.VERSION + 1,
                                1,
                                encoded.duplicate())),
                Named.of("Not a material", new Section(MeshSection.TAG, 1, 1, encoded)));
    }

    /**
     * Cut short or unknown sections are errors.
     *
     * @param section The section.
     */
    @ParameterizedTest
    @MethodSource("badSections")
    void testBadSection(Section section) {
        assertThrows(AssetFormatException.class, () -> MaterialSection.decode(section));
    }
}
