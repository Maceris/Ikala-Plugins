package com.ikalagaming.characters;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ikalagaming.characters.editor.CharacterEditor;
import com.ikalagaming.characters.registry.ContentSource;
import com.ikalagaming.event.EventManager;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.plugins.PluginInfo;
import com.ikalagaming.plugins.PluginManager;
import com.ikalagaming.plugins.PluginThreads;
import com.ikalagaming.plugins.config.ConfigManager;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Tests for the {@link CharacterPlugin characters plugin}.
 *
 * @author Ches Burks
 */
class TestCharacterPlugin {
    /** A content folder entry whose folder isn't a valid path. */
    private static final String BAD_FOLDER = "goblinmod=mods/\0goblin";

    /** How long a bake may take, in seconds. */
    private static final int BAKE_SECONDS = 60;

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

    /**
     * Run something that starts bakes, and wait for those to end, so none is left running while
     * later tests change what it reads.
     *
     * @param action What to run.
     * @throws InterruptedException If the test is stopped.
     */
    private static void withBakes(Runnable action) throws InterruptedException {
        final List<Thread> bakes = new ArrayList<>();
        try (MockedStatic<PluginThreads> threads =
                mockStatic(PluginThreads.class, CALLS_REAL_METHODS)) {
            threads.when(() -> PluginThreads.thread(any(), any(), any()))
                    .thenAnswer(
                            call -> {
                                final Thread bake = new Thread(call.<Runnable>getArgument(2));
                                bakes.add(bake);
                                return bake;
                            });
            action.run();
        }
        Assertions.assertFalse(bakes.isEmpty(), "Nothing was baked");
        for (Thread bake : bakes) {
            Assertions.assertTrue(
                    bake.join(Duration.ofSeconds(BAKE_SECONDS)), "The bake didn't end");
        }
    }

    /** A content folder that isn't a valid path is skipped, and the rest still load and bake. */
    @Test
    void testBadContentFolder() throws InterruptedException {
        NamedPlugin plugin = new NamedPlugin();
        ConfigManager.loadConfig(CharacterPlugin.PLUGIN_NAME)
                .set(CharacterPlugin.CONTENT_FOLDERS, List.of(BAD_FOLDER));
        try {
            plugin.reload();
            Assertions.assertTrue(plugin.getRegistry().size() > 0);
            withBakes(() -> Assertions.assertTrue(plugin.bake(false)));
        } finally {
            ConfigManager.clearCache(CharacterPlugin.PLUGIN_NAME);
        }
    }

    /** A bake that fails before its thread starts, wherever that is, doesn't block later ones. */
    @Test
    void testFailedBakeDoesNotBlock() throws InterruptedException {
        // Its name is asked for to read the content folders, then to start the thread
        withBakes(
                () -> {
                    for (int before = 0; before < 2; ++before) {
                        NamedPlugin plugin = new NamedPlugin();
                        plugin.namesLeft = before;
                        Assertions.assertThrows(
                                IllegalStateException.class, () -> plugin.bake(false));
                        plugin.namesLeft = Integer.MAX_VALUE;
                        Assertions.assertTrue(
                                plugin.bake(false), "Blocked by a failure after " + before);
                    }
                });
    }

    /**
     * Run something on the render thread with a plugin whose editor is given, and graphics that
     * draw nothing.
     *
     * @param editor The editor.
     * @param action What to run.
     * @throws ReflectiveOperationException If the plugin's fields changed.
     */
    private static void withEditor(CharacterEditor editor, Consumer<CharacterPlugin> action)
            throws ReflectiveOperationException {
        final NamedPlugin plugin = new NamedPlugin();
        final Field field = CharacterPlugin.class.getDeclaredField("editor");
        field.setAccessible(true);
        field.set(plugin, editor);
        final GraphicsContext graphics = mock(GraphicsContext.class, RETURNS_DEEP_STUBS);
        try (MockedStatic<GraphicsManager> manager = mockStatic(GraphicsManager.class)) {
            manager.when(() -> GraphicsManager.forPlugin(CharacterPlugin.PLUGIN_NAME))
                    .thenReturn(graphics);
            manager.when(GraphicsManager::isRenderThread).thenReturn(true);
            action.accept(plugin);
        }
    }

    /**
     * An editor that fails as it closes, like one going back to a menu that is gone, doesn't keep
     * the plugin from disabling or leave the editor's threads running.
     *
     * @throws ReflectiveOperationException If the plugin's fields changed.
     */
    @Test
    void testDisablingWhenTheEditorFailsToClose() throws ReflectiveOperationException {
        final CharacterEditor editor = mock(CharacterEditor.class);
        doThrow(new IllegalStateException("made to fail")).when(editor).close();
        withEditor(editor, plugin -> Assertions.assertTrue(plugin.onDisable()));
        verify(editor).stopWork();
    }

    /**
     * A game closes the creator it opened, but not an editor opened for authoring.
     *
     * @throws ReflectiveOperationException If the plugin's fields changed.
     */
    @Test
    void testCloseCreator() throws ReflectiveOperationException {
        final CharacterEditor creator = mock(CharacterEditor.class);
        when(creator.isCreator()).thenReturn(true);
        withEditor(creator, CharacterPlugin::closeCreator);
        verify(creator).close();

        final CharacterEditor authoring = mock(CharacterEditor.class);
        withEditor(authoring, CharacterPlugin::closeCreator);
        verify(authoring, never()).close();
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
