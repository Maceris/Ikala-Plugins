package com.ikalagaming.rpg;

import com.ikalagaming.localization.LocalizedStrings;

import lombok.NonNull;

/**
 * Localized messages for this plugin, which the pack command and tests also read without any plugin
 * loaded.
 */
public final class RpgStrings {

    /** The messages. */
    private static final LocalizedStrings STRINGS =
            new LocalizedStrings("com.ikalagaming.rpg.strings", RpgStrings.class);

    /**
     * A message, with its {} placeholders filled in.
     *
     * @param key The message key.
     * @param args The values for the placeholders.
     * @return The message.
     */
    public static String format(@NonNull String key, Object... args) {
        return STRINGS.format(key, args);
    }

    private RpgStrings() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
