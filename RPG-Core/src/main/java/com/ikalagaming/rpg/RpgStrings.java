package com.ikalagaming.rpg;

import com.ikalagaming.localization.Localization;
import com.ikalagaming.util.SafeResourceLoader;

import lombok.NonNull;

import java.util.ResourceBundle;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Localized messages for this plugin. The pack command and tests run without any plugin loaded, so
 * the bundle is loaded when first needed rather than by the plugin.
 */
public final class RpgStrings {

    /** The bundle the strings are in. */
    static final String BUNDLE_NAME = "com.ikalagaming.rpg.strings";

    /** Guards {@link #bundle}. */
    private static final ReentrantLock LOCK = new ReentrantLock();

    /** The bundle, once something needed it. */
    private static ResourceBundle bundle;

    /**
     * A message, with its {} placeholders filled in.
     *
     * @param key The message key.
     * @param args The values for the placeholders.
     * @return The message.
     */
    public static String format(@NonNull String key, Object... args) {
        LOCK.lock();
        try {
            if (bundle == null) {
                bundle = ResourceBundle.getBundle(BUNDLE_NAME, Localization.getLocale());
            }
            return SafeResourceLoader.getStringFormatted(key, bundle, args);
        } finally {
            LOCK.unlock();
        }
    }

    private RpgStrings() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
