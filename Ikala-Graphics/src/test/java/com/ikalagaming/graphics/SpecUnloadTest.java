package com.ikalagaming.graphics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.ui.UiManager;
import com.ikalagaming.graphics.ui.spec.SpecBindings;
import com.ikalagaming.graphics.ui.spec.SpecInstance;
import com.ikalagaming.graphics.ui.spec.SpecLoader;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

/**
 * Checks that nothing a plugin gave the UI keeps its classes alive after it unloads: its node
 * types, observables, list items, handlers, and other plugins' specs built from its node types.
 */
class SpecUnloadTest {

    /** A headless IkGui context and UI manager for each test. */
    @RegisterExtension final HeadlessUi ui = HeadlessUi.create().mouseOutside();

    private UiManager manager;

    @BeforeEach
    void setUp() {
        manager = ui.manager();
    }

    private static int call(Class<?> side, String method) throws ReflectiveOperationException {
        Object result = side.getMethod(method).invoke(null);
        return result instanceof Integer count ? count : 0;
    }

    /**
     * Load and install the stand-in plugin, unload it, and check its observables lost their
     * listeners, all in a method of its own so no local keeps its classes alive afterwards.
     *
     * @param plugin The plugin's context.
     * @param other Another plugin's context, which opens a spec using the plugin's node type.
     * @return A watch on the plugin's class loader.
     */
    private PluginUnloadCheck.Watch installUseAndUnload(
            GraphicsContext plugin, GraphicsContext other) throws ReflectiveOperationException {
        PluginUnloadCheck.PluginLoader loader =
                new PluginUnloadCheck.PluginLoader(getClass().getClassLoader());
        Class<?> side = loader.loadClass(PluginUnloadCheck.PLUGIN_PACKAGE + "PluginSide");
        assertNotEquals(
                getClass().getClassLoader(), side.getClassLoader(), "Loaded by the plugin loader");
        side.getMethod("install", UiManager.class, GraphicsContext.class)
                .invoke(null, manager, plugin);

        String yaml =
                "surface: { id: other-ui }\ncontent: { type: testplugin.slot, id: borrowed }\n";
        SpecInstance usesType =
                SpecInstance.open(
                        manager,
                        other,
                        SpecLoader.load(
                                new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8)),
                                "other"),
                        new SpecBindings());
        ui.frames(3);
        assertEquals(2, manager.specCount());
        assertTrue(call(side, "listeners") > 0);

        manager.removeAllOwnedBy(plugin);
        ui.frames(3);

        assertTrue(usesType.isClosed(), "Another plugin's spec using the type was closed");
        assertEquals(0, manager.specCount());
        assertEquals(0, manager.surfaceCount());
        assertEquals(0, call(side, "listeners"), "Graphics stopped listening");
        side.getMethod("poke").invoke(null);
        ui.frames(2);
        assertEquals(0, manager.surfaceCount(), "Changes after unloading do nothing");
        return PluginUnloadCheck.Watch.of(loader);
    }

    @Test
    @Tag(PluginUnloadCheck.LEAK_TAG)
    void unloadedPluginClassesCanBeCollected() throws Exception {
        GraphicsContext plugin = new GraphicsContext("Plugin", null);
        GraphicsContext other = new GraphicsContext("Other", null);

        PluginUnloadCheck.Watch loader = installUseAndUnload(plugin, other);
        // Graphics stays running, it just must not hold anything of the plugin's
        assertNotNull(manager);

        PluginUnloadCheck.assertCollected(
                loader, "Something in graphics still holds the unloaded plugin's classes");
    }
}
