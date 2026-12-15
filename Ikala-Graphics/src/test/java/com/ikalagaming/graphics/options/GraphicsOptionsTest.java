package com.ikalagaming.graphics.options;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.GraphicsSettings;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/** Tests choosing, saving and loading graphics options. */
class GraphicsOptionsTest {

    /** The Graphics plugin's strings. */
    private static final String STRINGS = "/com/ikalagaming/graphics/strings.properties";

    /**
     * The index of a choice of an option.
     *
     * @param id The option.
     * @param key The choice's key.
     * @return The index.
     */
    private static int index(String id, String key) {
        for (GraphicsOptions.Option option : GraphicsOptions.OPTIONS) {
            if (option.id().equals(id)) {
                for (int i = 0; i < option.choices().size(); ++i) {
                    if (option.choices().get(i).key().equals(key)) {
                        return i;
                    }
                }
            }
        }
        throw new IllegalArgumentException(id + " " + key);
    }

    /** Every option shows the defaults' choice, and their ids are distinct. */
    @Test
    void defaultsAreChoices() {
        final GraphicsSettings settings = new GraphicsSettings();
        final Set<String> ids = new HashSet<>();
        for (GraphicsOptions.Option option : GraphicsOptions.OPTIONS) {
            assertTrue(ids.add(option.id()), option.id());
            assertTrue(option.selected(settings) >= 0, option.id());
        }
    }

    /** Every name the screen shows is in the strings. */
    @Test
    void labelsAreInStrings() throws IOException {
        final Properties strings = new Properties();
        try (InputStream in = GraphicsOptionsTest.class.getResourceAsStream(STRINGS)) {
            strings.load(in);
        }
        for (GraphicsOptions.Option option : GraphicsOptions.OPTIONS) {
            assertTrue(strings.containsKey(option.label()), option.label());
            for (GraphicsOptions.Choice choice : option.choices()) {
                assertTrue(strings.containsKey(choice.label()), choice.label());
            }
        }
    }

    /** A choice sets the settings and is saved; choosing the default again forgets it. */
    @Test
    void choicesApplyAndSave(@TempDir Path folder) {
        final Path file = folder.resolve("graphics.yml");
        final GraphicsOptions options = new GraphicsOptions(new GraphicsSettings());
        options.open(file);
        assertFalse(Files.exists(file));

        assertTrue(options.choose(GraphicsOptions.BLOOM, index(GraphicsOptions.BLOOM, "false")));
        assertTrue(
                options.choose(
                        GraphicsOptions.POINT_SHADOWS,
                        index(GraphicsOptions.POINT_SHADOWS, "low")));
        assertTrue(
                options.choose(
                        GraphicsOptions.FRAME_RATE, index(GraphicsOptions.FRAME_RATE, "60")));
        assertFalse(options.settings().bloom);
        assertEquals(2, options.settings().pointShadowBudget);
        assertEquals(60, options.settings().targetFPS);
        assertEquals(
                Map.of(
                        GraphicsOptions.BLOOM,
                        "false",
                        GraphicsOptions.POINT_SHADOWS,
                        "low",
                        GraphicsOptions.FRAME_RATE,
                        "60"),
                options.chosen());

        final GraphicsSettings fresh = new GraphicsSettings();
        new GraphicsOptions(fresh).open(file);
        assertFalse(fresh.bloom);
        assertEquals(2, fresh.pointShadowBudget);
        assertEquals(60, fresh.targetFPS);

        assertTrue(options.choose(GraphicsOptions.BLOOM, index(GraphicsOptions.BLOOM, "true")));
        assertFalse(options.chosen().containsKey(GraphicsOptions.BLOOM));
        options.resetAll();
        assertTrue(options.chosen().isEmpty());
        assertEquals(8, options.settings().pointShadowBudget);
        assertEquals(0, options.settings().targetFPS);
    }

    /** Hand edited files: booleans and quoted text both read, unknown choices are skipped. */
    @Test
    void readsHandEdits(@TempDir Path folder) throws IOException {
        final Path file = folder.resolve("graphics.yml");
        Files.writeString(
                file,
                """
                options:
                  bloom: false
                  anti-aliasing: 'false'
                  point-shadows: lots
                  unknown-option: true
                """,
                StandardCharsets.UTF_8);
        final GraphicsSettings settings = new GraphicsSettings();
        final GraphicsOptions options = new GraphicsOptions(settings);
        options.open(file);
        assertFalse(settings.bloom);
        assertFalse(settings.taa);
        assertEquals(8, settings.pointShadowBudget);
        assertEquals(
                Map.of(GraphicsOptions.BLOOM, "false", GraphicsOptions.ANTI_ALIASING, "false"),
                options.chosen());
    }

    /** Unknown options and out of range choices are refused. */
    @Test
    void refusesUnknown() {
        final GraphicsOptions options = new GraphicsOptions(new GraphicsSettings());
        assertFalse(options.choose("unknown", 0));
        assertFalse(options.choose(GraphicsOptions.BLOOM, 5));
        assertFalse(options.choose(GraphicsOptions.BLOOM, -1));
        assertTrue(options.chosen().isEmpty());
    }

    /**
     * Choices only some devices have, as Ultra without hardware ray tracing (no renderer here),
     * aren't offered or chosen, and the screen's indices skip them.
     */
    @Test
    void unavailableChoicesHidden() {
        final GraphicsOptions.Option quality =
                GraphicsOptions.OPTIONS.stream()
                        .filter(option -> GraphicsOptions.QUALITY.equals(option.id()))
                        .findFirst()
                        .orElseThrow();
        final int all = quality.choices().size();
        assertEquals(all - 1, quality.offered().size());
        assertTrue(
                quality.offered().stream()
                        .noneMatch(choice -> GraphicsOptions.ULTRA.equals(choice.key())));
        final GraphicsOptions options = new GraphicsOptions(new GraphicsSettings());
        assertFalse(options.choose(GraphicsOptions.QUALITY, all - 1));
        assertTrue(options.chosen().isEmpty());
    }
}
