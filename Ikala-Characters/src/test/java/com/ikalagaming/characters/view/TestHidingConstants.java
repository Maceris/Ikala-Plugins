package com.ikalagaming.characters.view;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks that the part tools' pose test hides skin by the same numbers as {@link PartRegions}: it
 * counts the holes a garment would leave, so it is only right while they agree.
 */
class TestHidingConstants {
    /** The pose test's script, from the plugin's folder. */
    private static final String SCRIPT = "tools/partgen/blender/weight_layer.py";

    /** Each constant in the script, and what the plugin uses. */
    private static final Map<String, Float> SHARED =
            Map.of(
                    "HIDE_INSIDE", PartRegions.INSIDE,
                    "HIDE_REACH", PartRegions.REACH,
                    "CORNER_INSET", PartRegions.CORNER_INSET,
                    "LOOK_INSIDE", PartRegions.LOOK_INSIDE,
                    "LOOK_ANGLE", PartRegions.LOOK_ANGLE,
                    "LOOK_RAYS", (float) PartRegions.LOOK_RAYS,
                    "SEEN_RAYS", (float) PartRegions.SEEN_RAYS);

    /** Both have the same numbers. */
    @Test
    void testSameAsTheTools() throws IOException {
        // The plugin's folder, three above its source
        final Path source = Path.of(System.getProperty("ikala.mainSource"));
        final Path plugin = source.getParent().getParent().getParent();
        final String script = Files.readString(plugin.resolve(SCRIPT));
        SHARED.forEach(
                (name, value) -> {
                    final Matcher found =
                            Pattern.compile("^" + name + " = ([0-9.]+)\\s*$", Pattern.MULTILINE)
                                    .matcher(script);
                    assertTrue(found.find(), name + " isn't in " + SCRIPT);
                    assertEquals(value, Float.parseFloat(found.group(1)), name);
                });
    }
}
