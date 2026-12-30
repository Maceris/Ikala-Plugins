package com.ikalagaming.rpg.game;

import com.ikalagaming.localization.LocalizedStrings;

import lombok.NonNull;

/** Localized messages for this plugin, which tests also read without any plugin loaded. */
final class GameStrings {

    /** The messages. */
    private static final LocalizedStrings STRINGS =
            new LocalizedStrings("com.ikalagaming.rpg.game.strings", GameStrings.class);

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

    private GameStrings() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
