package com.ikalagaming.textcommand;

import com.ikalagaming.localization.Localization;
import com.ikalagaming.util.SafeResourceLoader;

import lombok.NonNull;

import java.util.ResourceBundle;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Localized messages for this plugin. Tools and tests run without any plugin loaded, so the bundle
 * is loaded when first needed rather than by the plugin.
 */
final class TextStrings {

    /** The bundle the strings are in. */
    static final String BUNDLE_NAME = "com.ikalagaming.textcommand.strings";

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
    static String format(@NonNull String key, Object... args) {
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

    private TextStrings() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
