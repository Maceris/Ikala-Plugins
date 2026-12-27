package com.ikalagaming.rpg.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Tests versions and ranges of them. */
class VersionTest {

    /** Versions compare by number, not as text. */
    @Test
    void versionsCompareByNumber() {
        assertTrue(Version.parse("0.10").compareTo(Version.parse("0.9.9")) > 0);
        assertEquals(new Version(1, 2, 0), Version.parse("1.2"));
        assertEquals("1.2.0", Version.parse("1.2").toString());
    }

    /**
     * Text that isn't a version is refused.
     *
     * @param text The text.
     */
    @ParameterizedTest
    @ValueSource(strings = {"", "one", "1.", "1.2.3.4", "-1", "1.2-beta", "99999999999"})
    void badVersionsAreRefused(String text) {
        assertThrows(IllegalArgumentException.class, () -> Version.parse(text));
    }

    /** A version has to be within every limit. */
    @Test
    void rangesHaveLimits() {
        final VersionRange range = VersionRange.parse(">=0.1 <0.2");
        assertTrue(range.allows(Version.parse("0.1.0")));
        assertTrue(range.allows(Version.parse("0.1.99")));
        assertFalse(range.allows(Version.parse("0.2")));
        assertFalse(range.allows(Version.parse("0.0.9")));
        assertTrue(VersionRange.parse("1.2").allows(new Version(1, 2, 0)));
        assertFalse(VersionRange.parse(">1.2 <=1.4").allows(new Version(1, 2, 0)));
        assertThrows(IllegalArgumentException.class, () -> VersionRange.parse("about 2"));
    }
}
