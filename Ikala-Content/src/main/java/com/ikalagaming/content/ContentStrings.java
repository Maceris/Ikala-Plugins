package com.ikalagaming.content;

import com.ikalagaming.localization.Localization;
import com.ikalagaming.util.SafeResourceLoader;

import lombok.NonNull;

import java.util.ResourceBundle;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Localized messages for this plugin. Tools and tests read content without any plugin loaded, so
 * the bundle is loaded when first needed rather than by the plugin.
 */
public final class ContentStrings {

    /** The bundle the strings are in. */
    private static final String BUNDLE_NAME = "com.ikalagaming.content.strings";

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
        return SafeResourceLoader.getStringFormatted(key, bundle(), args);
    }

    /**
     * The bundle to read messages from, for code that passes a bundle to {@link SafeResourceLoader}
     * itself.
     *
     * @return The bundle.
     */
    public static ResourceBundle bundle() {
        LOCK.lock();
        try {
            if (bundle == null) {
                bundle = ResourceBundle.getBundle(BUNDLE_NAME, Localization.getLocale());
            }
            return bundle;
        } finally {
            LOCK.unlock();
        }
    }

    private ContentStrings() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
