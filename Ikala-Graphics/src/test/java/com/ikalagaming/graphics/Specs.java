package com.ikalagaming.graphics;

import com.ikalagaming.graphics.ui.spec.SpecLoader;
import com.ikalagaming.graphics.ui.spec.UiSpec;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

/** UI specs written out in tests. */
public final class Specs {

    private Specs() {}

    /**
     * Load a spec from text, as the file "test".
     *
     * @param yaml The spec.
     * @return The spec, loaded.
     */
    public static UiSpec of(String yaml) {
        return of(yaml, "test");
    }

    /**
     * Load a spec from text.
     *
     * @param yaml The spec.
     * @param source What messages call it.
     * @return The spec, loaded.
     */
    public static UiSpec of(String yaml, String source) {
        return SpecLoader.load(
                new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8)), source);
    }
}
