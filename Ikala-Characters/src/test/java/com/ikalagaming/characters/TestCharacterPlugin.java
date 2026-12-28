package com.ikalagaming.characters;

import com.ikalagaming.characters.registry.ContentSource;
import com.ikalagaming.event.EventManager;
import com.ikalagaming.plugins.PluginInfo;
import com.ikalagaming.plugins.PluginManager;
import com.ikalagaming.plugins.config.ConfigManager;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.file.Path;
import java.util.List;

/**
 * Tests for the {@link CharacterPlugin characters plugin}.
 *
 * @author Ches Burks
 */
class TestCharacterPlugin {
    /** A content folder entry whose folder isn't a valid path. */
    private static final String BAD_FOLDER = "goblinmod=mods/\0goblin";

    /** The plugin outside the plugin manager, which can be made to fail when asked its name. */
    private static class NamedPlugin extends CharacterPlugin {
        /** How many more times it gives its name before failing. */
        private int namesLeft = Integer.MAX_VALUE;

        @Override
        public String getName() {
            if (namesLeft-- <= 0) {
                throw new IllegalStateException("No name");
            }
            return PLUGIN_NAME;
        }
    }

    /** Set up before all the tests. */
    @BeforeAll
    static void setUpBeforeClass() {
        EventManager.getInstance();
        PluginManager.getInstance();
    }

    /** Tear down after all the tests. */
    @AfterAll
    static void tearDownAfterClass() {
        PluginManager.destroyInstance();
        EventManager.destroyInstance();
    }

    /** Content folder entries split into a namespace and folder, and bad ones are rejected. */
    @Test
    void testParseSource() {
        ContentSource source = CharacterPlugin.parseSource("goblinmod=mods/goblin/characters");
        Assertions.assertEquals("goblinmod", source.namespace());
        Assertions.assertEquals(Path.of("mods/goblin/characters"), source.root());
        Assertions.assertNull(CharacterPlugin.parseSource("no-folder"));
        Assertions.assertNull(CharacterPlugin.parseSource("=folder"));
        Assertions.assertNull(CharacterPlugin.parseSource("namespace="));
        // No system allows this in a path
        Assertions.assertNull(CharacterPlugin.parseSource(BAD_FOLDER));
    }

    /** A content folder that isn't a valid path is skipped, and the rest still load and bake. */
    @Test
    void testBadContentFolder() {
        NamedPlugin plugin = new NamedPlugin();
        ConfigManager.loadConfig(CharacterPlugin.PLUGIN_NAME)
                .set(CharacterPlugin.CONTENT_FOLDERS, List.of(BAD_FOLDER));
        try {
            plugin.reload();
            Assertions.assertTrue(plugin.getRegistry().size() > 0);
            Assertions.assertTrue(plugin.bake(false));
        } finally {
            ConfigManager.clearCache(CharacterPlugin.PLUGIN_NAME);
        }
    }

    /** A bake that fails before its thread starts, wherever that is, doesn't block later ones. */
    @Test
    void testFailedBakeDoesNotBlock() {
        // Its name is asked for to read the content folders, then to start the thread
        for (int before = 0; before < 2; ++before) {
            NamedPlugin plugin = new NamedPlugin();
            plugin.namesLeft = before;
            Assertions.assertThrows(IllegalStateException.class, () -> plugin.bake(false));
            plugin.namesLeft = Integer.MAX_VALUE;
            Assertions.assertTrue(plugin.bake(false), "Blocked by a failure after " + before);
        }
    }

    /** Content folders written back to the config read the same as they were written. */
    @Test
    void testEntryRoundTrip() {
        String written = "gen=art/characters gen";
        ContentSource source = CharacterPlugin.parseSource(written);
        Assertions.assertEquals(written, CharacterPlugin.entry(source));
    }

    /**
     * Test that the plugin.yml is valid and matches the plugin class, since a mismatch only shows
     * up when the plugin fails to load.
     *
     * @throws Exception If the plugin.yml can't be read or is invalid.
     */
    @Test
    void testPluginInfo() throws Exception {
        try (InputStream stream =
                CharacterPlugin.class.getClassLoader().getResourceAsStream("plugin.yml")) {
            Assertions.assertNotNull(stream);
            PluginInfo info = new PluginInfo(stream);
            Assertions.assertEquals(CharacterPlugin.PLUGIN_NAME, info.getName());
            Assertions.assertEquals(CharacterPlugin.class.getName(), info.getMainClass());
        }
    }
}
