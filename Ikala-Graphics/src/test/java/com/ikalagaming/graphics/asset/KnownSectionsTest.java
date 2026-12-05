package com.ikalagaming.graphics.asset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Tests for the sections plugins register for tools that check content. */
class KnownSectionsTest {
    /** The plugin the test registers under. */
    private static final String PLUGIN = "Test-Plugin";

    /** A tag the test plugin registers. */
    private static final int PLUG = SectionTag.of("PLUG");

    /** A tag nobody registers. */
    private static final int GONE = SectionTag.of("GONE");

    /**
     * A file with one required section.
     *
     * @param tag Its tag.
     * @param version Its version.
     * @return The file.
     */
    private static ByteBuffer requiring(int tag, int version) {
        return new AssetWriter()
                .metadata(AssetMetadata.of("Test", "1"))
                .section(tag, version, true, ByteBuffer.wrap(new byte[] {1, 2, 3, 4}))
                .toBuffer()
                .order(ByteOrder.LITTLE_ENDIAN);
    }

    /** Registered sections are known until their plugin unregisters them. */
    @Test
    void testRegisterAndUnregister() {
        assertFalse(KnownSections.registered().isKnown(PLUG, 1));
        KnownSections.register(PLUGIN, KnownSections.graphics().with(PLUG, 1));
        try {
            KnownSections known = KnownSections.registered();
            assertTrue(known.isKnown(PLUG, 1));
            assertFalse(known.isKnown(PLUG, 2));
            assertTrue(
                    known.isKnown(MeshSection.TAG, MeshSection.VERSION),
                    "Graphics sections stay known");
        } finally {
            KnownSections.unregister(PLUGIN);
        }
        assertFalse(KnownSections.registered().isKnown(PLUG, 1));
    }

    /**
     * Against the registered sections, a required tag from a plugin that isn't loaded warns, but a
     * known tag at a version this reader can't read is still an error.
     */
    @Test
    void testUnloadedPluginsWarn() {
        KnownSections.register(PLUGIN, KnownSections.graphics().with(PLUG, 1));
        try {
            AssetValidator.Inspection unloaded =
                    AssetValidator.inspect(requiring(GONE, 1), KnownSections.registered());
            assertEquals(0, unloaded.count(AssetValidator.Severity.ERROR));
            assertEquals(1, unloaded.count(AssetValidator.Severity.WARNING));

            AssetValidator.Inspection newer =
                    AssetValidator.inspect(requiring(PLUG, 2), KnownSections.registered());
            assertEquals(1, newer.count(AssetValidator.Severity.ERROR));

            AssetValidator.Inspection strict =
                    AssetValidator.inspect(requiring(GONE, 1), KnownSections.graphics());
            assertEquals(1, strict.count(AssetValidator.Severity.ERROR));
        } finally {
            KnownSections.unregister(PLUGIN);
        }
    }
}
