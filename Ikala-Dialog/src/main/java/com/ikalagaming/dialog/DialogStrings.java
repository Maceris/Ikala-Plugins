package com.ikalagaming.dialog;

import com.ikalagaming.localization.LocalizedStrings;

import lombok.NonNull;

/**
 * Localized messages for this plugin, which tools and tests also read without any plugin loaded.
 */
final class DialogStrings {

    /** The messages. */
    private static final LocalizedStrings STRINGS =
            new LocalizedStrings("com.ikalagaming.dialog.strings", DialogStrings.class);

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

    private DialogStrings() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
