package com.ikalagaming.graphics.asset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.List;

/** Tests for {@link SlotSection}. */
class SlotSectionTest {
    /** Slots with a name that isn't plain ASCII. */
    private static final List<SlotSection.Slot> SLOTS =
            List.of(
                    new SlotSection.Slot("frame", 0, 10),
                    new SlotSection.Slot("cushion", 10, 4),
                    new SlotSection.Slot("blätter", 14, 0));

    /** Slots come back as they went in, through a whole container. */
    @Test
    void testRoundTrip() {
        final ByteBuffer file =
                new AssetWriter()
                        .metadata(AssetMetadata.of("test", "1"))
                        .section(
                                SlotSection.TAG,
                                SlotSection.VERSION,
                                false,
                                SlotSection.encode(SLOTS))
                        .toBuffer();
        final Section section = AssetFile.read(file).section(SlotSection.TAG).orElseThrow();
        assertFalse(section.isRequired());
        assertEquals(SLOTS, SlotSection.decode(section));
    }

    /** Graphics knows the section, so the asset workbench and validator read it. */
    @Test
    void testKnown() {
        assertTrue(KnownSections.graphics().isKnown(SlotSection.TAG, SlotSection.VERSION));
    }

    /** A section cut short is an error, not a crash. */
    @Test
    void testCutShort() {
        final ByteBuffer whole = SlotSection.encode(SLOTS);
        final ByteBuffer cut = whole.slice(0, whole.limit() - 3);
        final Section section = new Section(SlotSection.TAG, SlotSection.VERSION, 0, cut);
        assertThrows(AssetFormatException.class, () -> SlotSection.decode(section));
    }

    /** Another section's tag or a later version is refused. */
    @Test
    void testWrongSection() {
        final ByteBuffer data = SlotSection.encode(SLOTS);
        assertThrows(
                AssetFormatException.class,
                () -> SlotSection.decode(new Section(MeshSection.TAG, 1, 0, data)));
        assertThrows(
                AssetFormatException.class,
                () -> SlotSection.decode(new Section(SlotSection.TAG, 2, 0, data)));
    }
}
