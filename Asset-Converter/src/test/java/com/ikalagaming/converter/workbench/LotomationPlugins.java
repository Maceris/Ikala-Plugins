package com.ikalagaming.converter.workbench;

import com.ikalagaming.characters.bake.CharacterSections;
import com.ikalagaming.graphics.asset.KnownSections;

/**
 * Registers the sections of the plugins Lotomation's content uses, as loading them would, so checks
 * of that content know its files.
 */
final class LotomationPlugins {
    /** The name the characters plugin registers its sections under. */
    static final String CHARACTERS = "Ikala-Characters";

    private LotomationPlugins() {}

    /** Register the plugins' sections. */
    static void register() {
        KnownSections.register(CHARACTERS, CharacterSections.known());
    }

    /** Take the plugins' sections back out. */
    static void unregister() {
        KnownSections.unregister(CHARACTERS);
    }
}
