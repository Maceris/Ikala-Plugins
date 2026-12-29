package com.ikalagaming.factory;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.ikalagaming.factory.gui.GameMenus;
import com.ikalagaming.factory.save.SaveSummary;
import com.ikalagaming.factory.saves.SaveUtil;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.overlay.DebugOverlay;
import com.ikalagaming.graphics.scene.Scene;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.ResourceBundle;
import java.util.concurrent.CompletableFuture;

/** Tests for starting a {@link SinglePlayerGame} that can't be started. */
class TestSinglePlayerGame {

    /** Where the client's texts are. */
    private static final String STRINGS = "com.ikalagaming.factory.strings";

    /** The menus, which starting a game hides. */
    private GameMenus menus;

    /** Take the menus. */
    @BeforeEach
    void setUp() {
        menus = mock(GameMenus.class);
        SinglePlayerGame.setMenus(menus);
    }

    /** Give them back. */
    @AfterEach
    void tearDown() {
        SinglePlayerGame.setMenus(null);
    }

    /**
     * A save.
     *
     * @param name Its name.
     * @return The save.
     */
    private static SaveSummary save(String name) {
        return new SaveSummary(name, name, 0, 0, "1.0", false, List.of(), "default", 1);
    }

    /**
     * Start saves with a server that answers as given.
     *
     * @param starts Starts them.
     * @param opened What opening a save gives.
     */
    private static void withServer(Runnable starts, CompletableFuture<?> opened) {
        try (MockedStatic<GraphicsManager> graphics = mockStatic(GraphicsManager.class);
                MockedStatic<LocalServer> server = mockStatic(LocalServer.class);
                MockedStatic<SaveUtil> saves = mockStatic(SaveUtil.class);
                MockedStatic<FactoryClientPlugin> plugin = mockStatic(FactoryClientPlugin.class);
                MockedConstruction<com.ikalagaming.factory.render.SkyLight> sky =
                        Mockito.mockConstruction(com.ikalagaming.factory.render.SkyLight.class)) {
            graphics.when(GraphicsManager::getScene).thenReturn(mock(Scene.class));
            graphics.when(GraphicsManager::getDebugOverlay).thenReturn(mock(DebugOverlay.class));
            graphics.when(() -> GraphicsManager.runOnMainThread(any()))
                    .thenAnswer(
                            call -> {
                                call.<Runnable>getArgument(0).run();
                                return null;
                            });
            saves.when(SaveUtil::savesFolder).thenReturn(Path.of("saves"));
            plugin.when(FactoryClientPlugin::getResourceBundle)
                    .thenReturn(ResourceBundle.getBundle(STRINGS));
            server.when(() -> LocalServer.open(any())).thenReturn(opened);
            starts.run();
        }
    }

    /** A world that can't be opened goes back to the main menu, which says which it was. */
    @Test
    void testAWorldThatWontOpenShowsTheMenu() {
        withServer(
                () -> SinglePlayerGame.start(save("Old Mill")),
                CompletableFuture.failedFuture(new IOException("made to fail")));

        verify(menus).showMainMenu(contains("Old Mill"));
    }

    /** One given up on before it failed leaves the menus as they are. */
    @Test
    void testAWorldGivenUpOnSaysNothing() {
        final CompletableFuture<Object> opened = new CompletableFuture<>();
        withServer(
                () -> {
                    SinglePlayerGame.start(save("Old Mill"));
                    SinglePlayerGame.stop();
                    opened.completeExceptionally(new IOException("made to fail"));
                },
                opened);

        verify(menus, never()).showMainMenu(any());
    }
}
