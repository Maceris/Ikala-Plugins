package com.ikalagaming.factory;

import com.ikalagaming.localization.LocalizedStrings;
import com.ikalagaming.util.SafeResourceLoader;

import lombok.NonNull;

import java.util.ResourceBundle;

/**
 * Localized messages for this plugin, which tools and tests also read without any plugin loaded.
 */
public final class FactoryStrings {

    /** The messages. */
    private static final LocalizedStrings STRINGS =
            new LocalizedStrings("com.ikalagaming.factory.strings", FactoryStrings.class);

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

    /**
     * The bundle to read messages from, for code that passes a bundle to {@link SafeResourceLoader}
     * itself.
     *
     * @return The bundle.
     */
    public static ResourceBundle bundle() {
        return STRINGS.bundle();
    }

    private FactoryStrings() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
