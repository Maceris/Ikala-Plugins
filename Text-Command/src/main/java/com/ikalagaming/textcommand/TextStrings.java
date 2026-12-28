package com.ikalagaming.textcommand;

import com.ikalagaming.localization.LocalizedStrings;

import lombok.NonNull;

/**
 * Localized messages for this plugin, which tools and tests also read without any plugin loaded.
 */
final class TextStrings {

    /** The messages. */
    private static final LocalizedStrings STRINGS =
            new LocalizedStrings("com.ikalagaming.textcommand.strings", TextStrings.class);

    /**
     * A message, with its {} placeholders filled in.
     *
     * @param key The message key.
     * @param args The values for the placeholders.
     * @return The message.
     */
    static String format(@NonNull String key, Object... args) {
        return STRINGS.format(key, args);
    }

    private TextStrings() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
