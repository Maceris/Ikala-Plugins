package com.ikalagaming.factory;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.ikalagaming.characters.CharacterPlugin;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.plugins.PluginManager;
import com.ikalagaming.scripting.ScriptManager;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.MockedStatic;

import java.util.Map;

/** Tests for the {@link FactoryClientPlugin client plugin}. */
class TestFactoryClientPlugin {

    /**
     * Disabling closes the character creator while the client's menus, which it goes back to, are
     * still there. Closing later, with the characters plugin, it would go back to nothing.
     */
    @Test
    void testDisablingClosesTheCreator() {
        final CharacterPlugin characters = mock(CharacterPlugin.class);
        final PluginManager plugins = mock(PluginManager.class);
        when(plugins.getLoadedPlugins())
                .thenReturn(Map.of(CharacterPlugin.PLUGIN_NAME, characters));
        final GraphicsContext graphics = mock(GraphicsContext.class, RETURNS_DEEP_STUBS);
        try (MockedStatic<PluginManager> manager = mockStatic(PluginManager.class);
                MockedStatic<GraphicsManager> contexts = mockStatic(GraphicsManager.class);
                MockedStatic<ScriptManager> scripts = mockStatic(ScriptManager.class);
                MockedStatic<SinglePlayerGame> game = mockStatic(SinglePlayerGame.class)) {
            manager.when(PluginManager::getInstance).thenReturn(plugins);
            contexts.when(() -> GraphicsManager.forPlugin(any())).thenReturn(graphics);
            Assertions.assertTrue(new FactoryClientPlugin().onDisable());
            final InOrder order = inOrder(characters, SinglePlayerGame.class);
            order.verify(characters).closeCreator();
            order.verify(game, SinglePlayerGame::stop);
            order.verify(game, () -> SinglePlayerGame.setMenus(null));
        }
    }
}
